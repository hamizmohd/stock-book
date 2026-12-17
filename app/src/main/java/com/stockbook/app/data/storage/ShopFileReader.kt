package com.stockbook.app.data.storage

import com.stockbook.app.data.Settings
import com.stockbook.app.data.sync.SyncTable
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Reads the shop from storage: the snapshot (version 1-2 single JSON, or version 3 one record per line), then
 * the journal on top. Call it on a background thread.
 *
 * A version-3 snapshot is read line by line and parsed in batches of [BATCH] lines on all CPU cores, so only one
 * batch of text is in memory at a time, never the whole file; repeated text in the records is shared ([SharedText]).
 * A big shop's file is tens of MB: read whole, the text, its lines and the parsed records together needed several
 * times the memory the records need.
 */
object ShopFileReader {
    /**
     * Everything read from disk, already turned into app records (done off the main thread). [skipped] damaged
     * records were left out (a copy is kept aside); [fromBackup] means the current snapshot was damaged and the
     * previous one was opened instead, so changes saved between the two may be missing.
     */
    class Loaded(
        val settings: Settings?,
        val tables: Map<String, Collection<Any>>,
        val stamps: Map<String, LongArray>,
        val tombs: Map<String, LongArray>,
        val skipped: Int = 0,
        val fromBackup: Boolean = false,
        /** Journal lines set aside because they belong to an older snapshot (a power cut, [JournalEpoch]). */
        val staleJournal: Int = 0,
    ) {
        /**
         * The journal on disk still names an older snapshot (even with no changes in it). New changes must not go
         * after that line, or the next start would set them aside too: the shop is written again in full at once.
         */
        var journalFromOlderSnapshot: Boolean = staleJournal > 0
            internal set

        /** Counted off the UI thread while loading, so opening a shop never rereads the journal on it. */
        var journalLines: Int = 0
            internal set
    }

    /** Record lines parsed together on all cores: enough to keep every core busy, small enough to stay a few MB. */
    private const val BATCH = 4_000

    /** One line of a version-3 snapshot. */
    private class SnapshotRecord(
        val table: String,
        val id: String,
        val record: Any,
        val editedAt: Long,
        val changedAt: Long,
    )

    /**
     * What reading builds up: the tables, the stamps and deletes, the settings and what was skipped. Reading a backup
     * ([keepStamps] false) leaves the stamps and deletes out: a restore never uses them (the phone's own are kept and
     * it pairs again), and for a four-year shop they are about 25 MB, held while the shop on the phone is still in
     * memory too (BigShopTest).
     */
    private class Result(tableDefs: List<SyncTable>, private val keepStamps: Boolean = true) {
        val tables = LinkedHashMap<String, LinkedHashMap<String, Any>>().apply {
            tableDefs.map { it.name }.forEach { put(it, LinkedHashMap()) }
        }
        private val stampMap = HashMap<String, LongArray>()
        private val tombMap = HashMap<String, LongArray>()
        val stamps: Map<String, LongArray> get() = stampMap
        val tombs: Map<String, LongArray> get() = tombMap

        /** The record [key] ("table/id") was last edited at [at] and changed on this phone at [changed]. */
        fun stamp(key: String, at: Long, changed: Long) {
            if (keepStamps) stampMap[key] = longArrayOf(at, changed)
        }

        /** The record [key] was deleted at [at] and that delete reached this phone at [changed]. */
        fun tomb(key: String, at: Long, changed: Long) {
            if (keepStamps) tombMap[key] = longArrayOf(at, changed)
        }

        /** A journal line put [key] back: it is no longer deleted. */
        fun put(key: String, at: Long, changed: Long) {
            stamp(key, at, changed)
            tombMap.remove(key)
        }

        /** A journal line deleted [key]. */
        fun delete(key: String, at: Long, changed: Long) {
            tomb(key, at, changed)
            stampMap.remove(key)
        }
        var settings: Settings? = null
        var skipped = 0

        /** The snapshot's epoch ([JournalEpoch]), or null for an older snapshot. */
        var epoch: String? = null
        var staleJournal = 0
        var journalFromOlderSnapshot = false

        fun clear() {
            tables.values.forEach { it.clear() }
            stampMap.clear()
            tombMap.clear()
            settings = null
            skipped = 0
            epoch = null
        }

        fun tombsFrom(j: JSONObject?) = j?.keys()?.forEach { k ->
            j.optJSONArray(k)?.let { a -> tomb(k, a.optLong(0), a.optLong(1)) }
        }
    }

    internal fun read(s: ShopStorage, tableDefs: List<SyncTable>): Loaded? {
        if (!s.hasData()) return null
        val byName = tableDefs.associateBy { it.name }
        val r = Result(tableDefs)
        var fromBackup = false
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val pool = if (cores > 1) Executors.newFixedThreadPool(cores) else null
        try {
            val failed = runCatching {
                readSnapshot(s, byName, r, pool) { line -> s.readSnapshot(line) }
            }.exceptionOrNull()
            // Out of memory (possibly wrapped by a parsing thread) is not damage: never open an older copy for it.
            // Nor is a fault of the phone's Java machine: only a read that went wrong is damage.
            if (failed != null && (failed !is Exception || outOfMemory(failed))) throw failed
            if (failed != null) {
                // The snapshot is damaged (or can't be decrypted): open the previous one with the journal, and tell
                // the owner. Without a previous snapshot the error goes up and the files are kept aside as before.
                r.clear()
                val found = runCatching { readSnapshot(s, byName, r, pool) { line -> s.readBackupSnapshot(line) } }
                if (found.getOrNull() != true) throw failed
                fromBackup = true
            }
        } finally {
            pool?.shutdown()
        }
        readJournal(s, byName, r, checkEpoch = !fromBackup)
        return Loaded(
            r.settings,
            r.tables.mapValues { it.value.values },
            r.stamps,
            r.tombs,
            r.skipped,
            fromBackup,
            r.staleJournal,
        ).also {
            it.journalLines = runCatching { s.journalLineCount() }.getOrDefault(0)
            it.journalFromOlderSnapshot = r.journalFromOlderSnapshot
        }
    }

    /**
     * Reads a backup that [source] passes line by line: version 3 (one record per line, as the data file) or an older
     * single-JSON backup. Unlike the data file, a backup with any damaged record is refused as a whole, so a restore
     * never brings back half a shop. Throws if it isn't a Stock Book backup.
     */
    internal fun readBackup(source: ((String) -> Unit) -> Boolean, tableDefs: List<SyncTable>): Loaded {
        val byName = tableDefs.associateBy { it.name }
        val r = Result(tableDefs, keepStamps = false)
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val pool = if (cores > 1) Executors.newFixedThreadPool(cores) else null
        try {
            val loader = SnapshotLoader(byName, r, pool, SharedText(), backup = true)
            require(source(loader::take) && loader.started) { NOT_A_BACKUP }
            runCatching { loader.finish() }.onFailure { throw IllegalArgumentException(NOT_A_BACKUP, it) }
            require(loader.bad.isEmpty()) { "This backup is damaged: ${loader.bad.size} records can't be read" }
        } finally {
            pool?.shutdown()
        }
        return Loaded(r.settings, r.tables.mapValues { it.value.values }, r.stamps, r.tombs)
    }

    const val NOT_A_BACKUP = "Not a Stock Book backup file"

    /** [e] (or what caused it, e.g. on a parsing thread) is the phone running out of memory, not damaged data. */
    fun outOfMemory(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(10).any { it is OutOfMemoryError }

    /** Reads one snapshot as [source] passes its lines. Returns whether there was one. */
    private fun readSnapshot(
        s: ShopStorage,
        byName: Map<String, SyncTable>,
        r: Result,
        pool: ExecutorService?,
        source: ((String) -> Unit) -> Boolean,
    ): Boolean {
        val loader = SnapshotLoader(byName, r, pool, SharedText())
        val found = source(loader::take)
        if (found) loader.finish()
        if (loader.bad.isNotEmpty()) {
            r.skipped += loader.bad.size
            s.keepSkipped(loader.bad)
        }
        return found
    }

    /** Takes a snapshot's lines one by one: the header, then records in batches parsed on all cores. */
    private class SnapshotLoader(
        private val byName: Map<String, SyncTable>,
        private val r: Result,
        private val pool: ExecutorService?,
        private val shared: SharedText,
        /** Reading a backup: an old single-JSON one must look like a shop (items and stores). */
        private val backup: Boolean = false,
    ) {
        private var first = true
        private var v3 = false

        /** At least one line came. */
        val started: Boolean get() = !first

        /** Versions 1-2: the whole file is one JSON object (normally one line). */
        private var legacy: StringBuilder? = null
        private val batch = ArrayList<String>(BATCH)

        /** Damaged record lines, kept aside. */
        val bad = ArrayList<String>()

        fun take(line: String) {
            when {
                first -> {
                    first = false
                    val head = runCatching { JSONObject(line) }.getOrNull()
                    v3 = head?.optInt("version") == 3
                    if (v3 && head != null) {
                        r.epoch = JournalEpoch.ofHeader(line)
                        r.settings = head.optJSONObject("settings")?.let { Settings.from(it) }
                        r.tombsFrom(head.optJSONObject("_tombs"))
                    } else {
                        legacy = StringBuilder(line)
                    }
                }

                legacy != null -> legacy?.append('\n')?.append(line)

                line.isEmpty() -> Unit

                else -> {
                    batch += line
                    if (batch.size >= BATCH) parseBatch()
                }
            }
        }

        fun finish() {
            legacy?.let { readLegacy(JSONObject(it.toString())) } ?: parseBatch()
        }

        /** Version 3: table <TAB> edited-at <TAB> changed-at <TAB> json, one record per line. */
        private fun parseBatch() {
            if (batch.isEmpty()) return
            val parsed = parallelMap(batch) { line ->
                runCatching {
                    val p = line.split('\t', limit = 4)
                    val def = byName.getValue(p[0])
                    val obj = def.from(JSONObject(p[3]))
                    SnapshotRecord(p[0], def.id(obj), obj, p[1].toLong(), p[2].toLong())
                }.getOrNull()
            }
            // A damaged record line is left out and kept aside; the rest of the shop still opens.
            parsed.forEachIndexed { i, rec ->
                if (rec == null) {
                    bad += batch[i]
                } else {
                    r.tables.getValue(rec.table)[rec.id] = shared.record(rec.record)
                    if (rec.editedAt > 0) r.stamp("${rec.table}/${rec.id}", rec.editedAt, rec.changedAt)
                }
            }
            batch.clear()
        }

        /** Versions 1-2: everything in one JSON object (older phones and backups, small enough to read whole). */
        private fun readLegacy(o: JSONObject) {
            if (backup) require(o.has("items") && o.has("stores")) { NOT_A_BACKUP }
            r.settings = o.optJSONObject("settings")?.let { Settings.from(it) }
            byName.values.forEach { def ->
                val a = o.optJSONArray(def.name) ?: return@forEach
                parallelMap((0 until a.length()).map { a.getJSONObject(it) }) { def.from(it) }.forEach {
                    r.tables.getValue(def.name)[def.id(it)] = shared.record(it)
                }
            }
            o.optJSONObject("_stamps")?.let { j ->
                j.keys().forEach { k ->
                    j.optJSONArray(k)?.let { a -> r.stamp(k, a.optLong(0), a.optLong(1)) }
                }
            }
            r.tombsFrom(o.optJSONObject("_tombs"))
        }

        /** Runs [f] over [list] on all cores, keeping order. */
        private fun <A, B> parallelMap(list: List<A>, f: (A) -> B): List<B> {
            val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
            if (pool == null || list.size < 2_000) return list.map(f)
            val chunk = (list.size + cores - 1) / cores
            return list.chunked(chunk).map { part -> pool.submit<List<B>> { part.map(f) } }.flatMap { it.get() }
        }
    }

    /**
     * The journal on top of the snapshot: what changed since it was written, one change per line. A journal whose
     * first line names another snapshot's epoch ([JournalEpoch]) is left from before the last snapshot (a power cut
     * between moving the new snapshot in and emptying the journal): it is set aside, not played over the newer data.
     * When the snapshot itself was damaged and the previous one opened ([checkEpoch] false), the journal is played as
     * before and the owner is told.
     */
    private fun readJournal(s: ShopStorage, byName: Map<String, SyncTable>, r: Result, checkEpoch: Boolean) {
        var first = true
        val stale = ArrayList<String>()
        var isStale = false
        s.readJournal { line ->
            if (isStale) {
                stale += line
                return@readJournal
            }
            val op = runCatching { JSONObject(line) }.getOrNull() ?: return@readJournal // torn last line
            if (first) {
                first = false
                if (op.optString("op") == "epoch") {
                    isStale = checkEpoch && r.epoch != null && op.optString("id") != r.epoch
                    return@readJournal
                }
            }
            applyJournalLine(op, byName, r)
        }
        r.journalFromOlderSnapshot = isStale
        if (stale.isNotEmpty()) {
            r.staleJournal = stale.size
            s.keepSkipped(stale)
        }
    }

    private fun applyJournalLine(op: JSONObject, byName: Map<String, SyncTable>, r: Result) {
        run {
            val t = op.optString("t")
            val at = op.optLong("at", 0)
            val seq = op.optLong("seq", at)
            when (op.optString("op")) {
                "put" -> {
                    val def = byName[t] ?: return
                    val obj = runCatching { def.from(op.getJSONObject("v")) }.getOrNull() ?: return
                    val id = def.id(obj)
                    r.tables.getValue(t)[id] = obj
                    if (at > 0) r.put("$t/$id", at, seq)
                }

                "del" -> {
                    val id = op.optString("id")
                    r.tables[t]?.remove(id)
                    if (at > 0) r.delete("$t/$id", at, seq)
                }

                "settings" -> op.optJSONObject("v")?.let { r.settings = Settings.from(it) }
            }
        }
    }
}
