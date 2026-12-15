package com.stockbook.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.PriceList
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.PartyRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.Gstin
import com.stockbook.app.util.Period
import com.stockbook.app.util.Report
import com.stockbook.app.util.balanceLabel
import com.stockbook.app.util.buildReport
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.inr
import com.stockbook.app.util.moneyAbs
import com.stockbook.app.util.sortedByName
import com.stockbook.app.util.startOfDay

// ======================= Parties tab =======================

data class PartiesUiState(
    val query: String,
    /** 0 all, 1 customers, 2 suppliers, 3 to receive, 4 to pay. */
    val filter: Int,
    val rows: List<Pair<Party, Double>>,
    val toReceive: Double,
    val toPay: Double,
    /** No party at all yet (rather than none matching the search). */
    val noParties: Boolean,
    /** The group shown ("" = every party). */
    val group: String = "",
    /** Every group in use, for the Group chip. */
    val groups: List<String> = emptyList(),
)

sealed interface PartiesEvent {
    data class Search(val text: String) : PartiesEvent

    data class Filter(val index: Int) : PartiesEvent

    /** Show only party group [name] ("" = every party). */
    data class Group(val name: String) : PartiesEvent
}

/** The party groups in use, sorted (ignoring case), each once. */
fun partyGroups(parties: List<Party>): List<String> =
    parties.map { it.group.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }

class PartiesViewModel(private val shop: ShopQueries) : ViewModel() {
    private var query by mutableStateOf("")
    private var filter by mutableIntStateOf(0)
    private var group by mutableStateOf("")
    private var cachedRevision = Int.MIN_VALUE
    private var cachedQuery = ""
    private var cachedFilter = -1
    private var cachedGroup = ""
    private var cachedState: PartiesUiState? = null

    val state: PartiesUiState
        get() {
            val revision = shop.dataRevision
            cachedState?.let { cached ->
                val sameData = cachedRevision == revision && cachedQuery == query
                val sameFilter = cachedFilter == filter && cachedGroup == group
                if (sameData && sameFilter) {
                    return cached
                }
            }
            val bal = shop.partyBalances()
            val rows = shop.parties
                .filter { group.isEmpty() || it.group == group }
                .filter {
                    query.isBlank() || it.name.contains(query, true) || it.phone.contains(query) ||
                        it.group.contains(query, true) || it.fields.values.any { v -> v.contains(query, true) }
                }
                .filter {
                    when (filter) {
                        1 -> it.type == PartyType.CUSTOMER
                        2 -> it.type == PartyType.SUPPLIER
                        3 -> (bal[it.id] ?: 0.0) > 0.004
                        4 -> (bal[it.id] ?: 0.0) < -0.004
                        else -> true
                    }
                }
                .sortedByName { it.name }
                .map { it to (bal[it.id] ?: 0.0) }
            // With a group chosen, the totals are that group's (who to follow up in it).
            val inGroup = shop.parties.filter { group.isEmpty() || it.group == group }.map { bal[it.id] ?: 0.0 }
            return PartiesUiState(
                query,
                filter,
                rows,
                inGroup.filter { it > 0 }.sum(),
                -inGroup.filter { it < 0 }.sum(),
                shop.parties.isEmpty(),
                group,
                partyGroups(shop.parties),
            ).also {
                cachedRevision = revision
                cachedQuery = query
                cachedFilter = filter
                cachedGroup = group
                cachedState = it
            }
        }

    fun onEvent(e: PartiesEvent) {
        when (e) {
            is PartiesEvent.Search -> query = e.text
            is PartiesEvent.Filter -> filter = e.index
            is PartiesEvent.Group -> group = e.name
        }
    }

    /** The party balances report (the menu's PDF). */
    fun balancesReport(): Report = buildReport(shop, "balances", Period.ALL.range(), "")
}

// ======================= Add / edit party =======================

/** What saving the party form came to. */
enum class PartySave { SAVED, NO_NAME, DUPLICATE, INVALID_GSTIN, REFUSED }

/**
 * The add / edit party screen's data: the party being edited, the price lists to choose from, and saving and
 * deleting. The form's typed text stays on the screen until Save.
 */
class PartyEditViewModel(
    private val shop: ShopQueries,
    private val parties: PartyRepository,
    private val policy: () -> AccessPolicy,
    id: String,
) : ViewModel() {
    /** The party being edited, or null for a new one. */
    val existing: Party? = shop.party(id)

    val currency: String get() = shop.settings.currency
    val priceLists: List<PriceList> get() = shop.priceLists

    /** The groups already in use, offered while typing a party's group. */
    val groups: List<String> get() = partyGroups(shop.parties)

    /** The owner's own party fields (Settings → Custom fields). */
    val fieldDefs: List<com.stockbook.app.data.CustomField>
        get() = shop.settings.fieldsOf(com.stockbook.app.data.FieldKind.PARTY)

    /** Deleting a party deletes all its bills: owner / admin only, like deleting a bill. */
    val canDelete: Boolean get() = existing != null && policy().canDelete

    /** Saves [p] after checking it has a name and isn't a second copy of a party (same name and phone). */
    fun save(p: Party): PartySave {
        if (p.name.isBlank()) return PartySave.NO_NAME
        if (Gstin.problem(p.gstin) != null) return PartySave.INVALID_GSTIN
        if (shop.parties.any { it.id != p.id && it.name.equals(p.name, true) && it.phone == p.phone }) {
            return PartySave.DUPLICATE
        }
        return if (parties.save(p).ok) PartySave.SAVED else PartySave.REFUSED
    }

    fun delete(): Boolean = existing?.let { parties.delete(it.id).ok } ?: false
}

// ======================= Party page =======================

data class PartyDetailUiState(
    val party: Party,
    val balance: Double,
    /** Newest first. */
    val entries: List<Entry>,
    /** Unpaid bills past their due date, with what is still owed on each. */
    val overdue: List<Pair<Entry, Double>>,
    val outstanding: Map<String, Double>,
    val canManage: Boolean,
    /** The bill types this person may make for this party (sale, payment in, return… or the purchase side). */
    val actions: List<EntryType>,
    val showStore: Boolean,
)

class PartyDetailViewModel(
    private val shop: ShopQueries,
    private val policy: () -> AccessPolicy,
    private val id: String,
) : ViewModel() {
    /** Null once the party is gone. */
    val state: PartyDetailUiState?
        get() {
            val p = shop.party(id) ?: return null
            val now = shop.now()
            val acts = if (p.type == PartyType.CUSTOMER) {
                listOf(EntryType.SALE, EntryType.PAYMENT_IN, EntryType.SALES_RETURN)
            } else {
                listOf(EntryType.PURCHASE, EntryType.PAYMENT_OUT, EntryType.PURCHASE_RETURN)
            }
            val outstanding = shop.outstandingBills(p)
            return PartyDetailUiState(
                party = p,
                balance = shop.partyBalance(p),
                entries = shop.partyEntries(p.id).sortedByDescending { it.date },
                overdue = outstanding.filter { (b, _) -> b.dueDate in 1 until startOfDay(now) },
                outstanding = outstanding.associate { (bill, amount) -> bill.id to amount },
                canManage = policy().canManageParties,
                actions = acts.filter { policy().canCreate(it) },
                showStore = shop.stores.size > 1,
            )
        }

    /** The party's statement: opening balance, every bill and payment, and the running balance. */
    fun statement(): Report? {
        val s = state ?: return null
        val p = s.party
        val applied = shop.partyEntries(p.id).filter { it.type.isOldDue }.sumOf { it.openingApplied.rupees() }
        val sign = if (p.type == PartyType.SUPPLIER) -1 else 1
        var run = p.openingBalance.rupees() - sign * applied
        val rows = mutableListOf(listOf("", "", "Opening Balance", "", "", inr(run)))
        shop.partyEntries(p.id).filter { !it.partyDelta.isZero }.sortedBy { it.date }.forEach { e ->
            run += e.partyDelta.rupees()
            rows += listOf(
                e.date.dateStr(),
                e.numberStr,
                e.type.label + if (e.paid > Paise.ZERO && !e.type.isPayment) " (paid ${inr(e.paid.rupees())})" else "",
                if (e.partyDelta > Paise.ZERO) inr(e.partyDelta.rupees()) else "",
                if (e.partyDelta < Paise.ZERO) inr((-e.partyDelta).rupees()) else "",
                inr(run),
            )
        }
        return Report(
            "${p.name} – Statement",
            listOf(p.phone, balanceLabel(s.balance)).filter { it.isNotBlank() }.joinToString("  •  "),
            listOf("Date", "No.", "Particulars", "Debit (+)", "Credit (-)", "Balance"),
            listOf(1.4f, 1f, 2.8f, 1.3f, 1.3f, 1.4f),
            3,
            rows,
            listOf("", "", "Closing Balance", "", "", inr(s.balance)),
        )
    }

    /** The payment reminder for WhatsApp / SMS. */
    fun reminderText(): String {
        val s = state ?: return ""
        return "Hi ${s.party.name}, this is a gentle reminder that ${moneyAbs(s.balance)} is pending " +
            (if (s.balance > 0) "from you" else "to you") +
            " at ${shop.settings.businessName.ifBlank { "our shop" }}. Thank you!"
    }
}
