package com.stockbook.app.data.cloud

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.stockbook.app.container
import com.stockbook.app.data.AppContainer
import com.stockbook.app.data.Settings
import com.stockbook.app.data.storage.BackupHost
import com.stockbook.app.util.Businesses
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Google Drive backup in the app (docs/CLOUD_BACKUP.md): runs a copy of the open business now ("Back up now", after
 * turning on) or in the background ([CloudWorker]: every [EVERY_HOURS] hours, and [AFTER_CLOSE_MINUTES] minutes after
 * the app was closed), one at a time, and shows how the last one went.
 */
class CloudService(private val app: Context, private val container: AppContainer) {
    val setup = CloudSetup(File(app.filesDir, "cloud"), container.deviceKey)
    private val temp = File(app.cacheDir, "cloud")
    private val runner = CloudRunner(setup, { account -> DriveStore(GoogleTokens(app, account)) }, temp)
    private val one = Mutex()

    /** The account copies go to, "" while Drive backup is off (screens follow it). */
    var account by mutableStateOf(setup.account)
        private set

    /** A copy is being made now, and how far it got (null while none runs). */
    var progress by mutableStateOf<CloudBackup.Progress?>(null)
        private set

    /** The open business's backup state as last recorded; read again after each run and when a business opens. */
    var state by mutableStateOf<CloudState?>(null)
        private set

    /** Reads the open business's state again (after a business opened, or a run elsewhere). */
    fun refresh() {
        state = if (setup.on) runner.state(Businesses.current(app)) else null
    }

    /** Keeps a new recovery code's key (slow: call off the main thread). */
    fun keepRecovery(code: String) {
        setup.keepRecovery(RecoveryCode.storedKey(code))
    }

    /** Drive for the account copies go to (Settings: older copies, restore). */
    fun store(account: String = setup.account): CloudStore = DriveStore(GoogleTokens(app, account))

    /** Engine for older copies and restores; files go through the app's own cache folder. */
    fun engine(account: String = setup.account): CloudBackup =
        CloudBackup(store(account), File(temp, "restore-${java.util.UUID.randomUUID()}"))

    /**
     * Backs up the open business if it changed ([force]: always), unless one is running already. The shop must be
     * open ([AppContainer.ready]); it is skipped otherwise.
     */
    suspend fun backUp(force: Boolean = false): CloudRunner.Result = one.withLock {
        container.backupOperations.withLock {
            val biz = Businesses.current(app)
            val shop = withContext(Dispatchers.Main) {
                if (container.ready && !container.restoring) {
                    pinned(com.stockbook.app.util.CapturedBackup.capture(container.backup, app), biz)
                } else {
                    null
                }
            }
                ?: return CloudRunner.Result.Skipped
            progress = CloudBackup.Progress(CloudBackup.Stage.CHECKING)
            try {
                withContext(Dispatchers.IO) { runner.run(shop, biz, force) { p -> progress = p } }
            } finally {
                progress = null
                withContext(Dispatchers.IO) { refresh() }
            }
        }
    }

    /**
     * The shop as business [biz] is now (main thread): its lists copied, its settings and photo folder kept for the
     * whole run, and the time of a good copy written only while [biz] is still open (the owner may switch business
     * meanwhile).
     */
    private fun pinned(shop: BackupHost, biz: String): BackupHost {
        val settings = shop.settings
        val images = shop.imagesDir
        val lines = shop.backupLines()
        return object : BackupHost by shop {
            override val settings: Settings get() = settings
            override val imagesDir: File get() = images

            override fun backupLines() = lines

            override fun updateSettings(f: (Settings) -> Settings) {
                if (Businesses.current(app) == biz) shop.updateSettings(f)
            }
        }
    }

    /** Turns Drive backup on for [account]; background copies start. */
    fun turnOn(account: String) {
        setup.turnOn(account)
        this.account = account
        schedule()
        refresh()
    }

    /** Turns Drive backup off on this phone; no more background copies. */
    fun turnOff() {
        setup.turnOff()
        account = ""
        runCatching {
            WorkManager.getInstance(app).apply {
                cancelUniqueWork(PERIODIC)
                cancelUniqueWork(AFTER_CLOSE)
            }
        }
        refresh()
    }

    /** The regular background copy (kept as it is if already planned). Nothing while Drive backup is off. */
    fun schedule() {
        if (!setup.on) return
        val work = PeriodicWorkRequestBuilder<CloudWorker>(EVERY_HOURS, TimeUnit.HOURS)
            .setConstraints(CONSTRAINTS)
            .build()
        runCatching {
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }

    /** The app was closed: a copy of the day's work a little later (planned again each time it closes). */
    fun afterClose() {
        if (!setup.on) return
        val work = OneTimeWorkRequestBuilder<CloudWorker>()
            .setInitialDelay(AFTER_CLOSE_MINUTES, TimeUnit.MINUTES)
            .setConstraints(CONSTRAINTS)
            .build()
        runCatching { WorkManager.getInstance(app).enqueueUniqueWork(AFTER_CLOSE, ExistingWorkPolicy.REPLACE, work) }
    }

    companion object {
        const val EVERY_HOURS = 6L
        const val AFTER_CLOSE_MINUTES = 30L
        private const val PERIODIC = "cloud-backup"
        private const val AFTER_CLOSE = "cloud-backup-after-close"
        private val CONSTRAINTS = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
    }
}

/**
 * The background copy: opens the shop if the app isn't open (no screen), backs it up if it changed, and asks to be
 * run again later when the problem may pass by itself (no internet, Google busy). Problems the owner must fix wait for
 * the owner (Home says so).
 */
class CloudWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val container = applicationContext.container
        if (!container.cloud.setup.on) return Result.success()
        if (!container.awaitLoaded()) return Result.success()
        val done = container.cloud.backUp()
        return if (done is CloudRunner.Result.Failed && done.later) Result.retry() else Result.success()
    }
}
