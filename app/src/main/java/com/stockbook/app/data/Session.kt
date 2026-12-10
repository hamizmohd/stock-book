package com.stockbook.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.stockbook.app.data.rules.AccessPolicy

/**
 * Who is using the app right now. With no PIN and no staff, everyone is the owner.
 * Staff log in with their own PIN on the lock screen; permissions follow their role.
 * One per shop ([ShopData.session]); the app container hands it out. It was a global object until A8.
 */
class Session {
    var user by mutableStateOf<Staff?>(null)
    var staffRecords: (() -> List<Staff>)? = null

    /**
     * Staff phone (docs/STAFF_PHONES.md): the only staff member this phone can be used as. While set the phone is
     * never the owner, whoever is or isn't signed in; with the staff record gone it can only view.
     */
    var linkedStaffId: (() -> String?)? = null

    private val linkedId: String? get() = linkedStaffId?.invoke()

    private val currentUser: Staff?
        get() {
            linkedId?.let { id -> return staffRecords?.invoke()?.firstOrNull { it.id == id } }
            return user?.let { selected ->
                staffRecords?.invoke()?.firstOrNull { it.id == selected.id }
                    ?: if (staffRecords == null) selected else null
            }
        }

    /** Kept here (not in saved UI state) so a restarted app always asks for the PIN again. */
    var unlocked by mutableStateOf(false)

    /** When the owner last confirmed it was them, on the phone's uptime clock (null = not since unlocking). */
    var confirmedAt: Long? = null

    fun lock() {
        user = null
        unlocked = false
        confirmedAt = null
        awayLocked = false
        awaySince = 0L
    }

    /**
     * The app was out of sight [AWAY_LOCK_MS] or more while unlocked: the PIN is asked again over the open screens, so
     * a half-made bill is still there after it. Cleared by [unlockedAfterAway].
     */
    var awayLocked by mutableStateOf(false)
        private set

    /** Who was using the app when it locked after being away (staff id, or null for the owner). */
    private var awayUserId: String? = null

    /** When the app went out of sight, on the phone's clock since it was switched on; 0 while in sight. */
    private var awaySince = 0L

    /** The app went out of sight (home, another app, the screen off) at [now]. */
    fun wentAway(now: Long) {
        awaySince = now
    }

    /** The app is back in sight at [now]: locks if it was away long enough and a PIN is set ([lockEnabled]). */
    fun cameBack(now: Long, lockEnabled: Boolean) {
        val away = awaySince
        awaySince = 0L
        val longEnough = away != 0L && now - away >= AWAY_LOCK_MS
        // Only an open app locks, once: no PIN, already locked (or never opened) means nothing to do.
        val canLock = lockEnabled && unlocked && !awayLocked
        if (!canLock || !longEnough) return
        awayLocked = true
        awayUserId = user?.id
        confirmedAt = null
    }

    /**
     * A right PIN was entered on the lock over the open screens. True when it was someone else's (the screens must
     * start again, so nobody carries on another person's half-made bill).
     */
    fun unlockedAfterAway(): Boolean {
        awayLocked = false
        return user?.id != awayUserId
    }

    companion object {
        /** How long the app may be out of sight before the PIN is asked again: long enough to send a bill on WhatsApp. */
        const val AWAY_LOCK_MS = 60_000L
    }

    val role: Role get() = when {
        linkedId != null -> currentUser?.role?.takeIf { it != Role.OWNER } ?: Role.VIEWER
        user == null -> Role.OWNER
        else -> currentUser?.role ?: Role.VIEWER
    }
    val name: String get() = currentUser?.name ?: ""
    val isOwner: Boolean get() = role == Role.OWNER

    /** The rules for the logged-in role ([AccessPolicy]). */
    val policy: AccessPolicy get() = AccessPolicy(
        role,
        name,
        linkedId ?: if (staffRecords != null) currentUser?.id ?: "" else "",
    )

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
}
