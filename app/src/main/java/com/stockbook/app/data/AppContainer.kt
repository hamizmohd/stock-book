package com.stockbook.app.data

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.stockbook.app.data.cloud.CloudService
import com.stockbook.app.data.ledger.ShopQueries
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
import com.stockbook.app.data.storage.ShopStorage
import com.stockbook.app.data.sync.StaffLinkClient
import com.stockbook.app.data.sync.StaffLinkServer
import com.stockbook.app.data.sync.SyncHost
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.Businesses
import com.stockbook.app.util.DeviceKey
import com.stockbook.app.util.KeystoreDeviceKey
import com.stockbook.app.util.Pins
import com.stockbook.app.util.Sync
import com.stockbook.app.util.SyncService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

    /** The app's short messages (shown by NoticeHost while the app is in front). */
    val notices = com.stockbook.app.util.Notices()

    /** Whether the phone can check a fingerprint (tests stand in a phone with a reader). */
    @Volatile var fingerprintReader: (Context) -> Boolean = { ctx ->
        androidx.biometric.BiometricManager.from(ctx).canAuthenticate(
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK,
        ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
    }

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
        if (data.ready) AutoBackup.runIfDue(backup, app, appScope)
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
     * time). Each one takes a few milliseconds.
     */
    fun finishSaving() {
        runCatching { data.flush() }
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
            val storage = withContext(Dispatchers.IO) { runCatching { data.storageFor(dir) }.getOrNull() }
            if (storage == null) data.lockedDir = dir else loadNow(storage)
        }
    }

    /**
     * For background work started without the app (a Drive copy): opens the shop if it isn't open, and waits until it
     * is in memory. False if it can't be opened without the owner (data locked to another phone, not enough memory).
     */
    suspend fun awaitLoaded(): Boolean = withContext(Dispatchers.Main) {
        startLoading()
        withTimeoutOrNull(LOAD_WAIT_MS) {
            while (!data.ready && lockedDir == null && !notEnoughMemory) delay(LOAD_POLL_MS)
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
        val t0 = System.currentTimeMillis()
        val (loaded, preloadedLinks) = try {
            withContext(Dispatchers.IO) { data.read(storage) to data.prepareLinkSecrets(storage) }
        } catch (e: ShopData.NotEnoughMemory) {
            runCatching { android.util.Log.w("StockBook", "Not enough memory to open the shop", e) }
            notEnoughMemory = true
            return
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
        afterLoad()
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

    /** Once the data is in memory: open without a PIN if none is set, back up if due, start sync. */
    private fun afterLoad() {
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
    }
}
