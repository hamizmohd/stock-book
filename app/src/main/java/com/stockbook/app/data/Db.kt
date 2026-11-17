package com.stockbook.app.data

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.stockbook.app.util.Pins
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.money
import com.stockbook.app.util.q
import com.stockbook.app.util.t
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Offline data store. All data lives in Compose snapshot state (so screens update automatically).
 *
 * Storage is fast at any size: `stockbook.json` is a full snapshot and `stockbook.log` is a journal.
 * Each change appends only the records that changed (one line each) on a background thread, so saving
 * a bill costs the same with 100 or 100,000 bills. Every few thousand changes the snapshot is rewritten
 * in the background and the journal starts again. Loading reads the snapshot and replays the journal;
 * a half-written last line (power cut) is skipped.
 */
object Db {
    private var file: File? = null
    private var journal: File? = null
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "db-writer").apply { isDaemon = true } }

    /** Bumped on every change; cached totals (stock, balances…) are recomputed only when it moves. */
    private var rev by mutableIntStateOf(0)

    val stores = mutableStateListOf<Store>()
    val categories = mutableStateListOf<Category>()
    val items = mutableStateListOf<Item>()
    val parties = mutableStateListOf<Party>()
    val entries = mutableStateListOf<Entry>()
    val accounts = mutableStateListOf<Account>()
    val staff = mutableStateListOf<Staff>()
    val bankLines = mutableStateListOf<BankLine>()
    val priceLists = mutableStateListOf<PriceList>()
    val audits = mutableStateListOf<Audit>()
    var settings by mutableStateOf(Settings())

    /** True once data is in memory. The app shows a loading screen until then. */
    var ready by mutableStateOf(false)
        private set

    /** Loads synchronously (tests, small data). */
    fun init(dir: File) {
        if (file != null) return
        apply(dir, read(dir))
    }

    /** Everything read from disk, already turned into app records (done off the main thread). */
    class Loaded(
        val settings: Settings?,
        val tables: Map<String, Collection<Any>>,
        val stamps: Map<String, LongArray>,
        val tombs: Map<String, LongArray>,
    )

    /**
     * Reads and parses the data files on all CPU cores; call on a background thread.
     * If the files can't be read they are kept aside (never overwritten) and the app starts empty.
     */
    fun read(dir: File): Loaded? {
        val snap = File(dir, "stockbook.json")
        val log = File(dir, "stockbook.log")
        return try {
            load(snap, log)
        } catch (e: Throwable) {
            val tag = System.currentTimeMillis()
            runCatching { if (snap.exists()) snap.copyTo(File(dir, "stockbook.json.unreadable-$tag")) }
            runCatching { if (log.exists()) log.copyTo(File(dir, "stockbook.log.unreadable-$tag")) }
            null
        }
    }

    /** Puts data read by [read] into memory. Call on the main thread (only swaps lists, no parsing). */
    @Suppress("UNCHECKED_CAST")
    fun apply(dir: File, data: Loaded?, showNow: Boolean = true) {
        if (ready || file != null) return
        file = File(dir, "stockbook.json")
        journal = File(dir, "stockbook.log")
        stamps.clear()
        tombs.clear()
        if (data != null) {
            settings = data.settings ?: Settings()
            fun <T> l(name: String) = (data.tables[name] ?: emptyList()).toList() as List<T>
            stores.replace(l("stores"))
            categories.replace(l("categories"))
            items.replace(l("items"))
            parties.replace(l("parties"))
            entries.replace(l("entries"))
            accounts.replace(l("accounts"))
            staff.replace(l("staff"))
            bankLines.replace(l("bankLines"))
            priceLists.replace(l("priceLists"))
            audits.replace(l("audits"))
            stamps.putAll(data.stamps)
            tombs.putAll(data.tombs)
        }
        // The clock carries on from the newest stamp on disk (ours or one received from another phone), so a
        // restart can't make this phone stamp new edits earlier than records it already holds.
        lastClock = 0L
        // Stamps beyond the limit came from a phone whose clock was far ahead (older versions accepted them).
        // They are brought back to this phone's current time, so the clock isn't dragged forward and the records
        // can be edited again (here, or by a normal edit from another phone).
        val limit = stampLimit()
        val nowWall = wallClock()
        fun fix(v: LongArray) {
            if (v[0] > limit) v[0] = nowWall
            if (v[1] > limit) v[1] = nowWall
        }
        stamps.values.forEach(::fix)
        tombs.values.forEach(::fix)
        stamps.values.forEach { observe(maxOf(it[0], it[1])) }
        tombs.values.forEach { observe(maxOf(it[0], it[1])) }
        if (settings.lastSync <= limit) observe(settings.lastSync)
        markAllWritten()
        ensureStore()
        Pins.upgradeStored()
        if (showNow) ready = true
    }

    /**
     * Adds up stock, balances and the grouped bill lists once, before the first screen is drawn. With a year of
     * bills this takes a few seconds: the app start calls it on a background thread (after [apply] with
     * showNow = false, before [show]) so the loading spinner keeps turning instead of the screen freezing.
     */
    fun warmUp() {
        stockMap()
        avgCostMap()
        partyBalances()
        accountMemo.get(rev)
        pointsMemo.get(rev)
        byStoreMemo.get(rev)
        byPartyMemo.get(rev)
    }

    /** Lets the screens appear (after [apply] with showNow = false). */
    fun show() {
        if (file != null) ready = true
    }

    /** Runs [f] over [list] on all cores, keeping order. */
    private fun <A, B> parallelMap(list: List<A>, f: (A) -> B): List<B> {
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        if (list.size < 2_000 || cores == 1) return list.map(f)
        val pool = Executors.newFixedThreadPool(cores)
        try {
            val chunk = (list.size + cores - 1) / cores
            return list.chunked(chunk).map { part -> pool.submit<List<B>> { part.map(f) } }.flatMap { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    /** One line of a version-3 snapshot. */
    private class SnapshotRecord(
        val table: String,
        val id: String,
        val record: Any,
        val editedAt: Long,
        val changedAt: Long,
    )

    private fun load(snap: File, log: File): Loaded? {
        if (!snap.exists() && !log.exists()) return null
        val byName = tableDefs.associateBy { it.name }
        val tables = LinkedHashMap<String, LinkedHashMap<String, Any>>().apply {
            TABLES.forEach { put(it, LinkedHashMap()) }
        }
        val st = HashMap<String, LongArray>()
        val tb = HashMap<String, LongArray>()
        var settings: Settings? = null
        fun tombsFrom(j: JSONObject?) = j?.keys()?.forEach { k ->
            j.optJSONArray(k)?.let { a ->
                tb[k] =
                    longArrayOf(a.optLong(0), a.optLong(1))
            }
        }

        if (snap.exists() && snap.length() > 0) {
            val text = snap.readText()
            val firstLine = text.substringBefore('\n')
            val v3 = runCatching { JSONObject(firstLine).optInt("version") == 3 }.getOrDefault(false)
            if (!v3) {
                // Older single-JSON snapshot (versions 1–2).
                val o = JSONObject(text)
                settings = o.optJSONObject("settings")?.let { Settings.from(it) }
                TABLES.forEach { t ->
                    val a = o.optJSONArray(t) ?: return@forEach
                    val def = byName.getValue(t)
                    parallelMap((0 until a.length()).map { a.getJSONObject(it) }) { def.from(it) }.forEach {
                        tables.getValue(t)[def.id(it)] =
                            it
                    }
                }
                o.optJSONObject("_stamps")?.let { j ->
                    j.keys().forEach { k ->
                        j.optJSONArray(k)?.let { a ->
                            st[k] =
                                longArrayOf(a.optLong(0), a.optLong(1))
                        }
                    }
                }
                tombsFrom(o.optJSONObject("_tombs"))
            } else {
                // Version 3: a header line, then one record per line: table <TAB> edited-at <TAB> changed-at <TAB> json
                val lines = text.split('\n')
                val head = JSONObject(lines.first())
                settings = head.optJSONObject("settings")?.let { Settings.from(it) }
                tombsFrom(head.optJSONObject("_tombs"))
                val recs = parallelMap(lines.subList(1, lines.size).filter { it.isNotEmpty() }) { line ->
                    val p = line.split('\t', limit = 4)
                    val def = byName.getValue(p[0])
                    val obj = def.from(JSONObject(p[3]))
                    SnapshotRecord(p[0], def.id(obj), obj, p[1].toLong(), p[2].toLong())
                }
                recs.forEach { r ->
                    tables.getValue(r.table)[r.id] = r.record
                    if (r.editedAt > 0) st["${r.table}/${r.id}"] = longArrayOf(r.editedAt, r.changedAt)
                }
            }
        }
        if (log.exists() && log.length() > 0) {
            log.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val op = runCatching { JSONObject(line) }.getOrNull() ?: return@forEach // torn last line
                    val t = op.optString("t")
                    val at = op.optLong("at", 0)
                    val seq = op.optLong("seq", at)
                    when (op.optString("op")) {
                        "put" -> {
                            val def = byName[t] ?: return@forEach
                            val obj = runCatching { def.from(op.getJSONObject("v")) }.getOrNull() ?: return@forEach
                            val id = def.id(obj)
                            tables.getValue(t)[id] = obj
                            if (at > 0) {
                                st["$t/$id"] = longArrayOf(at, seq)
                                tb.remove("$t/$id")
                            }
                        }

                        "del" -> {
                            val id = op.optString("id")
                            tables[t]?.remove(id)
                            if (at > 0) {
                                tb["$t/$id"] = longArrayOf(at, seq)
                                st.remove("$t/$id")
                            }
                        }

                        "settings" -> op.optJSONObject("v")?.let { settings = Settings.from(it) }
                    }
                }
            }
        }
        return Loaded(settings, tables.mapValues { it.value.values }, st, tb)
    }

    private fun ensureStore() {
        if (stores.isEmpty()) stores.add(Store(name = "Main Store"))
        if (accounts.none {
                it.id == CASH_ACCOUNT
            }
        ) {
            accounts.add(0, Account(CASH_ACCOUNT, "Cash in Hand", AccountType.CASH))
        }
        if (accounts.none {
                it.id == BANK_ACCOUNT
            }
        ) {
            accounts.add(Account(BANK_ACCOUNT, "Bank Account", AccountType.BANK))
        }
        if (stores.none { it.id == settings.currentStoreId }) {
            settings = settings.copy(currentStoreId = stores.first().id)
        }
        save()
    }

    /** Folder for item photos, next to the data file. */
    val imagesDir: File get() = File(file?.parentFile ?: File("."), "images")

    val currentStore: Store get() = stores.firstOrNull { it.id == settings.currentStoreId } ?: stores.first()
    val storeId: String get() = currentStore.id

    fun storeItems(): List<Item> = items.filter { it.storeId == storeId }
    fun storeEntries(): List<Entry> = byStoreMemo.get(rev)[storeId] ?: emptyList()

    /**
     * Changes whenever any data changes. Screens redo their heavy sums only when this moves
     * (`remember(Db.revision, …)`), not on every redraw.
     */
    val revision: Int get() = rev

    /** All bills of a party, in the order they were added. */
    fun partyEntries(partyId: String): List<Entry> = byPartyMemo.get(rev)[partyId] ?: emptyList()

    /** All bills that have a line for this item. */
    fun itemEntries(itemId: String): List<Entry> = byItemMemo.get(rev)[itemId] ?: emptyList()

    // ---------- persistence ----------

    fun toJson(): JSONObject = JSONObject()
        .put("version", 1)
        .put("settings", settings.toJson())
        .put("stores", JSONArray().apply { stores.forEach { put(it.toJson()) } })
        .put("categories", JSONArray().apply { categories.forEach { put(it.toJson()) } })
        .put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
        .put("parties", JSONArray().apply { parties.forEach { put(it.toJson()) } })
        .put("entries", JSONArray().apply { entries.forEach { put(it.toJson()) } })
        .put("accounts", JSONArray().apply { accounts.forEach { put(it.toJson()) } })
        .put("staff", JSONArray().apply { staff.forEach { put(it.toJson()) } })
        .put("bankLines", JSONArray().apply { bankLines.forEach { put(it.toJson()) } })
        .put("priceLists", JSONArray().apply { priceLists.forEach { put(it.toJson()) } })
        .put("audits", JSONArray().apply { audits.forEach { put(it.toJson()) } })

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
        settings = s
        stores.replace(st)
        categories.replace(c)
        items.replace(i)
        parties.replace(p)
        entries.replace(e)
        accounts.replace(a)
        staff.replace(sf)
        bankLines.replace(bl)
        priceLists.replace(pl)
        audits.replace(au)
    }

    /** Replace everything with a backup. Throws if the JSON is not a valid backup. */
    fun restore(json: String) {
        val o = JSONObject(json)
        require(o.has("items") && o.has("stores")) { "Not a Stock Book backup file" }
        fromJson(o)
        compactNext = true
        ensureStore()
        Pins.upgradeStored()
        ready = true
    }

    /** Tests: forget what is in memory and load again from [dir], as after an app restart. */
    fun reopen(dir: File) {
        flush()
        file = null
        journal = null
        ready = false
        rewriteAll = false
        saveError = null
        fromJson(JSONObject())
        init(dir)
    }

    // ---------- journal ----------

    private val TABLES =
        listOf(
            "stores", "categories", "items", "parties", "entries", "accounts", "staff", "bankLines", "priceLists",
            "audits",
        )

    private class Table(
        val name: String,
        val list: () -> List<Any>,
        val id: (Any) -> String,
        val json: (Any) -> JSONObject,
        val from: (JSONObject) -> Any,
    )

    private val tableDefs by lazy {
        listOf(
            Table("stores", { stores }, { (it as Store).id }, { (it as Store).toJson() }, { Store.from(it) }),
            Table("categories", {
                categories
            }, { (it as Category).id }, { (it as Category).toJson() }, { Category.from(it) }),
            Table("items", { items }, { (it as Item).id }, { (it as Item).toJson() }, { Item.from(it) }),
            Table("parties", { parties }, { (it as Party).id }, { (it as Party).toJson() }, { Party.from(it) }),
            Table("entries", { entries }, { (it as Entry).id }, { (it as Entry).toJson() }, { Entry.from(it) }),
            Table("accounts", { accounts }, { (it as Account).id }, { (it as Account).toJson() }, { Account.from(it) }),
            Table("staff", { staff }, { (it as Staff).id }, { (it as Staff).toJson() }, { Staff.from(it) }),
            Table("bankLines", {
                bankLines
            }, { (it as BankLine).id }, { (it as BankLine).toJson() }, { BankLine.from(it) }),
            Table("priceLists", {
                priceLists
            }, { (it as PriceList).id }, { (it as PriceList).toJson() }, { PriceList.from(it) }),
            Table("audits", { audits }, { (it as Audit).id }, { (it as Audit).toJson() }, { Audit.from(it) }),
        )
    }

    /** What is already on disk: table -> id -> the exact object written (records are immutable, so a new object = a change). */
    private val written = HashMap<String, HashMap<String, Any>>()
    private var writtenSettings: Settings? = null
    private var journalLines = 0
    private var compactNext = false

    /**
     * Why the last write to the phone's storage failed (storage full, …), or null while saving works.
     * The app shows a warning while this is set: until a write succeeds, new bills exist only in memory.
     */
    var saveError by mutableStateOf<String?>(null)
        private set

    /** Counts failed writes, so the warning comes back if it was closed and saving fails again. */
    var saveFailures by mutableIntStateOf(0)
        private set

    /** A write failed: the files may miss changes, so the next save writes everything again instead of appending. */
    @Volatile private var rewriteAll = false

    private fun writeFailed(e: Throwable) {
        rewriteAll = true
        saveError = e.message ?: e.javaClass.simpleName
        saveFailures++
        runCatching { Log.w("StockBook", "Couldn't save to storage; will write everything again on the next save", e) }
    }

    /** Tries again to put everything on disk (the "Try again" button of the warning, and after freeing space). */
    fun retrySave() {
        rewriteAll = true
        save()
    }

    private fun appendJournal(j: File, text: String) {
        io.execute {
            try {
                j.appendText(text)
            } catch (e: Throwable) {
                writeFailed(e)
            }
        }
    }
    private const val COMPACT_AFTER = 4000

    private fun markAllWritten() {
        written.clear()
        tableDefs.forEach { t ->
            written[t.name] =
                HashMap<String, Any>().also { m -> t.list().forEach { m[t.id(it)] = it } }
        }
        writtenSettings = settings
        journalLines = journal?.takeIf { it.exists() }?.let { f -> f.bufferedReader().useLines { it.count() } } ?: 0
    }

    /** Records what changed since the last save and writes it in the background. */
    fun save() {
        rev++
        if (file == null) return
        val now = clock()
        val ops = ArrayList<String>()
        tableDefs.forEach { t ->
            val seen = written.getOrPut(t.name) { HashMap() }
            val ids = HashSet<String>()
            t.list().forEach { obj ->
                val id = t.id(obj)
                ids += id
                if (seen[id] !== obj) {
                    ops +=
                        JSONObject().put("op", "put").put("t", t.name).put("at", now).put("v", t.json(obj)).toString()
                    seen[id] =
                        obj
                    stamps["${t.name}/$id"] = longArrayOf(now, now)
                    tombs.remove("${t.name}/$id")
                }
            }
            if (seen.size != ids.size) {
                seen.keys.filter { it !in ids }.forEach { id ->
                    ops += JSONObject().put("op", "del").put("t", t.name).put("id", id).put("at", now).toString()
                    seen.remove(id)
                    tombs["${t.name}/$id"] = longArrayOf(now, now)
                    stamps.remove("${t.name}/$id")
                }
            }
        }
        if (writtenSettings !==
            settings
        ) {
            ops += JSONObject().put("op", "settings").put("v", settings.toJson()).toString()
            writtenSettings =
                settings
        }
        if (ops.isEmpty() && !compactNext && !rewriteAll) return
        journalLines += ops.size
        if (compactNext || rewriteAll || journalLines > COMPACT_AFTER) {
            compactNext = false
            rewriteAll = false
            journalLines = 0
            val snap = snapshotLists()
            io.execute { writeSnapshot(snap) }
        } else {
            val text = ops.joinToString("\n", postfix = "\n")
            val j = journal ?: return
            appendJournal(j, text)
        }
    }

    /** Same as toJson().toString(), but only copies lists now; call the result on a background thread. */
    fun snapshotMaker(): () -> String {
        // Backups stay in the single-JSON format that Restore (and older versions of the app) read.
        val s = settings
        val lists = tableDefs.map { it to it.list().toList() }
        return {
            JSONObject().put("version", 2).put("settings", s.toJson()).apply {
                lists.forEach { (t, l) -> put(t.name, JSONArray().apply { l.forEach { put(t.json(it)) } }) }
            }.toString()
        }
    }

    /** Copies of the current lists (cheap: the records themselves are immutable), serialized later off the main thread. */
    private fun snapshotLists(): () -> String {
        val s = settings
        val lists = tableDefs.map { it to it.list().toList() }
        val st = HashMap(stamps)
        val tb = tombs.mapValues { it.value.copyOf() }
        return {
            // Version 3: header line + one record per line, so loading can use every CPU core.
            val sb = StringBuilder(1 shl 20)
            sb.append(
                JSONObject().put("version", 3).put("settings", s.toJson())
                    .put(
                        "_tombs",
                        JSONObject().apply {
                            tb.forEach { (k, v) -> put(k, JSONArray().put(v[0]).put(v[1])) }
                        },
                    ).toString(),
            ).append('\n')
            lists.forEach { (t, l) ->
                l.forEach { obj ->
                    val id = t.id(obj)
                    val stp = st["${t.name}/$id"]
                    sb.append(
                        t.name,
                    ).append('\t').append(stp?.get(0) ?: 0L).append('\t').append(stp?.get(1) ?: 0L).append('\t')
                        .append(t.json(obj).toString()).append('\n')
                }
            }
            sb.toString()
        }
    }

    private fun writeSnapshot(make: () -> String) {
        val f = file ?: return
        try {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(make())
            if (!tmp.renameTo(f)) {
                f.delete()
                if (!tmp.renameTo(f)) error("could not replace the data file")
            }
            journal?.writeText("")
            // Everything is on disk again (unless another write failed while this one ran).
            if (!rewriteAll) saveError = null
        } catch (e: Throwable) {
            // The changes of this save were not appended to the journal either: write everything again next time.
            writeFailed(e)
        }
    }

    // ---------- sync between phones ----------

    /** Per record ("table/id"): [time of the edit on the phone that made it, time it last changed on this phone]. */
    private val stamps = HashMap<String, LongArray>()

    /** Deleted records, same layout, so a delete on one phone also deletes on the other. */
    private val tombs = HashMap<String, LongArray>()
    private var lastClock = 0L

    /** This phone's own clock. Tests replace it to act as a phone whose clock is wrong. */
    var wallClock: () -> Long = { System.currentTimeMillis() }

    /** Strictly increasing milliseconds, so two changes never share a stamp. */
    fun clock(): Long {
        val n = maxOf(
            wallClock(),
            if (lastClock ==
                Long.MAX_VALUE
            ) {
                lastClock
            } else {
                lastClock + 1
            },
        )
        lastClock = n
        return n
    }

    /**
     * The hybrid part of the clock: every stamp seen from another phone moves this phone's clock past it. An edit
     * made here after a sync is therefore always "newer" than everything received in that sync, whatever the two
     * phones' own clocks say. Without this, a phone whose clock ran an hour fast kept winning for an hour:
     * the other phone's later corrections were stamped earlier and were thrown away.
     * (Edits made on two phones between syncs still go by each phone's clock; see Sync.clockSkewMs.)
     */
    private fun observe(stamp: Long) {
        if (stamp > lastClock) lastClock = stamp
    }

    /**
     * Stamps more than this far ahead of this phone's own clock are not believed. Without a limit, one phone set
     * months ahead dragged every phone's clock forward for good, and a stamp near Long.MAX_VALUE made its record
     * impossible to overwrite (and overflowed [clock]). Two days, so a phone whose date is set a day wrong still
     * syncs (its partner's stamps then arrive just over a day ahead), while a phone months ahead is refused.
     */
    const val MAX_AHEAD_MS = 48 * 3_600_000L

    /** The latest stamp this phone accepts from another phone (or from its own files) right now. */
    private fun stampLimit(): Long {
        val w = wallClock()
        return if (w >
            Long.MAX_VALUE - MAX_AHEAD_MS
        ) {
            Long.MAX_VALUE
        } else {
            w + MAX_AHEAD_MS
        }
    }

    /** How many records the last merge ignored because their stamp was too far ahead. Shown on the sync screen. */
    var skippedFuture by mutableIntStateOf(0)
        private set

    /** Records changed on this phone (or received from others) after [since], for sending to another phone. */
    fun changesSince(since: Long): JSONObject {
        val puts = JSONArray()
        val dels = JSONArray()
        tableDefs.forEach { t ->
            t.list().forEach { obj ->
                val k = t.name + "/" + t.id(obj)
                val st = stamps[k] ?: longArrayOf(0, 0)
                if (st[1] > since ||
                    since == 0L
                ) {
                    puts.put(JSONObject().put("t", t.name).put("at", st[0]).put("v", t.json(obj)))
                }
            }
        }
        tombs.forEach { (k, v) ->
            if (v[1] >
                since
            ) {
                dels.put(JSONObject().put("t", k.substringBefore('/')).put("id", k.substringAfter('/')).put("at", v[0]))
            }
        }
        return JSONObject().put("now", clock()).put("puts", puts).put("dels", dels)
    }

    /**
     * Merges changes from another phone: for each record the newer edit wins. Returns how many records changed here.
     * Two edits with exactly the same stamp are settled the same way on every phone (a delete beats an edit;
     * between two edits the one whose text sorts higher wins), so phones can't end up disagreeing.
     */
    fun applyChanges(o: JSONObject, force: Boolean = false): Int {
        // Move our clock past everything the other phone has stamped before stamping anything ourselves.
        // Stamps more than two days ahead of our clock are not believed: those records are skipped and counted.
        val limit = stampLimit()
        var skipped = 0
        o.optJSONArray("puts")?.let { a ->
            for (i in 0 until a.length()) {
                a.optJSONObject(i)?.optLong("at")?.let {
                    if (it <=
                        limit
                    ) {
                        observe(it)
                    }
                }
            }
        }
        o.optJSONArray("dels")?.let { a ->
            for (i in 0 until a.length()) {
                a.optJSONObject(i)?.optLong("at")?.let {
                    if (it <=
                        limit
                    ) {
                        observe(it)
                    }
                }
            }
        }
        val now = clock()
        val ops = ArrayList<String>()
        var n = 0
        val byName = tableDefs.associateBy { it.name }
        fun localAt(k: String) = maxOf(stamps[k]?.get(0) ?: -1, tombs[k]?.get(0) ?: -1)
        // Changes are made to a plain copy of each table and written back to the screen's list once at the end.
        // Replacing records one by one in the observable list cost about 0.16 ms each (4.9 s for 30,000), far more
        // than everything else in a merge; one write-back per table is linear.
        val work = HashMap<String, ArrayList<Any>>()
        fun workOf(t: Table) = work.getOrPut(t.name) { ArrayList(t.list()) }
        // Where each record sits in its table, worked out once per table, so no record is found by walking the list.
        val positions = HashMap<String, HashMap<String, Int>>()
        fun positionsOf(t: Table) = positions.getOrPut(t.name) {
            HashMap<String, Int>().also { m -> workOf(t).forEachIndexed { i, o -> m.putIfAbsent(t.id(o), i) } }
        }
        // Records to delete are taken out in one pass at the end, so positions stay valid meanwhile.
        val gone = HashMap<String, HashSet<String>>()
        val changed = HashSet<String>()
        o.optJSONArray("puts")?.let { a ->
            for (i in 0 until a.length()) {
                val c = a.getJSONObject(i)
                val t = byName[c.optString("t")] ?: continue
                val v =
                    c.optJSONObject("v") ?: continue
                val id = v.optString("id")
                val k = "${t.name}/$id"
                val at = c.optLong("at")
                if (at > limit) {
                    skipped++
                    continue
                }
                val pos = positionsOf(t)[id]
                val mine = pos?.let { workOf(t)[it] }
                val exists = mine != null
                if (!force && exists && at < localAt(k)) continue
                if (!force && !exists && tombs[k]?.let { it[0] >= at } == true) continue
                val obj = runCatching { t.from(v) }.getOrNull() ?: continue
                // Same stamp on both phones: keep the copy whose text sorts higher (identical copies change nothing).
                if (!force && mine != null && at == localAt(k) &&
                    t.json(obj).toString() <= t.json(mine).toString()
                ) {
                    continue
                }
                val list = workOf(t)
                if (pos != null) {
                    list[pos] = obj
                } else {
                    list.add(obj)
                    positionsOf(t)[id] = list.size - 1
                }
                changed += t.name
                written.getOrPut(t.name) { HashMap() }[id] = obj
                stamps[k] = longArrayOf(at, now)
                tombs.remove(k)
                ops +=
                    JSONObject().put("op", "put").put("t", t.name).put("at", at).put("seq", now).put("v", v).toString()
                n++
            }
        }
        o.optJSONArray("dels")?.let { a ->
            for (i in 0 until a.length()) {
                val c = a.getJSONObject(i)
                val t = byName[c.optString("t")] ?: continue
                val id = c.optString("id")
                val k = "${t.name}/$id"
                val at = c.optLong("at")
                if (at > limit) {
                    skipped++
                    continue
                }
                // on an exact tie the delete wins, on every phone
                if (!force && at < (stamps[k]?.get(0) ?: -1)) continue
                if (positionsOf(t).remove(id) !=
                    null
                ) {
                    gone.getOrPut(t.name) { HashSet() } += id
                    changed += t.name
                    n++
                }
                written[t.name]?.remove(id)
                tombs[k] = longArrayOf(at, now)
                stamps.remove(k)
                ops +=
                    JSONObject().put(
                        "op",
                        "del",
                    ).put("t", t.name).put("id", id).put("at", at).put("seq", now).toString()
            }
        }
        changed.forEach { name ->
            val t = byName.getValue(name)
            val list = workOf(t)
            gone[name]?.let { ids -> list.removeAll { t.id(it) in ids } }
            @Suppress("UNCHECKED_CAST")
            (t.list() as SnapshotStateList<Any>).replace(list)
        }
        val j = journal
        if (ops.isNotEmpty() && j != null) {
            journalLines += ops.size
            appendJournal(j, ops.joinToString("\n", postfix = "\n"))
        }
        renumberDuplicates()
        unlinkOrphanBankLines()
        ensureStore()
        skippedFuture = skipped
        return n
    }

    /**
     * Two phones that both made a bill before syncing both used the next free number (two "S-5").
     * After a merge the bill made first keeps the number and the later one takes the next free number.
     * The choice depends only on the bills themselves, so every phone picks the same one, and the renumbered
     * bill travels to the other phones as a normal edit. Returns how many bills were renumbered.
     */
    private fun renumberDuplicates(): Int {
        val seen = HashSet<Pair<String, Int>>()
        var clash = false
        for (e in entries) {
            if (e.number > 0 && !seen.add(e.type.prefix to e.number)) {
                clash = true
                break
            }
        }
        if (!clash) return 0
        val firstMade = compareBy<Entry>({ it.createdAt }, { it.id })
        val later = entries.filter { it.number > 0 }.groupBy { it.type.prefix to it.number }.values
            .flatMap { it.sortedWith(firstMade).drop(1) }.sortedWith(firstMade)
        val next = HashMap<String, Int>()
        later.forEach { e ->
            val n = next[e.type.prefix] ?: nextNumber(e.type)
            next[e.type.prefix] = n + 1
            val idx = entries.indexOfFirst { it.id == e.id }
            if (idx < 0) return@forEach
            val renumbered = e.copy(number = n)
            entries[idx] = renumbered
            logAudit(
                "edit",
                renumbered,
                "${e.numberStr} is now ${renumbered.numberStr}: another phone used the same number",
                e,
            )
        }
        return later.size
    }

    /** A new phone with nothing entered yet: on its first sync it takes the main phone's data as it is. */
    fun isEmptyShop(): Boolean = items.isEmpty() && entries.isEmpty() && parties.isEmpty()

    fun noChanges(): JSONObject = JSONObject().put("now", clock()).put("puts", JSONArray()).put("dels", JSONArray())

    /** After joining: drop this phone's own blank default store(s) now that the main phone's stores are here. */
    fun dropEmptyLocalStores() {
        // Only this phone's own blank store goes, and only when the main phone's stores are here to replace it.
        // (Removing every unused store emptied the list, and crashed, when the main phone had no items or bills yet.)
        val used = (items.map { it.storeId } + entries.map { it.storeId }).toHashSet()
        val own = settings.currentStoreId
        if (stores.size > 1 && own !in used) stores.removeAll { it.id == own }
        if (stores.none { it.id == settings.currentStoreId }) {
            settings =
                settings.copy(currentStoreId = stores.first().id)
        }
        save()
    }

    /** Waits until everything is on disk (before a backup copy or in tests). */
    fun flush() {
        if (file == null) return
        io.submit { }.get()
    }

    // ---------- cached totals ----------

    /** A value computed once per data revision. */
    private class Memo<T>(val f: () -> T) {
        private var at = -1
        private var value: Any? = null

        @Suppress("UNCHECKED_CAST")
        fun get(rev: Int): T {
            if (at != rev) {
                value = f()
                at = rev
            }
            return value as T
        }
    }

    // Bills grouped by store, party and item. Walking every bill for each party or item made screens freeze
    // with a year of data (300 parties × 36,000 bills on the home screen alone); one walk per change is enough.
    private val byStoreMemo = Memo { entries.groupBy { it.storeId } }
    private val byPartyMemo = Memo {
        val m = HashMap<String, ArrayList<Entry>>()
        entries.forEach { e -> e.partyId?.let { m.getOrPut(it) { ArrayList() }.add(e) } }
        m as Map<String, List<Entry>>
    }
    private val byItemMemo = Memo {
        val m = HashMap<String, ArrayList<Entry>>()
        entries.forEach { e ->
            var last: String? = null
            e.lines.forEach { l ->
                if (l.itemId !=
                    last
                ) {
                    val list = m.getOrPut(l.itemId) { ArrayList() }
                    if (list.lastOrNull() !==
                        e
                    ) {
                        list.add(e)
                    }
                    last = l.itemId
                }
            }
        }
        m as Map<String, List<Entry>>
    }

    private fun <T> SnapshotStateList<T>.replace(v: List<T>) {
        clear()
        addAll(v)
    }

    private fun <T> SnapshotStateList<T>.mapInPlace(f: (T) -> T) {
        for (i in indices) {
            val n = f(this[i])
            if (n !== this[i]) this[i] = n
        }
    }

    private fun <T> SnapshotStateList<T>.upsert(v: T, id: (T) -> String) {
        val idx = indexOfFirst { id(it) == id(v) }
        if (idx >= 0) this[idx] = v else add(v)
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
        runCatching { Log.w("StockBook", "Refused for role ${Session.role}: $action") }
        return denied(t("Your role ({0}) is not allowed to do this. Ask the owner.", Session.role.label))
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

    fun updateSettings(f: (Settings) -> Settings) {
        settings = f(settings)
        save()
    }

    fun selectStore(id: String) = updateSettings { it.copy(currentStoreId = id) }

    fun saveStore(s: Store): SaveResult {
        refuse(Session.canDelete, "save store")?.let { return it }
        stores.upsert(s) { it.id }
        save()
        return SaveResult.Ok
    }

    fun deleteStore(id: String): SaveResult {
        refuse(Session.canDelete, "delete store")?.let { return it }
        if (stores.size <= 1) return denied(t("The last store can't be deleted"))
        val itemIds = items.filter { it.storeId == id }.map { it.id }.toSet()
        items.removeAll { it.id in itemIds }
        entries.removeAll { it.storeId == id }
        stores.removeAll { it.id == id }
        unlinkOrphanBankLines()
        ensureStore()
        return SaveResult.Ok
    }

    fun saveCategory(c: Category): SaveResult {
        refuse(Session.canManageItems, "save category")?.let { return it }
        categories.upsert(c) { it.id }
        save()
        return SaveResult.Ok
    }

    fun saveAccount(a: Account): SaveResult {
        refuse(Session.canSeeMoney, "save account")?.let { return it }
        accounts.upsert(a) { it.id }
        save()
        return SaveResult.Ok
    }

    /** Deletes a bank account; its entries move to Cash in Hand. The two default accounts can't be deleted. */
    fun deleteAccount(id: String): SaveResult {
        refuse(Session.canSeeMoney, "delete account")?.let { return it }
        if (id == CASH_ACCOUNT ||
            id == BANK_ACCOUNT
        ) {
            return denied(t("The Cash and Bank accounts that come with the app can't be deleted"))
        }
        accounts.removeAll { it.id == id }
        bankLines.removeAll { it.accountId == id }
        entries.mapInPlace {
            when {
                it.accountId == id -> it.copy(accountId = CASH_ACCOUNT)
                it.toAccountId == id -> it.copy(toAccountId = CASH_ACCOUNT)
                else -> it
            }
        }
        save()
        return SaveResult.Ok
    }

    fun saveStaff(s: Staff): SaveResult {
        refuse(Session.isOwner, "save staff")?.let { return it }
        staff.upsert(s) { it.id }
        save()
        return SaveResult.Ok
    }
    fun deleteStaff(id: String): SaveResult {
        refuse(Session.isOwner, "delete staff")?.let { return it }
        staff.removeAll {
            it.id ==
                id
        }
        save()
        return SaveResult.Ok
    }

    fun deleteCategory(id: String): SaveResult {
        refuse(Session.canManageItems, "delete category")?.let { return it }
        categories.removeAll { it.id == id }
        items.mapInPlace { if (it.categoryId == id) it.copy(categoryId = null) else it }
        save()
        return SaveResult.Ok
    }

    fun saveItem(i: Item): SaveResult {
        refuse(Session.canManageItems, "save item")?.let { return it }
        items.upsert(i) { it.id }
        // keep line names in sync with renamed items
        val renamed = entries.any { e -> e.lines.any { it.itemId == i.id && it.name != i.name } }
        if (renamed) {
            entries.mapInPlace { e ->
                if (e.lines.none { it.itemId == i.id }) {
                    e
                } else {
                    e.copy(lines = e.lines.map { if (it.itemId == i.id) it.copy(name = i.name, unit = i.unit) else it })
                }
            }
        }
        save()
        return SaveResult.Ok
    }

    fun deleteItem(id: String): SaveResult {
        refuse(Session.canDelete, "delete item")?.let { return it }
        items.removeAll { it.id == id }
        File(imagesDir, "$id.jpg").delete()
        entries.mapInPlace { e ->
            if (e.lines.any { it.itemId == id }) e.copy(lines = e.lines.filter { it.itemId != id }) else e
        }
        entries.removeAll { !it.type.noItems && it.lines.isEmpty() }
        unlinkOrphanBankLines()
        save()
        return SaveResult.Ok
    }

    fun saveParty(p: Party): SaveResult {
        refuse(Session.canManageParties, "save party")?.let { return it }
        parties.upsert(p) { it.id }
        save()
        return SaveResult.Ok
    }

    fun deleteParty(id: String): SaveResult {
        refuse(Session.canDelete, "delete party")?.let { return it }
        val name = party(id)?.name ?: ""
        entries.filter {
            it.partyId == id
        }.forEach { logAudit("delete", it, "${it.numberStr} deleted with party $name", it) }
        parties.removeAll { it.id == id }
        entries.removeAll { it.partyId == id }
        unlinkOrphanBankLines()
        save()
        return SaveResult.Ok
    }

    fun nextNumber(type: EntryType): Int =
        (entries.filter { it.type.prefix == type.prefix }.maxOfOrNull { it.number } ?: 0) + 1

    fun saveEntry(e: Entry): SaveResult {
        val old = entries.firstOrNull { it.id == e.id }
        // A new bill needs the right to make that kind of bill; changing one needs the right to edit that bill.
        refuse(
            if (old ==
                null
            ) {
                Session.canCreate(e.type)
            } else {
                Session.canEdit(old)
            },
            "save ${e.type}",
        )?.let { return it }
        val isNew = old == null
        val toSave = if (e.number == 0) e.copy(number = nextNumber(e.type)) else e
        entries.upsert(toSave) { it.id }
        if (isNew) {
            logAudit("add", toSave, "${toSave.numberStr} added · ${money(toSave.amount)}")
        } else if (old !=
            toSave
        ) {
            logAudit("edit", toSave, "${toSave.numberStr} changed: ${changeSummary(old, toSave)}", old)
        }
        // A sale made from a delivery challan: the challan stops counting stock so it isn't deducted twice.
        if (isNew && e.type == EntryType.SALE) {
            val idx = entries.indexOfFirst { it.id == e.linkId && it.type == EntryType.DELIVERY_CHALLAN }
            if (idx >= 0) entries[idx] = entries[idx].copy(type = EntryType.CHALLAN_BILLED)
        }
        save()
        return SaveResult.Ok
    }

    /**
     * Moves stock from the entry's store to [Entry.otherStoreId]. Items are matched by
     * name in the destination store and created there if missing.
     */
    fun saveTransfer(out: Entry): SaveResult {
        refuse(Session.canCreate(EntryType.TRANSFER_OUT), "stock transfer")?.let { return it }
        val nothing = { denied(t("Nothing was transferred: the other store or the items no longer exist")) }
        val toStore = out.otherStoreId ?: return nothing()
        if (store(toStore) == null || toStore == out.storeId) return nothing()
        val inLines = out.lines.mapNotNull { line ->
            val src = items.firstOrNull { it.id == line.itemId } ?: return@mapNotNull null
            val dest = items.firstOrNull { it.storeId == toStore && it.name.equals(src.name, true) }
                ?: src.copy(id = newId(), storeId = toStore, openingStock = 0.0, createdAt = System.currentTimeMillis())
                    .also { items.add(it) }
            line.copy(itemId = dest.id)
        }
        if (inLines.isEmpty()) return nothing()
        // Only the lines that could be received leave the source store, so both halves always carry the same goods.
        val outE = out.copy(
            type = EntryType.TRANSFER_OUT,
            number = nextNumber(EntryType.TRANSFER_OUT),
            lines = out.lines.filter { l -> items.any { it.id == l.itemId } },
        )
        val inE = Entry(
            type = EntryType.TRANSFER_IN,
            number = nextNumber(EntryType.TRANSFER_IN),
            storeId = toStore,
            date = out.date,
            lines = inLines,
            remark = out.remark,
            linkId = outE.id,
            otherStoreId = out.storeId,
        )
        entries.add(outE.copy(linkId = inE.id))
        entries.add(inE)
        save()
        return SaveResult.Ok
    }

    // ---------- bank statement lines ----------

    fun bankLine(id: String?): BankLine? = bankLines.firstOrNull { it.id == id }

    /** Adds statement lines, skipping ones already imported. Returns how many were new. */
    fun addBankLines(lines: List<BankLine>): Int {
        if (refuse(Session.canSeeMoney, "import statement") != null) return 0
        val seen = bankLines.map { it.dupKey }.toHashSet()
        val fresh = lines.filter { seen.add(it.dupKey) }
        bankLines.addAll(fresh)
        save()
        return fresh.size
    }

    fun updateBankLine(l: BankLine): SaveResult {
        refuse(Session.canSeeMoney, "bank reconciliation")?.let { return it }
        bankLines.upsert(l) { it.id }
        save()
        return SaveResult.Ok
    }

    fun matchBankLine(lineId: String, entryId: String, auto: Boolean = false) {
        bankLine(lineId)?.let { updateBankLine(it.copy(entryId = entryId, ignored = false, auto = auto)) }
    }

    fun clearBankLines(accountId: String): SaveResult {
        refuse(Session.canSeeMoney, "remove statement")?.let { return it }
        bankLines.removeAll {
            it.accountId ==
                accountId
        }
        save()
        return SaveResult.Ok
    }

    /**
     * Statement lines whose book entry no longer exists (deleted with its party, item or store, or on another phone)
     * go back to "to check"; otherwise they would stay ticked off against a bill that is not in the books.
     */
    private fun unlinkOrphanBankLines() {
        if (bankLines.none { it.entryId != null }) return
        val ids = entries.mapTo(HashSet()) { it.id }
        bankLines.mapInPlace {
            if (it.entryId != null &&
                it.entryId !in ids
            ) {
                it.copy(entryId = null, auto = false)
            } else {
                it
            }
        }
    }

    /** Entry ids already reconciled with a statement line. */
    fun reconciledIds(): Set<String> = bankLines.mapNotNull { it.entryId }.toHashSet()

    fun deleteEntry(id: String): SaveResult {
        refuse(Session.canDelete, "delete entry")?.let { return it }
        bankLines.mapInPlace { if (it.entryId == id) it.copy(entryId = null, auto = false) else it }
        val e = entries.firstOrNull { it.id == id } ?: return denied(t("This entry no longer exists"))
        logAudit("delete", e, "${e.numberStr} deleted · ${money(e.amount)}", e)
        if (e.type.isTransfer) {
            entries.firstOrNull {
                it.id == e.linkId
            }?.let { logAudit("delete", it, "${it.numberStr} deleted (other half of transfer)", it) }
        }
        entries.removeAll { it.id == id || (e.type.isTransfer && it.id == e.linkId) }
        // Deleting the sale of a billed challan puts the challan back to unbilled.
        val idx = entries.indexOfFirst { it.id == e.linkId && it.type == EntryType.CHALLAN_BILLED }
        if (idx >= 0 && e.type == EntryType.SALE) entries[idx] = entries[idx].copy(type = EntryType.DELIVERY_CHALLAN)
        save()
        return SaveResult.Ok
    }

    /** Copies items (with 0 opening stock) from another store into the current one. */
    fun copyItems(ids: Collection<String>, toStore: String): Int {
        if (refuse(Session.canManageItems, "copy items") != null) return 0
        var n = 0
        items.filter { it.id in ids }.forEach { src ->
            if (items.none { it.storeId == toStore && it.name.equals(src.name, true) }) {
                items.add(
                    src.copy(
                        id = newId(),
                        storeId = toStore,
                        openingStock = 0.0,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                n++
            }
        }
        save()
        return n
    }

    // ---------- activity log & recycle bin ----------

    private fun logAudit(action: String, e: Entry, summary: String, before: Entry? = null) {
        audits.add(
            0,
            Audit(
                by = Session.user?.name ?: "Owner",
                action = action,
                entryId = e.id,
                summary = summary,
                before = before?.toJson()?.toString() ?: "",
            ),
        )
        if (audits.size > 5000) audits.removeRange(5000, audits.size)
    }

    private fun changeSummary(a: Entry, b: Entry): String = buildList {
        if (a.billTotal != b.billTotal) add("total ${money(a.billTotal)} → ${money(b.billTotal)}")
        if (a.paid != b.paid) add("paid ${money(a.paid)} → ${money(b.paid)}")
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
    fun recycleBin(): List<Audit> {
        val ids = entries.map { it.id }.toHashSet()
        return audits.filter { it.action == "delete" && !it.restored && it.before.isNotBlank() && it.entryId !in ids }
    }

    /** A deleted bill as it can come back today, or null if its party, store or items no longer exist. */
    private fun restorable(a: Audit, taken: Set<Pair<String, Int>> = emptySet()): Entry? {
        val e = runCatching { Entry.from(JSONObject(a.before)) }.getOrNull() ?: return null
        if (entries.any { it.id == e.id }) return null
        if (e.partyId != null && party(e.partyId) == null) return null
        if (store(e.storeId) == null) return null
        val lines = e.lines.filter { item(it.itemId) != null }
        if (!e.type.noItems && lines.isEmpty()) return null
        val key = e.type.prefix to e.number
        val clash = key in taken || entries.any { it.type.prefix == e.type.prefix && it.number == e.number }
        return e.copy(
            lines = lines,
            number = if (clash) nextNumber(e.type) else e.number,
            // A bank account deleted since then moved its entries to Cash in Hand; a restored bill follows them.
            accountId = if (account(e.accountId) == null) CASH_ACCOUNT else e.accountId,
            toAccountId = e.toAccountId?.let { if (account(it) == null) CASH_ACCOUNT else it },
        )
    }

    /**
     * Puts a deleted bill back. Returns false if its items, party or store no longer exist.
     * A stock transfer comes back as a pair (both stores), and a sale made from a delivery challan marks the
     * challan as billed again, so stock is never counted on one side only or deducted twice.
     */
    fun restoreDeleted(a: Audit): Boolean {
        if (refuse(Session.canDelete, "restore deleted bill") != null) return false
        val back = restorable(a) ?: return false
        val restored = mutableListOf(a to back)
        if (back.type.isTransfer && back.linkId != null && entry(back.linkId) == null) {
            val twinAudit =
                audits.firstOrNull {
                    it.action == "delete" && !it.restored && it.before.isNotBlank() &&
                        it.entryId == back.linkId
                }
                    ?: return false
            val twin = restorable(twinAudit, setOf(back.type.prefix to back.number)) ?: return false
            restored += twinAudit to twin
        }
        restored.forEach { (audit, e) ->
            val i = audits.indexOfFirst { it.id == audit.id }
            if (i >= 0) audits[i] = audits[i].copy(restored = true)
            entries.add(e)
        }
        if (back.type == EntryType.SALE) {
            val idx = entries.indexOfFirst { it.id == back.linkId && it.type == EntryType.DELIVERY_CHALLAN }
            if (idx >= 0) entries[idx] = entries[idx].copy(type = EntryType.CHALLAN_BILLED)
        }
        restored.forEach { (_, e) -> logAudit("restore", e, "${e.numberStr} restored from recycle bin") }
        save()
        return true
    }

    // ---------- price lists ----------

    fun savePriceList(p: PriceList): SaveResult {
        refuse(Session.canManageItems, "save price list")?.let { return it }
        priceLists.upsert(p) { it.id }
        save()
        return SaveResult.Ok
    }
    fun deletePriceList(id: String): SaveResult {
        refuse(Session.canManageItems, "delete price list")?.let { return it }
        priceLists.removeAll { it.id == id }
        parties.mapInPlace { if (it.priceListId == id) it.copy(priceListId = null) else it }
        save()
        return SaveResult.Ok
    }

    /** Price for [item] on a sale to [party]: party's price list, then wholesale price, then sale price. */
    fun salePriceFor(item: Item, party: Party?): Double {
        party?.priceListId?.let { pl ->
            priceLists.firstOrNull { it.id == pl }?.prices?.get(item.id)?.let {
                if (it >
                    0
                ) {
                    return it
                }
            }
        }
        return if (party?.wholesale == true && item.wholesalePrice > 0) item.wholesalePrice else item.salePrice
    }

    // ---------- credit limit & loyalty ----------

    /** How far a new due amount would take the party over its credit limit (0 = within limit or no limit). */
    fun overCreditLimit(p: Party?, extraDue: Double): Double {
        if (p == null || p.creditLimit <= 0) return 0.0
        return (partyBalance(p) + extraDue - p.creditLimit).coerceAtLeast(0.0)
    }

    private val pointsMemo = Memo {
        val m = HashMap<String, Double>()
        val s = settings
        entries.forEach { e ->
            val pid = e.partyId ?: return@forEach
            val earned =
                when (e.type) {
                    EntryType.SALE -> e.billTotal
                    EntryType.SALES_RETURN -> -e.billTotal
                    else -> 0.0
                } *
                    s.pointsPer100 /
                    100.0
            m[pid] = (m[pid] ?: 0.0) + earned - e.pointsUsed
        }
        m as Map<String, Double>
    }

    /** Loyalty points a customer has (whole points). [except] leaves out one bill (when editing it). */
    fun points(p: Party?, except: Entry? = null): Double {
        if (p == null || !settings.loyalty) return 0.0
        var v = pointsMemo.get(rev)[p.id] ?: 0.0
        if (except != null && except.partyId == p.id) {
            v -=
                when (except.type) {
                    EntryType.SALE -> except.billTotal
                    EntryType.SALES_RETURN -> -except.billTotal
                    else -> 0.0
                } *
                settings.pointsPer100 /
                100.0
            v += except.pointsUsed
        }
        return kotlin.math.floor(v + 1e-9).coerceAtLeast(0.0)
    }

    // ---------- serial numbers ----------

    private val serialMemo = Memo {
        val m = HashMap<String, LinkedHashSet<String>>()
        entries.sortedBy { it.date }.forEach { e ->
            val s = e.type.stockSign
            if (s != 0) {
                e.lines.forEach { l ->
                    if (l.serials.isNotBlank()) {
                        val set = m.getOrPut(l.itemId) { LinkedHashSet() }
                        l.serialList.forEach { if (s > 0) set.add(it) else set.remove(it) }
                    }
                }
            }
        }
        m as Map<String, Set<String>>
    }

    /** Serial numbers / IMEIs of an item that are in stock. */
    fun serialsInStock(itemId: String): Set<String> = serialMemo.get(rev)[itemId] ?: emptySet()

    /** Bills that mention a serial number / IMEI (warranty lookups). */
    fun findSerial(q: String): List<Entry> {
        val k = q.trim()
        if (k.length < 3) return emptyList()
        return entries.filter { e ->
            e.lines.any { l -> l.serialList.any { it.contains(k, true) } }
        }.sortedByDescending { it.date }
    }

    // ---------- production (bill of materials) ----------

    /**
     * Makes [qty] units of [item] from its bill of materials: a Stock Out of the raw materials and a Stock In of the
     * finished item at the raw materials' average cost. Returns the Stock In entry.
     */
    fun produce(item: Item, qty: Double, date: Long = System.currentTimeMillis(), remark: String = ""): Entry? {
        if (item.bom.isEmpty() || qty <= 0) return null
        if (refuse(Session.canCreate(EntryType.STOCK_IN), "production") != null) return null
        val avg = avgCostMap()
        val raw = item.bom.mapNotNull { b ->
            item(b.itemId)?.let { r ->
                EntryLine(
                    r.id,
                    r.name,
                    b.qty * qty,
                    avg[r.id] ?: r.purchasePrice,
                    0.0,
                    r.unit,
                )
            }
        }
        val cost = raw.sumOf { it.amount } / qty
        val note = if (remark.isNotBlank()) " · $remark" else ""
        val outE =
            Entry(
                type = EntryType.STOCK_OUT,
                number = nextNumber(EntryType.STOCK_OUT),
                storeId = item.storeId,
                date = date,
                lines = raw,
                remark = "Used to make ${qty.q()} ${item.unit} ${item.name}$note",
            )
        val inE =
            Entry(
                type = EntryType.STOCK_IN,
                number = nextNumber(EntryType.STOCK_IN),
                storeId = item.storeId,
                date = date,
                lines = listOf(EntryLine(item.id, item.name, qty, cost, 0.0, item.unit)),
                remark = "Production$note",
                linkId = outE.id,
            )
        entries.add(outE.copy(linkId = inE.id))
        entries.add(inE)
        logAudit("add", inE, "Production: ${qty.q()} ${item.unit} ${item.name}")
        save()
        return inE
    }

    // ---------- reorder ----------

    data class Reorder(
        val item: Item,
        val stock: Double,
        val soldPerDay: Double,
        val daysLeft: Double,
        val suggest: Double,
    )

    /** Items that will run out soon, from the last [days] days of sales; suggests enough for [cover] days. */
    fun reorderList(days: Int = 30, cover: Int = 30): List<Reorder> {
        val since = System.currentTimeMillis() - days * 86_400_000L
        val sold = HashMap<String, Double>()
        entries.filter { it.date >= since && it.storeId == storeId }.forEach { e ->
            val sg = when (e.type) {
                EntryType.SALE, EntryType.STOCK_OUT, EntryType.DELIVERY_CHALLAN -> 1.0
                EntryType.SALES_RETURN -> -1.0
                else -> 0.0
            }
            if (sg != 0.0) e.lines.forEach { sold[it.itemId] = (sold[it.itemId] ?: 0.0) + sg * it.qty }
        }
        val st = stockMap()
        return storeItems().mapNotNull { i ->
            val perDay = ((sold[i.id] ?: 0.0) / days).coerceAtLeast(0.0)
            val stock = st[i.id] ?: 0.0
            val need = maxOf(perDay * cover, i.lowStock * 2) - stock
            val daysLeft = if (perDay > 0) stock / perDay else Double.MAX_VALUE
            if (need > 0.0001 &&
                (daysLeft < 14 || stock <= i.lowStock)
            ) {
                Reorder(i, stock, perDay, daysLeft, kotlin.math.ceil(need))
            } else {
                null
            }
        }.sortedBy { it.daysLeft }
    }

    // ---------- queries ----------

    /**
     * Finds a record by id without walking the whole list. Lists and reports ask for the item or party of every row,
     * so with thousands of bills a walk per row made screens slow. The positions are rebuilt when the data changes;
     * every hit is checked against the list itself and a miss falls back to a walk, so an answer is never stale.
     */
    private class Index<T>(private val list: SnapshotStateList<T>, private val idOf: (T) -> String) {
        private var at = -1
        private var size = -1
        private var pos = HashMap<String, Int>()

        @Synchronized fun get(id: String?, rev: Int): T? {
            if (id.isNullOrEmpty()) return null
            if (at != rev || size != list.size) {
                val m = HashMap<String, Int>(list.size * 2)
                list.forEachIndexed { i, v -> m.putIfAbsent(idOf(v), i) }
                pos = m
                at = rev
                size = list.size
            }
            pos[id]?.let { i -> list.getOrNull(i)?.takeIf { idOf(it) == id }?.let { return it } }
            return list.firstOrNull { idOf(it) == id }
        }
    }

    private val itemIndex = Index(items) { it.id }
    private val partyIndex = Index(parties) { it.id }
    private val entryIndex = Index(entries) { it.id }
    private val categoryIndex = Index(categories) { it.id }

    fun item(id: String?): Item? = itemIndex.get(id, rev)
    fun party(id: String?): Party? = partyIndex.get(id, rev)
    fun entry(id: String?): Entry? = entryIndex.get(id, rev)
    fun store(id: String?): Store? = stores.firstOrNull { it.id == id }
    fun category(id: String?): Category? = categoryIndex.get(id, rev)

    private val stockMemo = Memo {
        val m = HashMap<String, Double>(items.size * 2)
        items.forEach { m[it.id] = it.openingStock }
        entries.forEach { e ->
            if (e.type.stockSign != 0) {
                e.lines.forEach { l ->
                    m[l.itemId]?.let { m[l.itemId] = it + e.type.stockSign * l.qty }
                }
            }
        }
        m as Map<String, Double>
    }

    /** Current stock for every item (primary units). Cached until the next change. */
    fun stockMap(): Map<String, Double> = stockMemo.get(rev)

    fun stockOf(itemId: String): Double = stockMap()[itemId] ?: 0.0

    data class Batch(val name: String, val expiry: Long, val qty: Double)

    private val batchMemo = Memo {
        val qty = HashMap<String, LinkedHashMap<String, Double>>()
        val exp = HashMap<String, HashMap<String, Long>>()
        val tracked = items.filter { it.trackBatch || it.openingBatch.isNotBlank() }.associateBy { it.id }
        items.forEach { item ->
            if (item.openingStock != 0.0 || item.openingBatch.isNotBlank()) {
                qty.getOrPut(item.id) { LinkedHashMap() }[item.openingBatch] = item.openingStock
                exp.getOrPut(item.id) { HashMap() }[item.openingBatch] = item.openingExpiry
            }
        }
        entries.forEach { e ->
            val s = e.type.stockSign
            if (s != 0) {
                e.lines.forEach { l ->
                    if (l.batch.isNotBlank() || tracked.containsKey(l.itemId)) {
                        val q = qty.getOrPut(l.itemId) { LinkedHashMap() }
                        val x = exp.getOrPut(l.itemId) { HashMap() }
                        q[l.batch] = (q[l.batch] ?: 0.0) + s * l.qty
                        if (l.expiry > 0 && (s > 0 || (x[l.batch] ?: 0L) == 0L)) x[l.batch] = l.expiry
                    } else {
                        val q = qty.getOrPut(l.itemId) { LinkedHashMap() }
                        q[""] = (q[""] ?: 0.0) + s * l.qty
                    }
                }
            }
        }
        qty.mapValues { (id, q) ->
            q.map { Batch(it.key, exp[id]?.get(it.key) ?: 0L, it.value) }
                .sortedWith(compareBy<Batch>({ if (it.expiry == 0L) Long.MAX_VALUE else it.expiry }, { it.name }))
        }
    }

    /** Batch-wise stock of an item, earliest expiry first (FEFO). Batches without expiry come last. */
    fun batches(item: Item): List<Batch> = batchMemo.get(rev)[item.id] ?: emptyList()

    /** Batches in stock in the current store that expire before now + [days] (expired ones included). */
    fun expiringBatches(days: Int): List<Pair<Item, Batch>> {
        val limit = System.currentTimeMillis() + days * 86_400_000L
        return storeItems().filter { it.trackBatch }.flatMap { i ->
            batches(i).filter { it.qty > 0.0001 && it.expiry in 1..limit }.map { i to it }
        }.sortedBy { it.second.expiry }
    }

    fun partyBalance(p: Party): Double = partyBalances()[p.id] ?: p.openingBalance

    // Balances are added up in whole paise (Long), not in Double: summing thousands of amounts like 0.10 as
    // floating point drifts (10,000 x 0.10 came to 1000.0000000001588). Every amount is first rounded to paise
    // with the same rule the bills use.
    private val partyMemo = Memo {
        val m = HashMap<String, Long>()
        parties.forEach { m[it.id] = toPaise(it.openingBalance) }
        entries.forEach { e -> e.partyId?.let { pid -> m[pid]?.let { m[pid] = it + toPaise(e.partyDelta) } } }
        m.mapValues { it.value / 100.0 }
    }

    fun partyBalances(): Map<String, Double> = partyMemo.get(rev)

    private val avgMemo = Memo { computeAvgCost() }

    /** Weighted average purchase cost per primary unit (opening stock valued at purchase price). */
    fun avgCostMap(): Map<String, Double> = avgMemo.get(rev)

    private fun computeAvgCost(): Map<String, Double> {
        val qty = HashMap<String, Double>()
        val value = HashMap<String, Double>()
        items.forEach {
            qty[it.id] = it.openingStock
            value[it.id] = it.openingStock * it.purchasePrice
        }
        entries.forEach { e ->
            if (e.type == EntryType.PURCHASE) {
                e.lines.forEach { l ->
                    qty[l.itemId] = (qty[l.itemId] ?: 0.0) + l.qty
                    value[l.itemId] = (value[l.itemId] ?: 0.0) + l.amount
                }
            }
        }
        return items.associate { i ->
            val q = qty[i.id] ?: 0.0
            i.id to if (q > 0) (value[i.id] ?: 0.0) / q else i.purchasePrice
        }
    }

    /** Gross profit on sales (minus sales returns) using average purchase cost. */
    fun profit(list: List<Entry>, avg: Map<String, Double> = avgCostMap()): Double = list.sumOf { e ->
        val sign = when (e.type) {
            EntryType.SALE -> 1.0
            EntryType.SALES_RETURN -> -1.0
            else -> 0.0
        }
        if (sign == 0.0) 0.0 else sign * (e.lines.sumOf { l -> l.amount - (avg[l.itemId] ?: 0.0) * l.qty } - e.discount)
    }

    /** Net profit = gross profit + other income - expenses. */
    fun netProfit(list: List<Entry>, avg: Map<String, Double> = avgCostMap()): Double =
        profit(list, avg) + list.filter { it.type == EntryType.INCOME }.sumOf { it.paid } -
            list.filter { it.type == EntryType.EXPENSE }.sumOf { it.paid }

    fun account(id: String?): Account? = accounts.firstOrNull { it.id == id }

    /** Movement of one entry for one account (+ in, - out). */
    fun accountDelta(e: Entry, accountId: String): Double = when {
        e.type == EntryType.CONTRA && e.accountId == accountId -> -e.paid
        e.type == EntryType.CONTRA && e.toAccountId == accountId -> e.paid
        e.type != EntryType.CONTRA && e.accountId == accountId -> e.cashDelta
        else -> 0.0
    }

    private val accountMemo = Memo {
        val m = HashMap<String, Long>()
        accounts.forEach { m[it.id] = toPaise(it.openingBalance) }
        entries.forEach { e ->
            if (e.type == EntryType.CONTRA) {
                val moved = toPaise(e.paid)
                m[e.accountId]?.let { m[e.accountId] = it - moved }
                e.toAccountId?.let { to -> m[to]?.let { m[to] = it + moved } }
            } else {
                m[e.accountId]?.let { m[e.accountId] = it + toPaise(e.cashDelta) }
            }
        }
        m.mapValues { it.value / 100.0 }
    }

    fun accountBalance(a: Account): Double = accountMemo.get(rev)[a.id] ?: a.openingBalance

    /**
     * Bills of a party that are still unpaid, newest payments settling the oldest bills first.
     * Returns pairs of (bill, amount still outstanding).
     */
    fun outstandingBills(p: Party): List<Pair<Entry, Double>> {
        var remaining = partyBalance(p)
        if (remaining <= 0.004) return emptyList()
        val bills = partyEntries(p.id).filter {
            it.type == EntryType.SALE && it.due > 0.004
        }.sortedByDescending { it.date }
        val out = mutableListOf<Pair<Entry, Double>>()
        for (b in bills) {
            if (remaining <= 0.004) break
            val o = minOf(b.due, remaining)
            out += b to o
            remaining -= o
        }
        return out.reversed()
    }

    fun isInterState(p: Party?): Boolean =
        p != null && p.state.isNotBlank() && settings.state.isNotBlank() && !p.state.equals(settings.state, true)
}
