package com.stockbook.app.data

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.stockbook.app.data.ledger.Batch
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.ledger.Totals
import com.stockbook.app.data.repo.AccountRepository
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.repo.BankRepository
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.repo.PartyRepository
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.repo.StaffRepository
import com.stockbook.app.data.repo.StoreRepository
import com.stockbook.app.data.storage.BackupHost
import com.stockbook.app.data.storage.DataKeyFile
import com.stockbook.app.data.storage.EncryptedShopStorage
import com.stockbook.app.data.storage.FileShopStorage
import com.stockbook.app.data.storage.LinkSecrets
import com.stockbook.app.data.storage.RestoreFiles
import com.stockbook.app.data.storage.ShopFileReader
import com.stockbook.app.data.storage.ShopJournal
import com.stockbook.app.data.storage.ShopStorage
import com.stockbook.app.data.storage.SnapshotWriter
import com.stockbook.app.data.sync.HybridClock
import com.stockbook.app.data.sync.SyncHost
import com.stockbook.app.data.sync.SyncMerger
import com.stockbook.app.data.sync.shopTables
import com.stockbook.app.util.DataCrypto
import com.stockbook.app.util.DeviceKey
import com.stockbook.app.util.Display
import com.stockbook.app.util.Photos
import com.stockbook.app.util.Pins
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.money
import com.stockbook.app.util.q
import com.stockbook.app.util.t
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Offline data store. All data lives in Compose snapshot state (so screens update automatically).
 *
 * Storage is fast at any size: `stockbook.json` is a full snapshot and `stockbook.log` is a journal.
 * Each change appends only the records that changed (one line each) on a background thread, so saving
 * a bill costs the same with 100 or 100,000 bills. Every few thousand changes the snapshot is rewritten
 * in the background and the journal starts again. Loading reads the snapshot and replays the journal;
 * a half-written last line (power cut) is skipped.
 *
 * One per app, made and owned by the app container ([AppContainer.data]); it was the global object Db until A8.
 * Screens never hold it: they get ShopQueries, repositories and the sync / backup hosts from the container.
 */
class ShopData(
    /** Who is logged in (the owner when nobody is). */
    val session: Session = Session(),
) : com.stockbook.app.data.sync.StaffLinkHost,
    BackupHost {
    /** Where the data is kept (files on the phone; memory in some tests). Set when the data is opened. */
    private var storage: ShopStorage? = null

    /**
     * This phone's own key (Android Keystore), which locks the data file's key while the data is encrypted. Null in
     * tests that don't test encryption: the data then stays in plain files.
     */
    var deviceKey: DeviceKey? = null

    /** Set when the data on this phone is encrypted but its key is locked to another phone: ask the backup password. */
    var lockedDir by mutableStateOf<File?>(null)

    /**
     * The storage in [dir]: encrypted files if a key file is there (the owner set a backup password), else the plain
     * files. Null if the data is encrypted and this phone can't open it: it came from another phone (Google restore,
     * phone transfer) and the backup password is needed once ([unlockData]).
     */
    fun storageFor(dir: File): ShopStorage? {
        RestoreFiles.recoverIfNeeded(dir)
        val keyFile = DataKeyFile(dir)
        if (!keyFile.exists()) return FileShopStorage(dir)
        val key = deviceKey?.let { keyFile.openOnThisPhone(it) } ?: return null
        // Plain files left by a switch that was cut short: the encrypted copy was complete before the key file was
        // written, so they are no longer needed.
        FileShopStorage(dir).takeIf { it.hasData() }?.deleteFiles()
        return EncryptedShopStorage(dir, key)
    }

    /** Opens encrypted data with the backup password and locks its key to this phone too. Null if the password is wrong. */
    fun unlockData(dir: File, password: String): ShopStorage? {
        val keyFile = DataKeyFile(dir)
        val key = keyFile.openWithPassword(password) ?: return null
        deviceKey?.let { keyFile.lockToThisPhone(key, it) }
        return EncryptedShopStorage(dir, key)
    }

    /**
     * Encrypts the data file under the backup password ([on]) or puts it back in plain files. The new files are
     * written and read back before the old ones are deleted, so a failure leaves the data where it was. With a new
     * password the data key stays and only the key file changes. Returns false if nothing could be done.
     */
    override fun setDataEncryption(on: Boolean): Boolean {
        val switch = prepareEncryption(on) ?: return false
        return runCatching { switch.run() }.isSuccess && finishEncryption(switch)
    }

    /**
     * Switching encryption in three steps, so the slow part runs off the main thread: [prepareEncryption] copies the
     * lists (main thread), [EncryptionSwitch.run] writes them to the new files and checks they read back the same
     * (any thread), [finishEncryption] swaps the files (main thread). Until then the shop keeps saving to its
     * current files, and anything saved meanwhile is written to the new ones before the old ones are deleted.
     */
    inner class EncryptionSwitch internal constructor(
        internal val on: Boolean,
        internal val from: ShopStorage,
        /** The new files, or null when the data is already as wanted (only the key file may change). */
        internal val to: ShopStorage?,
        private val write: (SnapshotWriter) -> Unit,
        internal val revAtCopy: Int,
        /** Locked to this phone only, without a backup password (a linked staff phone, T9). */
        internal val phoneOnly: Boolean = false,
    ) : com.stockbook.app.data.storage.DataEncryptionSwitch {
        override fun run() {
            // What was being saved goes first. Waiting for it belongs here, not on the main thread: right after a
            // restore that is the whole shop, seconds of writing.
            from.flush()
            to?.let { moveTo(it, write) }
        }
    }

    override fun prepareEncryption(on: Boolean): EncryptionSwitch? = prepareEncryption(on, phoneOnly = false)

    private fun prepareEncryption(on: Boolean, phoneOnly: Boolean): EncryptionSwitch? {
        val cur = storage ?: return null
        // Encrypting needs the backup password's key, except on a staff phone (locked to the phone only).
        val needsPassword = on && !phoneOnly
        if (deviceKey == null || (needsPassword && settings.backupKey.isBlank())) return null
        val to = when {
            on && cur !is EncryptedShopStorage -> EncryptedShopStorage(cur.dir, DataCrypto.newKey())
            !on && cur is EncryptedShopStorage -> FileShopStorage(cur.dir)
            else -> null
        }
        return EncryptionSwitch(on, cur, to, journal.snapshotLists(), rev, phoneOnly)
    }

    /**
     * A linked staff phone keeps its copy of the shop encrypted (T9): staff phones are often personal phones that
     * leave the shop. The key is locked to this phone only (no password needed: the copy can always come again from
     * the owner phone). Null when there is nothing to do (not a staff phone, or encrypted already). Run it in the
     * three steps of [EncryptionSwitch].
     */
    fun encryptStaffPhone(): EncryptionSwitch? {
        if (settings.staffLink == null || storage is EncryptedShopStorage) return null
        return prepareEncryption(on = true, phoneOnly = true)
    }

    override fun finishEncryption(switch: com.stockbook.app.data.storage.DataEncryptionSwitch): Boolean = runCatching {
        val s = switch as EncryptionSwitch
        val device = checkNotNull(deviceKey)
        check(storage === s.from) { "the data storage changed meanwhile" }
        val keyFile = DataKeyFile(s.from.dir)
        val to = s.to
        when {
            s.on && to == null -> keyFile.write((s.from as EncryptedShopStorage).dataKey, device, settings.backupKey)

            s.on -> {
                val enc = to as EncryptedShopStorage
                if (s.phoneOnly) {
                    keyFile.writeDeviceOnly(enc.dataKey, device)
                } else {
                    keyFile.write(enc.dataKey, device, settings.backupKey)
                }
                check(keyFile.openOnThisPhone(device)?.contentEquals(enc.dataKey) == true) { "key file unreadable" }
                swapTo(enc, s.revAtCopy)
                (s.from as? FileShopStorage)?.deleteFiles()
            }

            to != null -> {
                swapTo(to, s.revAtCopy)
                keyFile.delete()
                (s.from as EncryptedShopStorage).deleteFiles()
            }
        }
        journal.journalWritten()
        true
    }.getOrElse {
        runCatching { Log.w("StockBook", "Couldn't switch data encryption; the data stays as it was", it) }
        false
    }

    /**
     * Saves go to [target] from now on. Anything saved while the new files were being written went to the old ones,
     * so then everything is written to the new files at once, before the old ones are deleted.
     */
    private fun swapTo(target: ShopStorage, revAtCopy: Int) {
        storage = target
        if (rev != revAtCopy) {
            journal.retrySave()
            flush()
            check(saveError == null) { "Couldn't write the new data file: $saveError" }
        }
    }

    /**
     * Writes [write]'s lines to [target] now, and checks they read back the same: line by line, comparing a
     * SHA-256 of the lines written with one of the lines read back, so a big shop is never held twice as text.
     */
    private fun moveTo(target: ShopStorage, write: (SnapshotWriter) -> Unit) {
        var err: Throwable? = null
        target.writeSnapshot(write) { err = it }
        target.flush()
        err?.let { throw it }
        val written = linesDigest { line -> write(SnapshotWriter(line)) }
        val read = linesDigest { line -> target.readSnapshot { if (it.isNotEmpty()) line(it) } }
        check(written.contentEquals(read)) { "the new data file did not read back the same" }
    }

    /** SHA-256 of the lines [lines] gives, each ending with a line break. */
    private fun linesDigest(lines: ((String) -> Unit) -> Unit): ByteArray {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        lines {
            md.update(it.toByteArray())
            md.update('\n'.code.toByte())
        }
        return md.digest()
    }

    /** Bumped on every change; cached totals (stock, balances…) are recomputed only when it moves. */
    private var rev by mutableIntStateOf(0)

    /** The shop's records in memory ([ShopState]); the properties below hand them out to existing callers. */
    val state = ShopState()

    /** The only writer of [state]; handed to the repositories, the sync merge and restore. */
    private val w = state.writer()

    init {
        // Formatting, translations and photos follow this shop.
        Display.settings = { state.settings }
        Photos.folder = { imagesDir }
        // Entry type, role and unit names (in :core) are shown in the shop's language.
        Messages.current = Messages { com.stockbook.app.util.t(it) }
    }

    /** Reading and changing the settings. */
    val settingsRepo = SettingsRepository(w) { save() }

    /** Bills: numbering, saving, transfers, deleting. The activity log's wording is made here (it formats money). */
    val entriesRepo: EntryRepository by lazy {
        EntryRepository(
            w,
            EntryRepository.Access(policy = { session.policy }, refuse = ::refuse, deny = { denied(it) }),
            audit = auditRepo,
            avgCost = ::avgCostMap,
            describe = object : EntryRepository.Describe {
                override fun added(e: Entry) = "${e.numberStr} added · ${money(e.amount.rupees())}"

                override fun changed(old: Entry, new: Entry) = "${new.numberStr} changed: ${changeSummary(old, new)}"

                override fun deleted(e: Entry) = "${e.numberStr} deleted · ${money(e.amount.rupees())}"
            },
            save = ::save,
            revision = { rev },
            saveEntry = ::saveEntryChanges,
        )
    }

    /** The activity log and the recycle bin. */
    val auditRepo by lazy {
        AuditRepository(
            w,
            policy = { session.policy },
            refuse = ::refuse,
            userName = { session.user?.name ?: "Owner" },
            nextNumber = { key -> entriesRepo.nextIn(key) },
            save = ::save,
        )
    }

    /** Stores / godowns: adding, renaming, deleting (with their items and bills). */
    val storesRepo by lazy {
        StoreRepository(
            w,
            policy = { session.policy },
            refuse = ::refuse,
            deny = { denied(it) },
            afterDelete = {
                unlinkOrphanBankLines()
                ensureStore()
            },
            save = ::save,
        )
    }

    /** Bank statement lines and matching them to bills. */
    val bankRepo by lazy { BankRepository(w, policy = { session.policy }, refuse = ::refuse, save = ::save) }

    /** Customers, suppliers and their price lists. */
    val partiesRepo by lazy {
        PartyRepository(
            w,
            policy = { session.policy },
            refuse = ::refuse,
            logDeleted = { e, summary -> logAudit("delete", e, summary, e) },
            afterEntriesRemoved = ::unlinkOrphanBankLines,
            save = ::save,
        )
    }

    /** Cash and bank accounts. */
    val accountsRepo by lazy {
        AccountRepository(
            w,
            policy = { session.policy },
            refuse = ::refuse,
            deny = { denied(it) },
            save = ::save,
        )
    }

    /** Staff members and their PINs (owner only). */
    val staffRepo by lazy { StaffRepository(w, policy = { session.policy }, refuse = ::refuse, save = ::save) }

    /** Saving and deleting items. */
    val itemsRepo by lazy {
        ItemRepository(
            w,
            policy = { session.policy },
            refuse = ::refuse,
            photo = { File(imagesDir, "$it.jpg") },
            deny = { denied(it) },
            note = { auditRepo.note(it) },
            save = ::save,
        )
    }

    val stores: List<Store> get() = state.stores
    val categories: List<Category> get() = state.categories
    val items: List<Item> get() = state.items
    val parties: List<Party> get() = state.parties
    val entries: List<Entry> get() = state.entries
    val accounts: List<Account> get() = state.accounts
    val staff: List<Staff> get() = state.staff
    val bankLines: List<BankLine> get() = state.bankLines
    val priceLists: List<PriceList> get() = state.priceLists
    val audits: List<Audit> get() = state.audits
    override var settings: Settings
        get() = state.settings
        set(v) {
            w.settings = v
        }

    /** The app needs the lock screen when the owner set a PIN or any staff exist. */
    val lockEnabled: Boolean get() = settings.pin.isNotEmpty() || staff.any { it.usesApp }

    /** True once data is in memory. The app shows a loading screen until then. */
    var ready by mutableStateOf(false)
        private set

    /**
     * What the owner should know about the last load: the data file was damaged and the previous copy was opened,
     * or damaged records were skipped. Null when the data opened normally (or after the owner read it).
     */
    var loadNotice by mutableStateOf<String?>(null)

    /** Loads synchronously (tests, small data). */
    fun init(dir: File) = init(storageFor(dir) ?: error("The data is locked to another phone"))

    fun init(s: ShopStorage) {
        if (storage != null) return
        apply(s, read(s))
    }

    /**
     * Reads and parses the data files on all CPU cores; call on a background thread.
     * If the files can't be read they are kept aside (never overwritten) and the app starts empty.
     */
    fun read(dir: File): ShopFileReader.Loaded? = storageFor(dir)?.let { read(it) }

    fun read(s: ShopStorage): ShopFileReader.Loaded? = runCatching {
        ShopFileReader.read(s, tableDefs)
    }.getOrElse { e ->
        // Running out of the phone's memory says nothing about the data: it stays exactly as it is (not set aside as
        // damaged, which would open an empty shop and let new bills be saved over it), and the app says so.
        if (ShopFileReader.outOfMemory(e)) throw NotEnoughMemory(e)
        s.keepUnreadable()
        null
    }

    /** Opening the shop ran out of the phone's memory. The data files are untouched; trying again may work. */
    class NotEnoughMemory(cause: Throwable) : Exception("Not enough memory to open the shop", cause)

    private fun loadNoticeFor(d: ShopFileReader.Loaded): String? = listOfNotNull(
        t("The data file was damaged, so the previous copy was opened. Check recent bills: some may be missing.")
            .takeIf { d.fromBackup },
        t("{0} damaged records could not be opened and were left out. A copy is kept on the phone.", d.skipped)
            .takeIf { d.skipped > 0 },
        t(
            "The phone lost power while saving last time. {0} older changes left over from before that save were " +
                "set aside (a copy is kept on the phone); the saved data is complete.",
            d.staleJournal,
        ).takeIf { d.staleJournal > 0 },
    ).joinToString("\n\n").ifBlank { null }

    /** Puts data read by [read] into memory. Call on the main thread (only swaps lists, no parsing). */
    fun apply(dir: File, data: ShopFileReader.Loaded?, showNow: Boolean = true) =
        apply(storageFor(dir) ?: error("The data is locked to another phone"), data, showNow)

    /** As [apply], for data read from any storage. */
    @Suppress("UNCHECKED_CAST")
    fun apply(
        s: ShopStorage,
        data: ShopFileReader.Loaded?,
        showNow: Boolean = true,
        preloadedLinks: PreparedLinks? = null,
    ) {
        if (ready || storage != null) return
        storage = s
        stamps.clear()
        tombs.clear()
        loadNotice = data?.let { loadNoticeFor(it) }
        if (data != null) {
            putTables(data)
            stamps.putAll(data.stamps)
            tombs.putAll(data.tombs)
        }
        // The clock carries on from the newest stamp on disk (ours or one received from another phone), so a
        // restart can't make this phone stamp new edits earlier than records it already holds.
        hybridClock.reset()
        // Stamps beyond the limit came from a phone whose clock was far ahead (older versions accepted them).
        // They are brought back to this phone's current time, so the clock isn't dragged forward and the records
        // can be edited again (here, or by a normal edit from another phone).
        val limit = hybridClock.limit()
        val nowWall = wallClock()
        fun fix(v: LongArray) {
            if (v[0] > limit) v[0] = nowWall
            if (v[1] > limit) v[1] = nowWall
        }
        stamps.values.forEach(::fix)
        tombs.values.forEach(::fix)
        stamps.values.forEach { hybridClock.observe(maxOf(it[0], it[1])) }
        tombs.values.forEach { hybridClock.observe(maxOf(it[0], it[1])) }
        if (settings.lastSync <= limit) hybridClock.observe(settings.lastSync)
        journal.markAllWritten(data?.journalLines)
        ensureStore()
        Pins.upgradeStored(settingsRepo, staffRepo)
        val secretsInData = openLinkSecrets(s, preloadedLinks)
        val hsnFilled = fillLineHsn()
        if (showNow) ready = true
        // Data from an older version: written again in full (without the staff phones' secrets, with the bills'
        // HSN codes), so nothing older is left in the files. Likewise after a power cut left the journal of an older
        // snapshot: until the shop is written again, every new bill would go after that journal's line and be set
        // aside at the next start.
        writeAgainInFull(secretsInData, hsnFilled, data?.journalFromOlderSnapshot == true)
    }

    /** Writes the whole shop again (a new snapshot and an empty journal) when any of [reasons] holds. */
    private fun writeAgainInFull(vararg reasons: Boolean) {
        if (reasons.none { it }) return
        journal.compactNext()
        save()
    }

    /** The staff phones' secrets, kept apart from the data file (T4, [LinkSecrets]). */
    private var linkSecrets: LinkSecrets? = null

    /** The linked-phone secrets are opened with the rest of the shop on a background thread. */
    fun prepareLinkSecrets(s: ShopStorage): PreparedLinks = PreparedLinks.read(s) { deviceKey }

    /**
     * Puts the staff phones' secrets back into the settings from their own file. Returns true when the data file
     * itself still had secrets (written by an older version): they move to the secrets file.
     */
    private fun openLinkSecrets(s: ShopStorage, preloaded: PreparedLinks?): Boolean {
        val prepared = preloaded ?: prepareLinkSecrets(s)
        val links = prepared.store
        linkSecrets = links
        val inData = LinkSecrets.of(settings).isNotEmpty()
        settings = LinkSecrets.with(settings, prepared.values)
        links.keep(settings)
        return inData
    }

    /**
     * T3: bills saved before lines kept their HSN code get it once, from the item as it is now (the best there is),
     * and the next save writes them in full. Their edit stamps stay, so this is no edit for other phones. True if
     * any bill changed.
     */
    private fun fillLineHsn(): Boolean {
        val hsn = state.items.filter { it.hsn.isNotBlank() }.associate { it.id to it.hsn }
        if (hsn.isEmpty()) return false
        var changed = false
        val filled = w.entries.map { e ->
            if (e.lines.none { it.hsn.isBlank() && it.itemId in hsn }) return@map e
            changed = true
            e.copy(
                lines = e.lines.map { l -> if (l.hsn.isBlank()) hsn[l.itemId]?.let { l.copy(hsn = it) } ?: l else l },
            )
        }
        // Put in at once: one bill at a time took seconds with two years of bills.
        if (changed) w.entries.replace(filled)
        return changed
    }

    /**
     * Adds up stock, balances and the grouped bill lists once, before the first screen is drawn. With a year of
     * bills this takes a few seconds: the app start calls it on a background thread (after [apply] with
     * showNow = false, before [show]) so the loading spinner keeps turning instead of the screen freezing.
     */
    fun warmUp() = queries.warmUp()

    /** Lets the screens appear (after [apply] with showNow = false). */
    fun show() {
        if (storage != null) ready = true
    }

    private fun ensureStore() {
        if (stores.isEmpty()) w.stores.add(Store(name = "Main Store"))
        if (accounts.none {
                it.id == CASH_ACCOUNT
            }
        ) {
            w.accounts.add(0, Account(CASH_ACCOUNT, "Cash in Hand", AccountType.CASH))
        }
        if (accounts.none {
                it.id == BANK_ACCOUNT
            }
        ) {
            w.accounts.add(Account(BANK_ACCOUNT, "Bank Account", AccountType.BANK))
        }
        if (stores.none { it.id == settings.currentStoreId }) {
            settings = settings.copy(currentStoreId = stores.first().id)
        }
        save()
    }

    override val hasData: Boolean get() = items.isNotEmpty() || parties.isNotEmpty() || entries.isNotEmpty()

    /** Folder for item photos, next to the data file. */
    override val imagesDir: File get() = com.stockbook.app.util.Businesses.imagesDirFor(storage?.dir ?: File("."))

    val currentStore: Store get() = queries.currentStore
    val storeId: String get() = queries.storeId

    fun storeItems(): List<Item> = queries.storeItems()
    fun storeEntries(): List<Entry> = queries.storeEntries()

    /**
     * Changes whenever any data changes. Screens redo their heavy sums only when this moves
     * (`remember(ShopData.revision, …)`), not on every redraw.
     */
    val revision: Int get() = rev

    /** All bills of a party, in the order they were added. */
    fun partyEntries(partyId: String): List<Entry> = queries.partyEntries(partyId)

    /** All bills that have a line for this item. */
    fun itemEntries(itemId: String): List<Entry> = queries.itemEntries(itemId)

    // ---------- persistence ----------

    override fun toJson(): JSONObject = JSONObject()
        .put("version", 1)
        .put("settings", settings.toJson())
        .putList("stores", stores, Store::toJson)
        .putList("categories", categories, Category::toJson)
        .putList("items", items, Item::toJson)
        .putList("parties", parties, Party::toJson)
        .putList("entries", entries, Entry::toJson)
        .putList("accounts", accounts, Account::toJson)
        .putList("staff", staff, Staff::toJson)
        .putList("bankLines", bankLines, BankLine::toJson)
        .putList("priceLists", priceLists, PriceList::toJson)
        .putList("audits", audits, Audit::toJson)
        .putList("attendance", state.attendance, Attendance::toJson)

    private fun <T> JSONObject.putList(key: String, list: List<T>, toJson: (T) -> JSONObject): JSONObject =
        put(key, JSONArray().also { a -> for (x in list) a.put(toJson(x)) })

    private fun <T> JSONObject.list(key: String, f: (JSONObject) -> T): List<T> {
        val a = optJSONArray(key) ?: return emptyList()
        return (0 until a.length()).map { f(a.getJSONObject(it)) }
    }

    fun fromJson(o: JSONObject) {
        val s = o.optJSONObject("settings")?.let { Settings.from(it) } ?: Settings()
        val st = o.list("stores", Store::from)
        val c = o.list("categories", Category::from)
        val i = o.list("items", Item::from)
        val p = o.list("parties", Party::from)
        val e = o.list("entries", Entry::from)
        val a = o.list("accounts", Account::from)
        val sf = o.list("staff", Staff::from)
        val bl = o.list("bankLines", BankLine::from)
        val pl = o.list("priceLists", PriceList::from)
        val au = o.list("audits", Audit::from)
        val at = o.list("attendance", Attendance::from)
        settings = s
        w.stores.replace(st)
        w.categories.replace(c)
        w.items.replace(i)
        w.parties.replace(p)
        w.entries.replace(e)
        w.accounts.replace(a)
        w.staff.replace(sf)
        w.bankLines.replace(bl)
        w.priceLists.replace(pl)
        w.audits.replace(au)
        w.attendance.replace(at)
    }

    /** The settings and the ten tables from data read off storage or out of a backup. */
    @Suppress("UNCHECKED_CAST")
    private fun putTables(data: ShopFileReader.Loaded) {
        settings = data.settings ?: Settings()
        fun <T> l(name: String) = (data.tables[name] ?: emptyList()).toList() as List<T>
        w.stores.replace(l("stores"))
        w.categories.replace(l("categories"))
        w.items.replace(l("items"))
        w.parties.replace(l("parties"))
        w.entries.replace(l("entries"))
        w.accounts.replace(l("accounts"))
        w.staff.replace(l("staff"))
        w.bankLines.replace(l("bankLines"))
        w.priceLists.replace(l("priceLists"))
        w.audits.replace(l("audits"))
        w.attendance.replace(l("attendance"))
    }

    /** Replace everything with a backup (its whole text). Throws if it is not a valid backup. */
    override fun restore(json: String) = applyBackup(
        readBackup { line ->
            json.lineSequence().forEach(line)
            true
        },
    )

    // Restore deliberately discards sync stamps and tombstones; backups need only immutable records.
    override fun backupLines(): (SnapshotWriter) -> Unit = journal.snapshotLists(includeSyncMetadata = false)

    internal val restoreDirectory: File? get() = storage?.dir

    @Volatile override var backupGeneration: Any = Any()
        private set

    @Volatile internal var restoreInProgress = false
    override val syncGeneration: Any get() = backupGeneration
    override val syncAvailable: Boolean get() = !restoreInProgress

    override fun readBackup(source: ((String) -> Unit) -> Boolean): ShopFileReader.Loaded =
        ShopFileReader.readBackup(source, tableDefs)

    override fun applyBackup(data: ShopFileReader.Loaded) {
        backupGeneration = Any()
        putTables(data)
        // A backup has no staff phone secrets (T4). Restored on the phone that made it, they come back from this
        // phone's own secrets file; on another phone the staff phones are linked again.
        linkSecrets?.let { settings = LinkSecrets.with(settings, it.read()) }
        journal.compactNext()
        ensureStore()
        Pins.upgradeStored(settingsRepo, staffRepo)
        ready = true
    }

    /** Tests: forget what is in memory and load again from [dir], as after an app restart. */
    fun reopen(dir: File) = reopen(storageFor(dir) ?: error("The data is locked to another phone"))

    /** Tests: as [reopen], from any storage. */
    fun reopen(s: ShopStorage) {
        close()
        init(s)
    }

    /**
     * Saves everything and closes the data: the lists are emptied and nothing is open until [init] or [apply] opens
     * a shop again (switching business).
     */
    fun close() {
        backupGeneration = Any()
        flush()
        storage = null
        ready = false
        lockedDir = null
        // The emptied settings below must not be written over this shop's staff phone secrets.
        linkSecrets = null
        journal.reset()
        fromJson(JSONObject())
        queries.releaseBillLists()
    }

    // ---------- journal ----------

    /** The ten synced tables, in file order ([shopTables]). */
    private val tableDefs by lazy { shopTables(w) }

    /** Saving: what changed goes to the journal, now and then the whole snapshot ([ShopJournal]). */
    private val journal by lazy {
        ShopJournal(tables = { tableDefs }, settings = { settings }, storage = { storage }, clock = ::clock)
    }

    /** Per record ("table/id"): [time of the edit, time it last changed here]; kept by [journal], shared with sync. */
    private val stamps get() = journal.stamps

    /** Deleted records, same layout, so a delete on one phone also deletes on the other. */
    private val tombs get() = journal.tombs

    /**
     * Why the last write to the phone's storage failed (storage full, ...), or null while saving works.
     * The app shows a warning while this is set: until a write succeeds, new bills exist only in memory.
     */
    val saveError: String? get() = journal.saveError

    /** Counts failed writes, so the warning comes back if it was closed and saving fails again. */
    val saveFailures: Int get() = journal.saveFailures

    /** Tries again to put everything on disk (the "Try again" button of the warning, and after freeing space). */
    fun retrySave() {
        rev++
        journal.retrySave()
    }

    /** Records what changed since the last save and writes it in the background. */
    fun save() {
        rev++
        linkSecrets?.keep(settings)
        journal.save()
    }

    /** The bill repository knows exactly which entries it changed; the journal verifies its base before using them. */
    private fun saveEntryChanges(base: List<Entry>, changed: List<Entry>) {
        rev++
        linkSecrets?.keep(settings)
        journal.save(base, changed)
    }

    // ---------- sync between phones ----------

    /** This phone's clock for stamping edits ([HybridClock]). Tests replace it to act as a phone whose clock is wrong. */
    var hybridClock = HybridClock()

    /** Strictly increasing milliseconds for stamping a change; see [HybridClock.now]. */
    fun clock(): Long = hybridClock.now()

    /** The phone's own clock (reports use it for "today"). */
    override fun wallClock(): Long = hybridClock.wall()

    /** Sending and merging changes between phones ([SyncMerger]); it shares the stamps and what is on disk. */
    private val merger by lazy {
        SyncMerger(
            tables = { tableDefs },
            stamps = stamps,
            tombs = tombs,
            clock = { hybridClock },
            written = journal.written,
            journal = journal::append,
            afterMerge = {
                entriesRepo.renumberDuplicates()
                entriesRepo.catchUpUnits()
                unlinkOrphanBankLines()
                ensureStore()
            },
        )
    }

    /** How many records the last merge ignored because their stamp was too far ahead. Shown on the sync screen. */
    override val skippedFuture: Int get() = merger.skippedFuture

    /** Records changed on this phone (or received from others) after [since], for sending to another phone. */
    override fun changesSince(since: Long): JSONObject = merger.changesSince(since)

    override fun pendingCount(since: Long): Int = merger.pendingCount(since)

    /** Merges changes from another phone ([SyncMerger.applyChanges]). Returns how many records changed here. */
    override fun applyChanges(o: JSONObject, force: Boolean): Int = merger.applyChanges(o, force)

    override fun changesSource(since: Long): com.stockbook.app.data.sync.ChangeSource = merger.source(since)

    override fun prepareChanges(o: JSONObject): com.stockbook.app.data.sync.PreparedChanges = merger.prepare(o)

    override fun applyChanges(
        o: JSONObject,
        force: Boolean,
        prepared: com.stockbook.app.data.sync.PreparedChanges,
    ): Int = merger.applyChanges(o, force, prepared)

    override fun applyPiece(
        o: JSONObject,
        force: Boolean,
        prepared: com.stockbook.app.data.sync.PreparedChanges,
    ): com.stockbook.app.data.sync.Merged = merger.applyPiece(o, force, prepared).also { rev++ }

    override fun finishMerge(skipped: Int) = merger.finishMerge(skipped)

    /** A new phone with nothing entered yet: on its first sync it takes the main phone's data as it is. */
    override fun isEmptyShop(): Boolean = items.isEmpty() && entries.isEmpty() && parties.isEmpty()

    override fun noChanges(): JSONObject = merger.noChanges()

    // ---------- linked staff phones (docs/STAFF_PHONES.md) ----------

    override val staffMembers: List<Staff> get() = staff

    override fun recordOf(table: String, id: String): Any? =
        tableDefs.firstOrNull { it.name == table }?.let { t -> t.list().firstOrNull { t.id(it) == id } }

    override fun localStamp(table: String, id: String): Long = merger.localStamp(table, id)

    override fun observeStamp(at: Long) = merger.observe(at)

    override fun restamp(table: String, id: String): JSONObject? = merger.restamp(table, id).also { rev++ }

    override fun replaceAllWith(changes: JSONObject) = replaceAllWith(newCopy().apply { add(changes) })

    override fun newCopy(): com.stockbook.app.data.sync.IncomingCopy =
        com.stockbook.app.data.sync.IncomingCopy(tableDefs)

    override fun replaceAllWith(copy: com.stockbook.app.data.sync.IncomingCopy) {
        // The whole data file is written again with the new copy (the old records must not stay on disk).
        journal.compactNext()
        merger.replaceAll(copy)
        save()
    }

    override fun saveNow() {
        save()
        flush()
        check(saveError == null) { "Couldn't save on this phone: $saveError" }
    }

    /** After joining: drop this phone's own blank default store(s) now that the main phone's stores are here. */
    override fun dropEmptyLocalStores() {
        // Only this phone's own blank store goes, and only when the main phone's stores are here to replace it.
        // (Removing every unused store emptied the list, and crashed, when the main phone had no items or bills yet.)
        val used = (items.map { it.storeId } + entries.map { it.storeId }).toHashSet()
        val own = settings.currentStoreId
        if (stores.size > 1 && own !in used) w.stores.removeAll { it.id == own }
        if (stores.none { it.id == settings.currentStoreId }) {
            settings = settings.copy(currentStoreId = stores.first().id)
        }
        save()
    }

    /** Waits until everything is on disk (before a backup copy or in tests). */
    fun flush() {
        storage?.flush()
    }

    // ---------- who may do what ----------

    /**
     * The lock behind the screens. Screens hide what a staff role may not do; these checks make sure that a hidden
     * or forgotten button, or a screen reached another way, still can't change the data. A refused action changes
     * nothing and comes back as [SaveResult.Denied] with the reason; it is also kept in [lastRefusal] so the app shows it
     * on screen whichever screen asked. Merging from another phone and restoring a backup are not staff actions and are
     * not checked here.
     */
    private fun refuse(allowed: Boolean, action: String): SaveResult.Denied? {
        if (allowed) return null
        runCatching { Log.w("StockBook", "Refused for role ${session.role}: $action") }
        return denied(t("Your role ({0}) is not allowed to do this. Ask the owner.", session.role.label))
    }

    /** A refusal, kept so the app can show it on screen wherever it happened. [seq] tells two equal refusals apart. */
    class Refusal(val reason: String, val seq: Int)

    var lastRefusal by mutableStateOf<Refusal?>(null)
        private set
    private var refusals = 0

    private fun denied(reason: String): SaveResult.Denied {
        lastRefusal = Refusal(reason, ++refusals)
        return SaveResult.Denied(reason)
    }

    // ---------- mutations ----------

    override fun updateSettings(f: (Settings) -> Settings) = settingsRepo.update(f)

    fun selectStore(id: String) = settingsRepo.selectStore(id)

    fun saveStore(s: Store): SaveResult = storesRepo.save(s)

    fun deleteStore(id: String): SaveResult = storesRepo.delete(id)

    fun saveCategory(c: Category): SaveResult = itemsRepo.saveCategory(c)

    fun saveAccount(a: Account): SaveResult = accountsRepo.save(a)

    /** Deletes a bank account; its entries move to Cash in Hand. The two default accounts can't be deleted. */
    fun deleteAccount(id: String): SaveResult = accountsRepo.delete(id)

    fun saveStaff(s: Staff): SaveResult = staffRepo.save(s)

    fun deleteStaff(id: String): SaveResult = staffRepo.delete(id)

    fun deleteCategory(id: String): SaveResult = itemsRepo.deleteCategory(id)

    fun saveItem(i: Item): SaveResult = itemsRepo.save(i)

    fun deleteItem(id: String): SaveResult = itemsRepo.delete(id)

    /** F8: what correcting an item's main unit would change ([ItemRepository.planUnitFix]). */
    fun planUnitFix(id: String, unit: String, factor: Double) = itemsRepo.planUnitFix(id, unit, factor)

    /** F8: corrects an item's main unit, its bills and recipes with it ([ItemRepository.fixUnits]). */
    fun fixUnits(id: String, unit: String, factor: Double): SaveResult = itemsRepo.fixUnits(id, unit, factor)

    fun saveParty(p: Party): SaveResult = partiesRepo.save(p)

    fun deleteParty(id: String): SaveResult = partiesRepo.delete(id)

    fun nextNumber(type: EntryType): Int = entriesRepo.nextNumber(type)

    fun saveEntry(e: Entry): SaveResult = entriesRepo.save(e)

    /**
     * Moves stock from the entry's store to [Entry.otherStoreId]. Items are matched by
     * name in the destination store and created there if missing.
     */
    fun saveTransfer(out: Entry): SaveResult = entriesRepo.saveTransfer(out)

    // ---------- bank statement lines ----------

    fun bankLine(id: String?): BankLine? = bankLines.firstOrNull { it.id == id }

    /** Adds statement lines, skipping ones already imported. Returns how many were new. */
    fun addBankLines(lines: List<BankLine>): Int = bankRepo.add(lines)

    fun updateBankLine(l: BankLine): SaveResult = bankRepo.update(l)

    fun matchBankLine(lineId: String, entryId: String, auto: Boolean = false) = bankRepo.match(lineId, entryId, auto)

    fun clearBankLines(accountId: String): SaveResult = bankRepo.clear(accountId)

    /** Statement lines whose bill no longer exists go back to "to check" ([BankRepository.unlinkOrphans]). */
    private fun unlinkOrphanBankLines() = bankRepo.unlinkOrphans()

    /** Entry ids already reconciled with a statement line. */
    fun reconciledIds(): Set<String> = queries.reconciledIds()

    fun deleteEntry(id: String): SaveResult = entriesRepo.delete(id)

    /** Copies items (with 0 opening stock) from another store into the current one. */
    fun copyItems(ids: Collection<String>, toStore: String): Int = itemsRepo.copy(ids, toStore)

    // ---------- activity log & recycle bin ----------

    private fun logAudit(action: String, e: Entry, summary: String, before: Entry? = null) =
        auditRepo.log(action, e, summary, before)

    private fun changeSummary(a: Entry, b: Entry): String = buildList {
        if (a.billTotal != b.billTotal) add("total ${money(a.billTotal.rupees())} → ${money(b.billTotal.rupees())}")
        if (a.paid != b.paid) add("paid ${money(a.paid.rupees())} → ${money(b.paid.rupees())}")
        if (a.partyId != b.partyId) add("party ${party(a.partyId)?.name ?: "-"} → ${party(b.partyId)?.name ?: "-"}")
        if (a.date != b.date) add("date ${a.date.dateStr()} → ${b.date.dateStr()}")
        val qa = a.lines.associate { it.name to it.qty }
        val qb = b.lines.associate { it.name to it.qty }
        (qa.keys + qb.keys).filter {
            qa[it] != qb[it]
        }.take(4).forEach { add("$it ${(qa[it] ?: 0.0).q()} → ${(qb[it] ?: 0.0).q()}") }
        if (isEmpty()) add("details")
    }.joinToString(", ")

    /** Deleted bills that can still be restored (newest first). */
    fun recycleBin(): List<Audit> = auditRepo.recycleBin()

    /** Puts a deleted bill back; false if its items, party or store no longer exist ([AuditRepository.restoreDeleted]). */
    fun restoreDeleted(a: Audit): Boolean = auditRepo.restoreDeleted(a)

    // ---------- price lists ----------

    fun savePriceList(p: PriceList): SaveResult = partiesRepo.savePriceList(p)

    fun deletePriceList(id: String): SaveResult = partiesRepo.deletePriceList(id)

    // ---------- production (bill of materials) ----------

    /**
     * Makes [qty] units of [item] from its bill of materials: a Stock Out of the raw materials and a Stock In of the
     * finished item at the raw materials' average cost. Returns the Stock In entry.
     */
    fun produce(item: Item, qty: Double, date: Long = System.currentTimeMillis(), remark: String = ""): Entry? =
        entriesRepo.produce(item, qty, date, remark)

    /** Stock-taking ([EntryRepository.applyCount]): Stock In / Stock Out so the stock matches what was counted. */
    fun applyCount(counted: Map<String, Double>, note: String = ""): List<Entry>? =
        entriesRepo.applyCount(counted, queries.stockMap(), note = note)

    // ---------- lookups and cached totals ([ShopQueries]) ----------

    /** Lookups by id and totals cached per data revision. */
    val queries = ShopQueries(state, revision = { rev }, wallClock = { wallClock() })

    fun salePriceFor(item: Item, party: Party?): Double = queries.salePriceFor(item, party)

    fun overCreditLimit(p: Party?, extraDue: Double): Double = queries.overCreditLimit(p, extraDue)

    fun points(p: Party?, except: Entry? = null): Double = queries.points(p, except)

    fun serialsInStock(itemId: String): Set<String> = queries.serialsInStock(itemId)

    fun findSerial(q: String): List<Entry> = queries.findSerial(q)

    fun reorderList(days: Int = 30, cover: Int = 30): List<ShopQueries.Reorder> = queries.reorderList(days, cover)

    fun item(id: String?): Item? = queries.item(id)

    fun party(id: String?): Party? = queries.party(id)

    fun entry(id: String?): Entry? = queries.entry(id)

    fun store(id: String?): Store? = queries.store(id)

    fun category(id: String?): Category? = queries.category(id)

    fun stockMap(): Map<String, Double> = queries.stockMap()

    fun stockOf(itemId: String): Double = queries.stockOf(itemId)

    fun batches(item: Item): List<Batch> = queries.batches(item)

    fun expiringBatches(days: Int): List<Pair<Item, Batch>> = queries.expiringBatches(days)

    fun partyBalance(p: Party): Double = queries.partyBalance(p)

    fun partyBalances(): Map<String, Double> = queries.partyBalances()

    fun avgCostMap(): Map<String, Double> = queries.avgCostMap()

    fun profit(list: List<Entry>, avg: Map<String, Double> = avgCostMap()): Double = queries.profit(list, avg)

    fun netProfit(list: List<Entry>, avg: Map<String, Double> = avgCostMap()): Double = queries.netProfit(list, avg)

    fun account(id: String?): Account? = queries.account(id)

    fun accountDelta(e: Entry, accountId: String): Double = queries.accountDelta(e, accountId)

    fun accountBalance(a: Account): Double = queries.accountBalance(a)

    fun outstandingBills(p: Party): List<Pair<Entry, Double>> = queries.outstandingBills(p)

    fun isInterState(p: Party?): Boolean = queries.isInterState(p)
}
