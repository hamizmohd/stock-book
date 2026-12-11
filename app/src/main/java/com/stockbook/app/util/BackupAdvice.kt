package com.stockbook.app.util

import com.stockbook.app.data.Settings

/**
 * Whether the owner should be reminded to keep a copy of the shop off this phone, and to set a backup password (which
 * also encrypts the data on the phone). The shop's data lives only on the phone: Google's automatic backup is off on
 * many phones and can't be checked from the app, and daily backups on the phone are lost with it.
 */
object BackupAdvice {
    /** A copy off the phone older than this is "stale". */
    const val STALE_DAYS = 7
    private const val DAY_MS = 24 * 3_600_000L

    /** Whole days since the last copy off the phone; null if there has never been one. */
    fun daysSinceSafeBackup(s: Settings, now: Long = System.currentTimeMillis()): Int? =
        s.lastSafeBackup.takeIf { it > 0 }?.let { ((now - it).coerceAtLeast(0) / DAY_MS).toInt() }

    /** Remind to back up: the shop has data and no copy has left the phone in the last [STALE_DAYS] days. */
    fun needsBackup(s: Settings, hasData: Boolean, now: Long = System.currentTimeMillis()): Boolean {
        if (!hasData) return false
        val days = daysSinceSafeBackup(s, now) ?: return true
        return days >= STALE_DAYS
    }

    /**
     * The daily backup to the chosen folder failed, or the copy couldn't be read back: say so at once (the app tries
     * again at every start until one works).
     */
    fun failed(s: Settings): Boolean = s.backupProblemAt != 0L && s.backupFolder.isNotBlank()

    /** The daily backup on the phone itself failed (storage full, say) and daily backups are on: say so at once. */
    fun phoneFailed(s: Settings): Boolean = s.autoBackup && s.phoneBackupFailedAt != 0L

    /** Remind to set a backup password: the shop has data and none is set (so backups and the data file are open). */
    fun needsPassword(s: Settings, hasData: Boolean): Boolean = hasData && s.backupKey.isBlank()
}
