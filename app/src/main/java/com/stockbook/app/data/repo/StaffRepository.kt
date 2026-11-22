package com.stockbook.app.data.repo

import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Staff
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.upsert

/** Staff members and their roles and PINs. Only the owner may change them. */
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
}
