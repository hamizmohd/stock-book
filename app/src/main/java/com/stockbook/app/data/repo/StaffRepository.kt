package com.stockbook.app.data.repo

import com.stockbook.app.data.Attendance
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
        state.staff.upsert(s) { it.id }
        save()
        return SaveResult.Ok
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
