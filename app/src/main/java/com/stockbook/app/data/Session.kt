package com.stockbook.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.stockbook.app.data.rules.AccessPolicy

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

    /** The rules for the logged-in role ([AccessPolicy]). */
    val policy: AccessPolicy get() = AccessPolicy(role, name)

    // One-line delegates, so existing callers keep working.
    fun canCreate(t: EntryType): Boolean = policy.canCreate(t)

    fun canEdit(e: Entry): Boolean = policy.canEdit(e)

    val canDelete: Boolean get() = policy.canDelete
    val canManageItems: Boolean get() = policy.canManageItems
    val canManageParties: Boolean get() = policy.canManageParties
    val canSeeReports: Boolean get() = policy.canSeeReports
    val canSeeCost: Boolean get() = policy.canSeeCost
    val canSeeMoney: Boolean get() = policy.canSeeMoney
    val canSettings: Boolean get() = policy.canSettings

    /** The app needs the lock screen when the owner set a PIN or any staff exist. */
    val lockEnabled: Boolean get() = Db.settings.pin.isNotEmpty() || Db.staff.isNotEmpty()
}
