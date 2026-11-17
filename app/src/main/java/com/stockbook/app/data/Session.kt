package com.stockbook.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Who is using the app right now. With no PIN and no staff, everyone is the owner.
 * Staff log in with their own PIN on the lock screen; permissions follow their role.
 */
object Session {
    var user by mutableStateOf<Staff?>(null)

    /** Kept here (not in saved UI state) so a restarted app always asks for the PIN again. */
    var unlocked by mutableStateOf(false)

    fun lock() {
        user = null
        unlocked = false
    }

    val role: Role get() = user?.role ?: Role.OWNER
    val name: String get() = user?.name ?: ""
    val isOwner: Boolean get() = role == Role.OWNER

    private val salesTypes = setOf(
        EntryType.SALE,
        EntryType.SALES_RETURN,
        EntryType.SALES_ORDER,
        EntryType.QUOTATION,
        EntryType.PAYMENT_IN,
        EntryType.DELIVERY_CHALLAN,
    )

    fun canCreate(t: EntryType): Boolean = when (role) {
        Role.OWNER, Role.ADMIN -> true
        Role.SALES_PURCHASE -> t != EntryType.CONTRA && t != EntryType.INCOME
        Role.SALES -> t in salesTypes
        Role.VIEWER -> false
    }

    /** Edit an existing entry (owner/admin any; operators only what they could create). */
    fun canEdit(e: Entry): Boolean = when (role) {
        Role.OWNER, Role.ADMIN -> true
        Role.VIEWER -> false
        else -> canCreate(e.type) && e.createdBy == name
    }

    val canDelete: Boolean get() = role == Role.OWNER || role == Role.ADMIN
    val canManageItems: Boolean get() = role == Role.OWNER || role == Role.ADMIN || role == Role.SALES_PURCHASE
    val canManageParties: Boolean get() = role != Role.VIEWER
    val canSeeReports: Boolean get() = role == Role.OWNER || role == Role.ADMIN

    /** Purchase prices, stock value and profit. */
    val canSeeCost: Boolean get() = role == Role.OWNER || role == Role.ADMIN || role == Role.SALES_PURCHASE
    val canSeeMoney: Boolean get() = role == Role.OWNER || role == Role.ADMIN
    val canSettings: Boolean get() = role == Role.OWNER

    /** The app needs the lock screen when the owner set a PIN or any staff exist. */
    val lockEnabled: Boolean get() = Db.settings.pin.isNotEmpty() || Db.staff.isNotEmpty()
}
