package com.stockbook.app.data.repo

import com.stockbook.app.data.Attendance
import com.stockbook.app.data.PayRate
import com.stockbook.app.data.Payroll
import com.stockbook.app.data.Presence
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Staff
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.upsert

/** Staff members, their roles and PINs (only the owner may change them), and their attendance. */
class StaffRepository(
    private val state: ShopState.Writer,
    private val policy: () -> AccessPolicy,
    private val refuse: (allowed: Boolean, action: String) -> SaveResult.Denied?,
    private val save: () -> Unit,
) {
    val all: List<Staff> get() = state.staff

    private val isOwner get() = policy().role == Role.OWNER

    fun save(s: Staff): SaveResult {
        refuse(isOwner, "save staff")?.let { return it }
        state.staff.upsert(withPayHistory(withPayFrom(s))) { it.id }
        save()
        return SaveResult.Ok
    }

    /**
     * [s] with the day its pay started being kept ([Staff.payFrom]): kept once set, and set when a salary
     * is first saved (today), so a worker added with a joining day years back isn't shown years of salary as owed.
     */
    private fun withPayFrom(s: Staff): Staff {
        val old = state.staff.firstOrNull { it.id == s.id }
        return when {
            s.payFrom > 0 -> s
            old != null && old.payFrom > 0 -> s.copy(payFrom = old.payFrom)
            s.salary > 0 && (old?.salary ?: 0.0) <= 0 -> s.copy(payFrom = Payroll.dayOf(System.currentTimeMillis()))
            else -> s
        }
    }

    /**
     * [s] with the salary it replaces kept for the months before this one ([Staff.earlierPay]): a new salary counts
     * from this month, so months already worked (and paid) keep the pay agreed for them. A second change in the same
     * month replaces the first; the months before stay at the rate kept the first time.
     */
    private fun withPayHistory(s: Staff, now: Long = System.currentTimeMillis()): Staff {
        val old = state.staff.firstOrNull { it.id == s.id } ?: return s
        val kept = s.copy(earlierPay = old.earlierPay)
        if (old.salary <= 0 || (old.salary == s.salary && old.dailyWage == s.dailyWage)) return kept
        val thisMonth = Payroll.dayOf(now) / 100
        val lastMonth = if (thisMonth % 100 == 1) thisMonth - 89 else thisMonth - 1
        // Already changed this month: the months before keep the rate kept then.
        if ((old.earlierPay.lastOrNull()?.until ?: 0) >= lastMonth) return kept
        return s.copy(earlierPay = old.earlierPay + PayRate(lastMonth, old.salary, old.dailyWage))
    }

    fun delete(id: String): SaveResult {
        refuse(isOwner, "delete staff")?.let { return it }
        state.staff.removeAll { it.id == id }
        save()
        return SaveResult.Ok
    }

    /** All attendance marks. */
    val attendance: List<Attendance> get() = state.attendance

    /**
     * Marks [staffId] [presence] on [day] (yyyyMMdd), replacing that day's mark; null clears it. Owner and admins
     * only (they see the shop's money, and salaries are money).
     */
    fun mark(staffId: String, day: Int, presence: Presence?): SaveResult {
        refuse(policy().canSeeMoney, "mark attendance")?.let { return it }
        val id = "$staffId-$day"
        if (presence == null) {
            state.attendance.removeAll { it.id == id }
        } else {
            state.attendance.upsert(Attendance(staffId, day, presence)) { it.id }
        }
        save()
        return SaveResult.Ok
    }
}
