package com.stockbook.app.data.storage

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.stockbook.app.data.Entry
import com.stockbook.app.data.Settings
import com.stockbook.app.data.sync.SyncTable
import org.json.JSONArray
import org.json.JSONObject

/**
 * Saving the shop: each save appends only the records that changed (one journal line each) on a background
 * thread; every [COMPACT_AFTER] lines, after a restore, or after a failed write, the whole snapshot is written
 * instead and the journal starts again.
 *
 * It also keeps the per-record stamps ([stamps], [tombs]) that sync uses, and [written] (what is on disk), which
 * sync updates when it merges records.
 */
internal class ShopJournal(
    private val tables: () -> List<SyncTable>,
    private val settings: () -> Settings,
    private val storage: () -> ShopStorage?,
    private val clock: () -> Long,
) {
    /** Per record ("table/id"): [time of the edit on the phone that made it, time it last changed on this phone]. */
    val stamps = HashMap<String, LongArray>()

    /** Deleted records, same layout, so a delete on one phone also deletes on the other. */
    val tombs = HashMap<String, LongArray>()

    /** What is already on disk: table -> id -> the exact object written (records are immutable, so a new object = a change). */
    val written = HashMap<String, HashMap<String, Any>>()

    /** A state list's immutable backing value keeps its identity until that table changes. */
    private val writtenListTokens = HashMap<String, Any>()
    private var writtenSettings: Settings? = null
    private var journalLines = 0
    private var compactNext = false

    @Suppress("UNCHECKED_CAST")
    private fun tokenOf(list: List<Any>): List<Any>? = (list as? SnapshotStateList<Any>)?.toList()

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

    fun markAllWritten(journalLineCount: Int? = null) {
        written.clear()
        writtenListTokens.clear()
        tables().forEach { t ->
            val list = t.list()
            val token = tokenOf(list)
            val records = HashMap<String, Any>()
            (token ?: list).forEach { obj -> records[t.id(obj)] = obj }
            written[t.name] = records
            if (token != null) writtenListTokens[t.name] = token
        }
        writtenSettings = settings()
        journalLines = journalLineCount ?: storage()?.journalLineCount() ?: 0
    }

    /** Records what changed since the last save and writes it in the background. */
    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth", "ComplexCondition")
    fun save(entryBase: List<Entry>? = null, changedEntries: List<Entry> = emptyList()) {
        if (storage() == null) return
        val settings = settings()
        val now = clock()
        val fullSnapshot = compactNext || rewriteAll
        val ops = ArrayList<String>()
        tables().forEach { t ->
            val list = t.list()
            val token = tokenOf(list)
            if (token != null && writtenListTokens[t.name] === token) return@forEach
            if (t.name == "entries" && entryBase != null &&
                writtenListTokens[t.name] === entryBase && token != null
            ) {
                val seen = written.getOrPut(t.name) { HashMap() }
                changedEntries.forEach { entry ->
                    val id = entry.id
                    if (seen[id] !== entry) {
                        if (!fullSnapshot) {
                            ops += JSONObject().put("op", "put").put("t", t.name).put("at", now)
                                .put("v", t.json(entry)).toString()
                        }
                        seen[id] = entry
                        stamps["${t.name}/$id"] = longArrayOf(now, now)
                        tombs.remove("${t.name}/$id")
                    }
                }
                writtenListTokens[t.name] = token
                return@forEach
            }
            val seen = written.getOrPut(t.name) { HashMap() }
            val ids = HashSet<String>()
            (token ?: list).forEach { obj ->
                val id = t.id(obj)
                ids += id
                if (seen[id] !== obj) {
                    if (!fullSnapshot) {
                        ops += JSONObject().put("op", "put").put("t", t.name).put("at", now)
                            .put("v", t.json(obj)).toString()
                    }
                    seen[id] = obj
                    stamps["${t.name}/$id"] = longArrayOf(now, now)
                    tombs.remove("${t.name}/$id")
                }
            }
            if (seen.size != ids.size) {
                seen.keys.filter { it !in ids }.forEach { id ->
                    if (!fullSnapshot) {
                        ops += JSONObject().put("op", "del").put("t", t.name).put("id", id)
                            .put("at", now).toString()
                    }
                    seen.remove(id)
                    tombs["${t.name}/$id"] = longArrayOf(now, now)
                    stamps.remove("${t.name}/$id")
                }
            }
            if (token == null) writtenListTokens.remove(t.name) else writtenListTokens[t.name] = token
        }
        if (writtenSettings !== settings) {
            if (!fullSnapshot) ops += JSONObject().put("op", "settings").put("v", settings.toJson()).toString()
            writtenSettings = settings
        }
        if (ops.isEmpty() && !fullSnapshot) return
        journalLines += ops.size
        if (fullSnapshot || journalLines > COMPACT_AFTER) {
            compactNext = false
            rewriteAll = false
            journalLines = 0
            val snap = snapshotLists()
            writeSnapshot(snap)
        } else {
            storage()?.append(ops.joinToString("\n", postfix = "\n"), ::writeFailed)
        }
    }

    /**
     * Copies of the current lists (cheap: the records themselves are immutable), written later off the main thread,
     * line by line: version 3, a header line and then one record per line, so loading can use every CPU core and a big
     * shop is never one string in memory.
     */
    fun snapshotLists(includeSyncMetadata: Boolean = true): (SnapshotWriter) -> Unit {
        val s = settings()
        val lists = tables().map { table ->
            val list = table.list()
            table to (tokenOf(list) ?: list.toList())
        }
        val st = if (includeSyncMetadata) HashMap(stamps) else emptyMap()
        val tb = if (includeSyncMetadata) tombs.mapValues { it.value.copyOf() } else emptyMap()
        val epoch = JournalEpoch.new()
        return { out ->
            out.line(
                JSONObject().put("version", 3).put("epoch", epoch).put("settings", s.toJson())
                    .put(
                        "_tombs",
                        JSONObject().apply {
                            tb.forEach { (k, v) -> put(k, JSONArray().put(v[0]).put(v[1])) }
                        },
                    ).toString(),
            )
            val sb = StringBuilder(4096)
            lists.forEach { (t, l) ->
                l.forEach { obj ->
                    val id = t.id(obj)
                    val stp = st["${t.name}/$id"]
                    sb.setLength(0)
                    sb.append(t.name).append('\t').append(stp?.get(0) ?: 0L).append('\t').append(stp?.get(1) ?: 0L)
                        .append('\t').append(t.json(obj).toString())
                    out.line(sb.toString())
                }
            }
        }
    }

    private fun writeSnapshot(make: (SnapshotWriter) -> Unit) {
        storage()?.writeSnapshot(make) { e ->
            if (e == null) {
                // Everything is on disk again (unless another write failed while this one ran).
                if (!rewriteAll) saveError = null
            } else {
                // The changes of this save were not appended to the journal either: write everything again next time.
                writeFailed(e)
            }
        }
    }

    /** Appends lines made elsewhere (a sync merge) to the journal. */
    fun append(ops: List<String>) {
        val st = storage() ?: return
        journalLines += ops.size
        st.append(ops.joinToString("\n", postfix = "\n"), ::writeFailed)
    }

    /** The next save writes the whole snapshot (after a restore). */
    fun compactNext() {
        compactNext = true
    }

    /** The data was just written in full to new files (encryption switched): the journal is empty. */
    fun journalWritten() {
        journalLines = 0
    }

    /** Tests reopening the data: forget a failed write. */
    fun reset() {
        rewriteAll = false
        saveError = null
        // Let go of the records last written: they belong to the data being closed.
        written.clear()
        writtenListTokens.clear()
    }

    private companion object {
        const val COMPACT_AFTER = 4000
    }
}
