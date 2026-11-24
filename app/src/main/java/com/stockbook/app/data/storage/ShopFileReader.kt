package com.stockbook.app.data.storage

import com.stockbook.app.data.Settings
import com.stockbook.app.data.sync.SyncTable
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Reads the shop from storage: the snapshot (version 1-2 single JSON, or version 3 one record per line), then
 * the journal on top. Parsing runs on all CPU cores; call it on a background thread.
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
    )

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

    internal fun read(s: ShopStorage, tableDefs: List<SyncTable>): Loaded? {
        if (!s.hasData()) return null
        val byName = tableDefs.associateBy { it.name }
        val tables = LinkedHashMap<String, LinkedHashMap<String, Any>>().apply {
            tableDefs.map { it.name }.forEach { put(it, LinkedHashMap()) }
        }
        val st = HashMap<String, LongArray>()
        val tb = HashMap<String, LongArray>()
        var settings: Settings? = null
        fun tombsFrom(j: JSONObject?) = j?.keys()?.forEach { k ->
            j.optJSONArray(k)?.let { a ->
                tb[k] = longArrayOf(a.optLong(0), a.optLong(1))
            }
        }

        var skipped = 0
        var fromBackup = false

        fun readSnapshotText(text: String) {
            val firstLine = text.substringBefore('\n')
            val v3 = runCatching { JSONObject(firstLine).optInt("version") == 3 }.getOrDefault(false)
            if (!v3) {
                // Older single-JSON snapshot (versions 1–2).
                val o = JSONObject(text)
                settings = o.optJSONObject("settings")?.let { Settings.from(it) }
                tableDefs.map { it.name }.forEach { t ->
                    val a = o.optJSONArray(t) ?: return@forEach
                    val def = byName.getValue(t)
                    parallelMap((0 until a.length()).map { a.getJSONObject(it) }) { def.from(it) }.forEach {
                        tables.getValue(t)[def.id(it)] = it
                    }
                }
                o.optJSONObject("_stamps")?.let { j ->
                    j.keys().forEach { k ->
                        j.optJSONArray(k)?.let { a ->
                            st[k] = longArrayOf(a.optLong(0), a.optLong(1))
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
                val body = lines.subList(1, lines.size).filter { it.isNotEmpty() }
                val parsed = parallelMap(body) { line ->
                    runCatching {
                        val p = line.split('\t', limit = 4)
                        val def = byName.getValue(p[0])
                        val obj = def.from(JSONObject(p[3]))
                        SnapshotRecord(p[0], def.id(obj), obj, p[1].toLong(), p[2].toLong())
                    }.getOrNull()
                }
                // A damaged record line is left out and kept aside; the rest of the shop still opens.
                val bad = body.filterIndexed { i, _ -> parsed[i] == null }
                if (bad.isNotEmpty()) {
                    skipped += bad.size
                    s.keepSkipped(bad)
                }
                parsed.filterNotNull().forEach { r ->
                    tables.getValue(r.table)[r.id] = r.record
                    if (r.editedAt > 0) st["${r.table}/${r.id}"] = longArrayOf(r.editedAt, r.changedAt)
                }
            }
        }

        fun clear() {
            tables.values.forEach { it.clear() }
            st.clear()
            tb.clear()
            settings = null
            skipped = 0
        }

        try {
            s.readSnapshot()?.let { readSnapshotText(it) }
        } catch (e: Exception) {
            // The snapshot is damaged (or can't be decrypted): open the previous one with the journal, and tell the
            // owner. Without a previous snapshot the error goes up and the files are kept aside as before.
            val previous = s.readBackupSnapshot() ?: throw e
            clear()
            readSnapshotText(previous)
            fromBackup = true
        }
        s.readJournal { line ->
            val op = runCatching { JSONObject(line) }.getOrNull() ?: return@readJournal // torn last line
            val t = op.optString("t")
            val at = op.optLong("at", 0)
            val seq = op.optLong("seq", at)
            when (op.optString("op")) {
                "put" -> {
                    val def = byName[t] ?: return@readJournal
                    val obj = runCatching { def.from(op.getJSONObject("v")) }.getOrNull() ?: return@readJournal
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
        return Loaded(settings, tables.mapValues { it.value.values }, st, tb, skipped, fromBackup)
    }
}
