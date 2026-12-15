package com.stockbook.app.data

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.stockbook.app.data.cloud.CloudService
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.ledger.onShopSnapshot
import com.stockbook.app.data.repo.AccountRepository
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.repo.BankRepository
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.repo.PartyRepository
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.repo.StaffRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.storage.BackupHost
import com.stockbook.app.data.storage.DataKeyFile
import com.stockbook.app.data.storage.EncryptedShopStorage
import com.stockbook.app.data.storage.FileShopStorage
import com.stockbook.app.data.storage.RestoreFiles
import com.stockbook.app.data.storage.ShopStorage
import com.stockbook.app.data.storage.SnapshotWriter
import com.stockbook.app.data.sync.StaffLinkClient
import com.stockbook.app.data.sync.StaffLinkServer
import com.stockbook.app.data.sync.SyncHost
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupLeftovers
import com.stockbook.app.util.Businesses
import com.stockbook.app.util.CapturedBackup
import com.stockbook.app.util.DeviceKey
import com.stockbook.app.util.KeystoreDeviceKey
import com.stockbook.app.util.Pins
import com.stockbook.app.util.Sync
import com.stockbook.app.util.SyncService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Everything the app is made of, created once at start-up ([com.stockbook.app.StockBookApp]) and handed to the
 * screens: the read-only view of the shop, the repositories, the role checks, sync and backups, and loading the data.
 *
 * The shop's records, storage and repositories live in [data] (a [ShopData], one per app); the container hands out
 * the read-only view and the repositories, so screens and ViewModels never hold the data object itself.
 */
class AppContainer(
    private val app: Context,
    /** The shop's records, storage and repositories (one per app; the screen tests share one). */
    val data: ShopData,
    /** This phone's own key (Android Keystore), which locks the data file's key while a backup password is set. */
    val deviceKey: DeviceKey = KeystoreDeviceKey(),
) {
    init {
        data.session.staffRecords = { data.staff }
        // A staff phone is always its staff member, never the owner (docs/STAFF_PHONES.md).
        data.session.linkedStaffId = { data.settings.staffLink?.staffId }
        // A PIN wait that started before a restart starts again in full after it (T6).
        val resolver = app.contentResolver
        data.settingsRepo.bootCount = {
            runCatching {
                android.provider.Settings.Global.getInt(resolver, android.provider.Settings.Global.BOOT_COUNT, -1)
            }.getOrDefault(-1)
        }
    }

    /** Temporary files older than this are from before the app started ([BackupLeftovers]). */
    private val startedAt = System.currentTimeMillis()

    /** The app's short messages (shown by NoticeHost while the app is in front). */
    val notices = com.stockbook.app.util.Notices()

    /** Whether the phone can check a fingerprint (tests stand in a phone with a reader). */
    @Volatile var fingerprintReader: (Context) -> Boolean = { ctx ->
        androidx.biometric.BiometricManager.from(ctx).canAuthenticate(
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK,
        ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
    }

    /**
     * Stock Book Pro (docs/FREE_PRO.md). Tests and the screen tests start with Pro on, so every screen opens; the app
     * sets the real one at start ([com.stockbook.app.StockBookApp]).
     */
    @Volatile var pro: com.stockbook.app.data.billing.Entitlement = com.stockbook.app.data.billing.FakeEntitlement(true)

    val shop: ShopQueries get() = data.queries
    val settings: SettingsRepository get() = data.settingsRepo
    val items: ItemRepository get() = data.itemsRepo
    val parties: PartyRepository get() = data.partiesRepo
    val entries: EntryRepository get() = data.entriesRepo
    val accounts: AccountRepository get() = data.accountsRepo
    val staff: StaffRepository get() = data.staffRepo
    val stores: com.stockbook.app.data.repo.StoreRepository get() = data.storesRepo
    val bank: BankRepository get() = data.bankRepo
    val audit: AuditRepository get() = data.auditRepo

    /** What the logged-in person may do. */
    val policy: () -> AccessPolicy = { data.session.policy }

    /** Sets who is using the app after the lock screen: a staff member, or null for the owner. */
    fun logIn(staff: Staff?) {
        data.session.user = staff
    }

    /** Locks the app (back to the PIN screen). */
    fun lock() = data.session.lock()

    /** "Confirm it's you" before sensitive settings. */
    val ownerConfirm: OwnerConfirm by lazy { OwnerConfirm(settings, data.session) }

    /** Owner phone: linking staff phones and the server they sync with (docs/STAFF_PHONES.md). */
    val staffLinks: StaffLinkServer by lazy {
        StaffLinkServer(data, { data.session.isOwner && data.session.unlocked && !ownerConfirm.needed })
    }

    /** Staff phone: joining a shop and syncing with the owner phone. */
    val staffLink: StaffLinkClient by lazy { StaffLinkClient(data) { data.session.lock() } }

    /** This phone is a linked staff phone. */
    val isStaffPhone: Boolean get() = data.settings.staffLink != null

    // ---------- the app's own state while it starts ----------

    /** True once the shop's data is in memory (until then the app shows a spinner). */
    val ready: Boolean get() = data.ready

    /**
     * Set when the data on this phone is encrypted with a key locked to another phone: the backup password is needed
     * once ([unlockData]). Null otherwise.
     */
    var lockedDir: File?
        get() = data.lockedDir
        set(v) {
            data.lockedDir = v
        }

    /** Opens encrypted data with the backup password; null if the password is wrong. */
    fun unlockData(dir: File, password: String): ShopStorage? = data.unlockData(dir, password)

    /** A PIN or staff are set and nobody has entered a PIN yet since the app opened (or was locked). */
    val needsPin: Boolean get() = data.lockEnabled && !data.session.unlocked

    /**
     * The backup password for the locked data is forgotten: the locked files are renamed (kept, not deleted) and the
     * app starts with an empty shop, which a backup file can then be restored into.
     */
    fun startWithoutLockedData(dir: File) {
        val tag = System.currentTimeMillis()
        listOf(EncryptedShopStorage.SNAPSHOT, EncryptedShopStorage.JOURNAL, DataKeyFile.NAME).forEach { name ->
            File(dir, name).takeIf { it.exists() }?.renameTo(File(dir, "$name.locked-$tag"))
        }
        lockedDir = null
        load(FileShopStorage(dir))
    }

    /** Someone entered a right PIN (the lock screen logged them in). */
    fun unlocked() {
        data.session.unlocked = true
    }

    /** The PIN is asked again over the open screens after the app was away a while ([Session.awayLocked]). */
    val awayLocked: Boolean get() = data.session.awayLocked

    /** Bumped when the screens must start again from Home (someone else unlocked after the app was away). */
    var screensKey by mutableIntStateOf(0)
        private set

    fun wentAway() = data.session.wentAway(SystemClock.elapsedRealtime())

    fun cameBack() {
        data.session.cameBack(SystemClock.elapsedRealtime(), data.lockEnabled)
        // A phone can keep the app open for days: the daily backup is checked each time it comes back too.
        if (data.ready && !restoring) AutoBackup.runIfDue(backup, app, appScope)
    }

    fun unlockedAfterAway() {
        if (data.session.unlockedAfterAway()) screensKey++
    }

    val sync: SyncHost get() = data

    /** Phone-to-phone sync for this shop: the main phone's server and automatic sync (one per app). */
    val syncService: SyncService by lazy { SyncService(data) }
    val backup: BackupHost get() = data

    /** Google Drive backup: copies of the open business, in the background and on demand. */
    val cloud: CloudService by lazy { CloudService(app, this) }

    /** Why the last write to storage failed, or null while saving works (the app-wide warning shows it). */
    val saveError: String? get() = data.saveError

    /** Counts failed writes, so a closed warning comes back when saving fails again. */
    val saveFailures: Int get() = data.saveFailures

    /** Something the owner should know about how the data opened (a damaged file), or null. */
    val loadNotice: String? get() = data.loadNotice

    fun dismissLoadNotice() {
        data.loadNotice = null
    }

    /**
     * Waits for saves still being written (the app is going to the background, where Android may stop it at any
     * time). A bill takes a few milliseconds; a whole shop being written (after a restore, or tidying up after
     * thousands of changes) can take seconds, so the wait ends and the writing carries on by itself.
     */
    fun finishSaving() {
        val waiting = kotlin.concurrent.thread(name = "finish-saving") { runCatching { data.flush() } }
        runCatching { waiting.join(MAX_SAVE_WAIT_MS) }
    }

    /** Writes everything again (the warning's "Try again"). */
    fun retrySave() = data.retrySave()

    /** The last refused save or delete, shown as a short message whichever screen asked. */
    val lastRefusal: ShopData.Refusal? get() = data.lastRefusal

    /**
     * Lives as long as the app: loading, warm-up and other work that must not stop when a screen closes. Runs on the
     * main thread unless a block moves itself to a background dispatcher.
     */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Where heavy reads run (reports, PDF and Excel files, exports): off the main thread so the screen never freezes.
     * Screen tests on a simulated phone run it on the main thread so every tap's result is there before the next.
     */
    var worker: CoroutineDispatcher = Dispatchers.Default

    /** Files being made in the background right now; the app shows "Making the file…" while it is above 0. */
    var filesInProgress by mutableIntStateOf(0)

    val backupOperations = kotlinx.coroutines.sync.Mutex()

    var restoring by mutableStateOf(false)
        private set

    var restoreRecoveryFailed by mutableStateOf(false)
        private set

    /**
     * The shop as it is before a backup is read: the restore goes ahead only if nothing changed meanwhile, so the
     * copy kept for undoing it ([now]; null for a new, empty shop) misses nothing. Main thread, holding
     * [backupOperations]: a backup that was just finishing has then noted its own outcome in the settings.
     */
    fun restorePoint(): RestorePoint {
        val shop = CapturedBackup.capture(backup, app)
        return RestorePoint(shop, data.revision, if (shop.hasData) shop.backupLines() else null)
    }

    class RestorePoint internal constructor(
        val shop: CapturedBackup,
        internal val revision: Int,
        val now: ((SnapshotWriter) -> Unit)?,
    )

    private fun unchangedSince(point: RestorePoint): Boolean =
        data.backupGeneration === point.shop.backupGeneration && data.revision == point.revision

    /** Commit a prepared restore with restart recovery and without copying photos on the UI thread. */
    @Suppress("TooGenericExceptionCaught") // Every restore failure must recover the previous generation.
    suspend fun restorePrepared(
        prepared: AutoBackup.PreparedRestore,
        point: RestorePoint,
    ): Unit = backupOperations.withLock {
        if (restoring || !unchangedSince(point)) {
            withContext(NonCancellable + Dispatchers.IO) { prepared.photos?.deleteRecursively() }
            throw AutoBackup.ShopChanged()
        }
        val dir = checkNotNull(data.restoreDirectory)
        val files = RestoreFiles.forShop(dir)
        restoring = true
        data.restoreInProgress = true
        syncService.stopServer()
        syncService.stopAuto()
        staffLinks.stop()
        staffLink.stopAuto()
        var activated = false
        var recovered = true
        try {
            withContext(Dispatchers.IO) {
                data.flush()
                check(data.saveError == null) { "The current shop couldn't be saved" }
                files.prepare()
            }
            if (!unchangedSince(point)) throw AutoBackup.ShopChanged()
            withContext(Dispatchers.IO) {
                files.activate()
                activated = true
                recovered = false
                files.replacePhotos(prepared.photos)
            }
            if (!unchangedSince(point)) throw AutoBackup.ShopChanged()
            AutoBackup.applyRestore(data, AutoBackup.PreparedRestore(prepared.data, null), switchEncryption = false)
            val encryption = data.prepareEncryption(data.settings.backupKey.isNotBlank())
            if (encryption != null) {
                withContext(Dispatchers.IO) { encryption.run() }
                check(data.finishEncryption(encryption)) { "Couldn't finish data encryption" }
            }
            withContext(Dispatchers.IO) {
                data.flush()
                check(data.saveError == null) { "Couldn't save the restored shop" }
                files.commit()
            }
            recovered = true
            com.stockbook.app.util.Photos.version.intValue++
        } catch (e: Throwable) {
            if (activated) {
                recovered = false
                withContext(NonCancellable) {
                    backToShopBefore(files, dir)
                    recovered = true
                }
            }
            throw AutoBackup.notRestored(e)
        } finally {
            if (recovered) {
                withContext(NonCancellable + Dispatchers.IO) {
                    files.discardUnused()
                    prepared.photos?.deleteRecursively()
                }
                restoring = false
                data.restoreInProgress = false
                if (data.ready) afterLoad()
            } else {
                restoreRecoveryFailed = true
            }
        }
    }

    /**
     * A restore failed part-way: puts the files of the shop as it was back and opens it again. The half-restored
     * records leave the screens first (they show the loading spinner), so nothing reads them while they change.
     */
    private suspend fun backToShopBefore(files: RestoreFiles, dir: File) {
        withContext(Dispatchers.IO) { runCatching { data.flush() } }
        data.close()
        val storage = withContext(Dispatchers.IO) {
            files.recover()
            data.storageFor(dir)
        }
        if (storage == null) data.lockedDir = dir else open(storage)
        com.stockbook.app.util.Photos.version.intValue++
    }

    @Volatile private var loading = false

    /**
     * Opening the shop ran out of the phone's memory. The data is untouched; the app says so and offers to try
     * again ([retryLoading]) instead of opening an empty shop.
     */
    var notEnoughMemory by mutableStateOf(false)
        private set

    /**
     * Opens business [id] ([Businesses]) instead of the one open now: everything is saved, its sync stops, the app
     * locks (each business has its own PIN) and the other business is read. The screens start again afterwards.
     */
    fun switchBusiness(id: String) {
        if (restoring) return
        Businesses.rename(app, Businesses.current(app), data.settings.businessName)
        syncService.stopServer()
        syncService.stopAuto()
        staffLinks.stop()
        staffLink.stopAuto()
        data.close()
        data.session.user = null
        data.session.lock()
        Businesses.setCurrent(app, id)
        loading = false
        notEnoughMemory = false
        startLoading(Businesses.dir(app, id))
    }

    /** The language the demo shop is made in (the one chosen in setup), until it has been made. */
    private var demoLanguage = "en"

    /** True while the demo shop ([DemoShop]) is open. */
    val inDemo: Boolean get() = Businesses.current(app) == DemoShop.ID

    /**
     * Opens the demo shop (S5): a business of its own, made with a month of bills when it opens empty, so nothing of
     * it can reach the owner's shop. The screens start again afterwards, as for [switchBusiness].
     */
    fun openDemo(language: String) {
        demoLanguage = language
        Businesses.addDemo(app)
        switchBusiness(DemoShop.ID)
    }

    /** "Start my own shop": back to the owner's shop (still to be set up) and the demo deleted with all its files. */
    fun leaveDemo() {
        switchBusiness(Businesses.MAIN)
        Businesses.remove(app, DemoShop.ID)
    }

    /** After [notEnoughMemory]: tries opening the shop again. */
    fun retryLoading() {
        notEnoughMemory = false
        loading = false
        startLoading()
    }

    /** Starts reading the shop's data (once per app start, even if the screen is rotated while it loads). */
    fun startLoading(dir: File = Businesses.dir(app, Businesses.current(app))) {
        data.deviceKey = deviceKey
        if (data.ready || loading) return
        loading = true
        appScope.launch {
            // Encrypted data restored from another phone needs the backup password once (DataUnlockScreen).
            val opening = withContext(Dispatchers.IO) {
                BackupLeftovers.clear(app, startedAt)
                runCatching { data.storageFor(dir) }
            }
            if (opening.exceptionOrNull() is RestoreFiles.RecoveryFailed) {
                restoreRecoveryFailed = true
                return@launch
            }
            val storage = opening.getOrNull()
            if (storage == null) data.lockedDir = dir else loadNow(storage)
        }
    }

    /** The shop can't be opened without someone at the phone. */
    private val needsOwner: Boolean get() = lockedDir != null || notEnoughMemory || restoreRecoveryFailed

    /**
     * For background work started without the app (a Drive copy): opens the shop if it isn't open, and waits until it
     * is in memory. False if it can't be opened without the owner (data locked to another phone, not enough memory).
     */
    suspend fun awaitLoaded(): Boolean = withContext(Dispatchers.Main) {
        startLoading()
        withTimeoutOrNull(LOAD_WAIT_MS) {
            while (!data.ready && !needsOwner) delay(LOAD_POLL_MS)
            data.ready
        } ?: false
    }

    /** Reads the shop's data and shows it (any thread may call this; the work runs in [appScope]). */
    fun load(storage: ShopStorage) {
        appScope.launch { loadNow(storage) }
    }

    /**
     * A year of a busy shop's data takes a few seconds to read: it is read off the main thread behind a loading
     * screen, put in memory on the main thread, and the first screen's totals are added up in the background.
     */
    private suspend fun loadNow(storage: ShopStorage) {
        if (open(storage)) afterLoad()
    }

    /** Reads the shop's data and shows it; false if there wasn't enough memory ([notEnoughMemory]). */
    private suspend fun open(storage: ShopStorage): Boolean {
        val t0 = System.currentTimeMillis()
        val (loaded, preloadedLinks) = try {
            withContext(Dispatchers.IO) { data.read(storage) to data.prepareLinkSecrets(storage) }
        } catch (e: ShopData.NotEnoughMemory) {
            runCatching { android.util.Log.w("StockBook", "Not enough memory to open the shop", e) }
            notEnoughMemory = true
            return false
        }
        val t1 = System.currentTimeMillis()
        // Nothing reads shop records until show(): prepare the state and its indexes away from the UI thread.
        val t2 = withContext(Dispatchers.Default) {
            data.apply(storage, loaded, showNow = false, preloadedLinks = preloadedLinks)
            val appliedAt = System.currentTimeMillis()
            runCatching { data.warmUp() }
            appliedAt
        }
        data.show()
        runCatching {
            android.util.Log.i(
                "StockBook",
                "Data read in ${t1 - t0} ms, put in memory in ${t2 - t1} ms, " +
                    "totals in ${System.currentTimeMillis() - t2} ms (${data.entries.size} bills)",
            )
        }
        return true
    }

    /**
     * A staff phone's copy of the shop is encrypted, locked to the phone (T9): written to the new files off the main
     * thread, then swapped in. Nothing happens on an owner phone or when it is encrypted already.
     */
    fun secureStaffPhone() {
        val switch = data.encryptStaffPhone() ?: return
        appScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { switch.run() }.isSuccess }
            if (ok) data.finishEncryption(switch)
        }
    }

    private var totalsReady: Job? = null

    /**
     * After every change, adds up stock, costs and balances again in the background. The next screen finds them
     * ready instead of adding up years of bills while it opens.
     */
    private fun keepTotalsReady() {
        totalsReady?.cancel()
        totalsReady = appScope.launch {
            snapshotFlow { data.revision }.drop(1).collectLatest {
                delay(AFTER_SAVE_MS)
                if (data.ready) runCatching { onShopSnapshot { data.warmUp() } }
            }
        }
    }

    /** Once the data is in memory: open without a PIN if none is set, back up if due, start sync. */
    private fun afterLoad() {
        keepTotalsReady()
        // No PIN and no staff: open straight away. Setting a PIN later takes effect on the next start or "Lock app now".
        if (!data.lockEnabled) data.session.unlocked = true
        // The demo shop is made the first time it opens (before anything below looks at its settings).
        if (inDemo && DemoShop.isEmpty(data)) DemoShop.fill(data, demoLanguage)
        // A business just added (Settings → Businesses) starts with the name it was given.
        val listed = Businesses.list(app).firstOrNull { it.id == Businesses.current(app) }?.name.orEmpty()
        if (data.settings.businessName.isBlank() && listed.isNotBlank()) {
            data.updateSettings { it.copy(businessName = listed) }
        }
        // A business the list had lost (found again by its folder) gets its name back as soon as it opens.
        if (listed.isBlank()) Businesses.rename(app, Businesses.current(app), data.settings.businessName)
        AutoBackup.runIfDue(backup, app, appScope)
        cloud.schedule()
        appScope.launch(Dispatchers.IO) { cloud.refresh() }
        // Older paired phones had no local series ID. Give each installation one before it makes another bill.
        if (settings.current.syncPeer.isNotBlank() && settings.current.deviceId.isBlank()) {
            data.updateSettings { it.copy(deviceId = java.util.UUID.randomUUID().toString()) }
        }
        val st = settings.current
        if (st.syncCode.isNotBlank() && st.syncPeer.isBlank()) syncService.startServer()
        if (st.syncPeer.isNotBlank()) syncService.startAuto()
        // Linked staff phones: the owner phone listens for them; a staff phone syncs with its owner phone.
        if (st.staffLink != null) {
            secureStaffPhone()
            staffLink.startAuto()
        }
        // If the port can't be opened now, linking a phone (Staff phones) tries again and says why it can't.
        if (st.linkedDevices.any { it.linked }) appScope.launch(Dispatchers.IO) { runCatching { staffLinks.start() } }
    }

    private companion object {
        /** A year of a busy shop opens in a few seconds; background work gives up after this. */
        const val LOAD_WAIT_MS = 120_000L
        const val LOAD_POLL_MS = 200L

        /** The longest the app waits for saves when it goes to the background. */
        const val MAX_SAVE_WAIT_MS = 1_500L

        /** Lets the screen that saved open first. */
        const val AFTER_SAVE_MS = 60L
    }
}
