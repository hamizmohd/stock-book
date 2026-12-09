package com.stockbook.app.data

import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.Pins
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Confirm it's you": before the owner changes or removes the App Lock, turns fingerprint unlock on or off, restores or
 * shares a backup, manages staff or links phones, the app asks for the owner PIN again. An app left open on the counter
 * then can't be used to lock the owner out, read the whole shop, or let someone in.
 *
 * One confirmation lasts [GRACE_MS], so several changes in a row ask once; locking the app forgets it. Wrong PINs count
 * towards the same wait as on the lock screen. With no owner PIN there is nothing to ask for, so nothing is asked.
 * Made once by the app container; [uptime] is the phone's uptime clock (tests pass their own).
 */
class OwnerConfirm(
    private val settings: SettingsRepository,
    private val session: Session,
    private val uptime: () -> Long = Pins::uptime,
) {
    /** True when the owner PIN must be typed before a sensitive change. */
    val needed: Boolean
        get() {
            if (settings.current.pin.isEmpty()) return false
            val at = session.confirmedAt ?: return true
            return uptime() - at !in 0..GRACE_MS
        }

    /** The owner has a PIN (with none there is nothing to ask for). */
    val hasPin: Boolean get() = settings.current.pin.isNotEmpty()

    /** Milliseconds before another PIN may be tried after too many wrong ones (0 = may try now). */
    fun waitMs(): Long = Pins.waitMs(settings)

    /** A PIN or password is being checked. */
    private var checking = false

    /**
     * Checks the owner PIN off the screen's thread (it is deliberately slow); a right one counts as confirmed, a wrong
     * one towards the wait. Call from the main thread. Nothing is checked or counted (false) while the wait runs or
     * while another check is still going, so two guesses at once can't get round the wait.
     */
    suspend fun checkPin(typed: String): Boolean {
        val stored = settings.current.pin
        return check { Pins.matches(typed, stored) }
    }

    /**
     * The owner forgot the PIN: the backup password proves it is them (only someone who set it up knows it). A right
     * one counts as confirmed, so the PIN can be changed without the old one; a wrong one counts towards the wait.
     * Checked as [checkPin] is (a backup password takes longer still: 600,000 rounds).
     */
    suspend fun checkBackupPassword(typed: String): Boolean {
        val stored = settings.current.backupKey
        return check { BackupCrypto.matches(typed, stored) }
    }

    /** Runs [matches] (the slow part, which reads nothing that changes) on the phone's cores, then counts the try. */
    private suspend fun check(matches: () -> Boolean): Boolean {
        if (checking || waitMs() > 0) return false
        checking = true
        try {
            val ok = withContext(Dispatchers.Default) { matches() }
            if (ok) {
                Pins.recordSuccess(settings)
                confirmed()
            } else {
                Pins.recordFailure(settings)
            }
            return ok
        } finally {
            checking = false
        }
    }

    /** The owner proved it is them another way (fingerprint). */
    fun confirmed() {
        session.confirmedAt = uptime()
    }

    companion object {
        /** How long one confirmation lasts: two minutes. */
        const val GRACE_MS = 2 * 60_000L
    }
}
