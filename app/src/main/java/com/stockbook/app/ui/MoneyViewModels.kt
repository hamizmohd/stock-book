package com.stockbook.app.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.Account
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.OWNER_PIN
import com.stockbook.app.data.Payroll
import com.stockbook.app.data.Presence
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.Staff
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.AccountRepository
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.repo.StaffRepository
import com.stockbook.app.util.Period
import com.stockbook.app.util.Pins
import com.stockbook.app.util.t

// ======================= Cash & Bank =======================

sealed interface CashBankEvent {
    /** Show one account (its id), or all of them (null). */
    data class Select(val accountId: String?) : CashBankEvent

    data class ChangePeriod(val period: Period, val from: Long, val to: Long) : CashBankEvent
}

/** Cash in hand and bank accounts: balances, the money that moved in a period, and editing accounts. */
class CashBankViewModel(val shop: ShopQueries, private val accounts: AccountRepository) : ViewModel() {
    var selected by mutableStateOf<String?>(null)
        private set
    var period by mutableStateOf(Period.MONTH)
        private set
    var from by mutableLongStateOf(shop.now())
        private set
    var to by mutableLongStateOf(shop.now())
        private set

    /** The entries that moved money in the period (for the chosen account, or any), newest first, with the amount. */
    val moves: List<Pair<Entry, Double>> by derivedStateOf {
        val range = period.range(from, to)
        val sel = selected
        shop.entries.filter { it.date in range }
            .mapNotNull { e ->
                val money = shop.accounts.filter { it.type.isMoney }
                val d = sel?.let { shop.accountDelta(e, it) } ?: money.sumOf { shop.accountDelta(e, it.id) }
                // A transfer between two of the shop's own money accounts moves nothing in or out.
                val moved = e.type == EntryType.CONTRA && sel == null &&
                    money.any { it.id == e.accountId } && money.any { it.id == e.toAccountId }
                if (d != 0.0 || moved) e to d else null
            }
            .sortedByDescending { it.first.date }
    }

    /** Cash in hand and bank accounts (the shop's money). */
    val accountsList: List<Account> get() = shop.accounts.filter { it.type.isMoney }

    /** Loans and fixed assets (backlog 13), loans first. */
    val loansAndAssets: List<Account> get() = shop.accounts.filter { !it.type.isMoney }.sortedBy { it.type }

    fun balance(a: Account): Double = shop.accountBalance(a)

    /** The money in cash and the banks together. */
    val total: Double get() = accountsList.sumOf { shop.accountBalance(it) }

    /** Bank accounts to reconcile (the chosen one, or all), each with its statement lines still to check. */
    fun banksToReconcile(): List<Pair<Account, Int>> =
        shop.accounts.filter { it.type == AccountType.BANK && (selected == null || it.id == selected) }
            .map { b -> b to shop.bankLines.count { it.accountId == b.id && !it.matched && !it.ignored } }

    fun isNew(a: Account): Boolean = shop.account(a.id) == null

    val currency: String get() = shop.settings.currency

    fun onEvent(e: CashBankEvent) {
        when (e) {
            is CashBankEvent.Select -> selected = e.accountId

            is CashBankEvent.ChangePeriod -> {
                period = e.period
                from = e.from
                to = e.to
            }
        }
    }

    fun save(a: Account): SaveResult = accounts.save(a)

    fun delete(a: Account): SaveResult = accounts.delete(a.id)
}

// ======================= Staff & roles =======================

class StaffViewModel(
    private val shop: ShopQueries,
    private val staff: StaffRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    /** Staff can be added only after the owner has a PIN of their own. */
    val hasOwnerPin: Boolean get() = shop.settings.pin.isNotEmpty()

    /** Staff who use the app (workers without app access are in Attendance & salary). */
    val list: List<Staff> get() = shop.staff.filter { it.usesApp }

    /** Is this 4-digit PIN already the owner's or another staff member's? Checked all at once, off the screen's thread. */
    suspend fun pinTaken(pin: String, staffId: String): Boolean = pin.length == 4 &&
        Pins.matchAll(pin, listOf(shop.settings.pin) + shop.staff.filter { it.id != staffId }.map { it.pin }).any { it }

    /**
     * Saves [s] with [name], [role] and the typed [pin]. A stored PIN is a hash: an empty [pin] keeps the old one;
     * a new one is stored hashed.
     */
    fun save(
        s: Staff,
        name: String,
        pin: String,
        role: Role,
        salary: Double = s.salary,
        dailyWage: Boolean = s.dailyWage,
    ): SaveResult {
        val newPin = pin.isNotEmpty() && pin != s.pin
        val r = staff.save(
            s.copy(
                name = name.trim(),
                pin = if (newPin) Pins.hash(pin) else s.pin.ifEmpty { pin },
                role = role,
                salary = salary,
                dailyWage = dailyWage,
            ),
        )
        if (newPin && r.ok) Pins.changed(settings, s.id)
        return r
    }

    fun delete(s: Staff): SaveResult = staff.delete(s.id)
}

// ======================= Lock screen =======================

/** What a typed PIN did: opened as the owner or a staff member, was wrong, or wasn't checked ([LockViewModel.check]). */
enum class Unlock { OWNER, STAFF, WRONG, NOT_CHECKED }

/**
 * The lock screen: checking a PIN (the owner's or a staff member's), slowing down guessing, and logging in. [logIn]
 * sets who is using the app (null = the owner).
 */
class LockViewModel(
    private val shop: ShopQueries,
    private val settings: SettingsRepository,
    private val staff: StaffRepository,
    private val logIn: (Staff?) -> Unit,
) : ViewModel() {
    val businessName: String get() = shop.settings.businessName.ifBlank { "Stock Book" }
    val hasStaff: Boolean get() = shop.staff.any { it.usesApp }

    /** A linked staff phone: only its staff member can open it, never the owner. */
    val isStaffPhone: Boolean get() = shop.settings.staffLink != null

    /** Fingerprint unlock is on and the owner has a PIN to fall back on. */
    val fingerprintOn: Boolean get() = shop.settings.bioUnlock && shop.settings.pin.isNotEmpty()

    /** Changes when a wrong PIN starts a wait (the countdown restarts). */
    val lockedUntil: Long get() = shop.settings.pinLockUntil

    /** Seconds to wait before the keypad works again (0 = none). */
    fun waitSeconds(): Int = ((Pins.waitMs(settings) + 999) / 1000).toInt()

    /** The owner got in another way (fingerprint). */
    fun ownerIn() = logIn(null)

    /** The owner can get back in with the backup password after forgetting the PIN (only when one is set). */
    val canResetPin: Boolean get() = shop.settings.pin.isNotEmpty() && shop.settings.backupKey.isNotBlank()

    /** Forgot PIN, step 2: after the backup password proved it is the owner, sets the new PIN and logs in. */
    fun setNewPin(pin: String) {
        settings.update { it.copy(pin = Pins.hash(pin)) }
        Pins.changed(settings, OWNER_PIN)
        Pins.recordSuccess(settings)
        logIn(null)
    }

    /** A PIN is being checked: the keypad waits. */
    var checking by mutableStateOf(false)
        private set

    /**
     * Checks a 4-digit PIN against the owner's and every staff member's at once, off the screen's thread, then (back
     * on the caller's thread, the main one) logs in on a match; a wrong PIN counts towards the wait. The owner's PIN
     * wins if a staff member somehow has the same one (adding staff refuses that).
     *
     * Never checked, and not counted ([Unlock.NOT_CHECKED]): a PIN typed while another is still being checked (two
     * guesses at once would get round the wait), or while the wait after wrong PINs runs. The keypad is off then too;
     * this is the lock itself, not only the buttons.
     */
    suspend fun check(typed: String): Unlock {
        if (checking || Pins.waitMs(settings) > 0) return Unlock.NOT_CHECKED
        checking = true
        try {
            val owner = shop.settings.pin
            val people = shop.staff.toList()
            val hits = Pins.matchAll(typed, listOf(owner) + people.map { it.pin })
            val match = people.indices.firstOrNull { hits[it + 1] }?.let { people[it] }
            return when {
                hits[0] -> {
                    Pins.recordSuccess(settings)
                    Pins.noteEasy(settings, OWNER_PIN, typed)
                    // An older, weaker hash is replaced now that the PIN is known to be right.
                    Pins.strengthened(typed, owner)?.let { h -> settings.update { it.copy(pin = h) } }
                    logIn(null)
                    Unlock.OWNER
                }

                match != null -> {
                    Pins.recordSuccess(settings)
                    Pins.noteEasy(settings, match.id, typed)
                    Pins.strengthened(typed, match.pin)?.let { h -> staff.save(match.copy(pin = h)) }
                    logIn(shop.staff.firstOrNull { it.id == match.id } ?: match)
                    Unlock.STAFF
                }

                else -> {
                    Pins.recordFailure(settings)
                    Unlock.WRONG
                }
            }
        } finally {
            checking = false
        }
    }
}

// ======================= Attendance & salary =======================

/**
 * Attendance & salary (Staff & roles → Attendance & salary): marks for a day, each staff member's month with what is
 * carried from earlier months ([Payroll]), paying salary or an advance (an expense paid to them), and setting a
 * staff member's salary.
 */
class AttendanceViewModel(
    private val shop: ShopQueries,
    private val staff: StaffRepository,
    private val entries: com.stockbook.app.data.repo.EntryRepository,
    private val policy: () -> com.stockbook.app.data.rules.AccessPolicy,
) : ViewModel() {
    val list: List<Staff> get() = shop.staff

    /** Marking and paying: the owner and admins (salaries are money). */
    val canMark: Boolean get() = policy().canSeeMoney

    /** Setting a salary: the owner only (as every other change to staff). */
    val canEditStaff: Boolean get() = policy().role == Role.OWNER

    fun staffById(id: String): Staff? = shop.staff.firstOrNull { it.id == id }

    fun presence(staffId: String, day: Int): Presence? =
        staff.attendance.firstOrNull { it.staffId == staffId && it.day == day }?.presence

    fun mark(staffId: String, day: Int, p: Presence?): SaveResult = staff.mark(staffId, day, p)

    /** Marks everyone not yet marked on [day] present (a day already marked keeps its mark). Returns how many. */
    fun markAllPresent(day: Int): Int = list.filter { presence(it.id, day) == null }
        .count { staff.mark(it.id, day, Presence.PRESENT) is SaveResult.Ok }

    fun month(s: Staff, year: Int, month: Int): Payroll.Month =
        Payroll.month(s, staff.attendance, shop.entries, year, month)

    fun dayMarks(s: Staff, year: Int, month: Int): Map<Int, Presence> =
        Payroll.dayMarks(s, staff.attendance, year, month)

    /** Saves a staff member's pay (or a whole new worker without app access). Owner only. */
    fun saveStaff(s: Staff): SaveResult = staff.save(s)

    /** Removes a worker without app access (staff who use the app are removed in Staff & roles). Owner only. */
    fun removeWorker(s: Staff): SaveResult =
        if (s.usesApp) SaveResult.Denied(t("Remove them in Staff & roles")) else staff.delete(s.id)

    /**
     * Pays [s] [amount] from [accountId] for [yearMonth] (yyyyMM): an expense "Salary" (or "Salary advance" when
     * [advance]), dated today, or the month's last day when paying for a month already over (so it counts in that
     * month).
     */
    fun pay(s: Staff, amount: Double, accountId: String, yearMonth: Int, advance: Boolean = false): SaveResult {
        val year = yearMonth / 100
        val month = yearMonth % 100
        val monthName = monthEnglish(year, month)
        val range = Payroll.monthRange(year, month)
        val p = policy()
        val kind = if (advance) Payroll.ADVANCE else Payroll.SALARY
        return entries.save(
            Entry(
                type = EntryType.EXPENSE, storeId = shop.storeId,
                date = minOf(System.currentTimeMillis(), range.last), paid = com.stockbook.app.data.Paise.of(amount),
                accountId = accountId, category = kind, remark = "$kind $monthName · ${s.name}", paidTo = s.id,
                createdBy = p.userName, createdById = p.userId,
            ),
        )
    }
}
