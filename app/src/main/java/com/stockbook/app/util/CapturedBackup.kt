package com.stockbook.app.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.stockbook.app.data.Settings
import com.stockbook.app.data.storage.BackupHost

/** Captured on Main before dispatch: records, key, business and photo path belong to the same shop. */
class CapturedBackup private constructor(private val host: BackupHost, ctx: Context) : BackupHost by host {
    val businessId = Businesses.current(ctx)
    val directory = AutoBackup.dir(ctx)
    override val backupGeneration = host.backupGeneration
    override val settings = host.settings
    override val imagesDir = host.imagesDir
    override val hasData = host.hasData
    private val lines = host.backupLines()

    override fun backupLines() = lines

    fun isCurrent(): Boolean =
        host.backupGeneration === backupGeneration && host.settings.backupKey == settings.backupKey &&
            host.settings.backupFolder == settings.backupFolder &&
            (host as? com.stockbook.app.data.sync.SyncHost)?.syncAvailable != false

    override fun updateSettings(f: (Settings) -> Settings) {
        val update = Runnable { if (isCurrent()) host.updateSettings(f) }
        if (Looper.myLooper() == Looper.getMainLooper()) update.run() else Handler(Looper.getMainLooper()).post(update)
    }

    companion object {
        fun capture(host: BackupHost, ctx: Context): CapturedBackup =
            host as? CapturedBackup ?: CapturedBackup(host, ctx)
    }
}
