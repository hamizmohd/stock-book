package com.stockbook.app.data.sync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.stockbook.app.data.replace
import com.stockbook.app.data.storage.SharedText
import org.json.JSONArray
import org.json.JSONObject

/**
 * Sync between phones: which records to send ([changesSince]) and merging what another phone sent
 * ([applyChanges]). For each record the newer edit wins; [MergeRules] settles ties the same way on every phone.
 *
 * [stamps] and [tombs] are shared with the saving code ("table/id" -> [time of the edit on the phone that made it,
 * time it last changed on this phone]); [written] is what is already on disk, so a merged record isn't written
 * twice. [journal] appends the merge's lines to the journal; [afterMerge] tidies up (renumbering clashing bills,
 * unlinking orphan bank lines, making sure a store exists).
 */
internal class SyncMerger(
    private val tables: () -> List<SyncTable>,
    private val stamps: HashMap<String, LongArray>,
    private val tombs: HashMap<String, LongArray>,
    private val clock: () -> HybridClock,
    private val written: HashMap<String, HashMap<String, Any>>,
    private val journal: (List<String>) -> Unit,
    private val afterMerge: () -> Unit,
) {
    /** How many records the last merge ignored because their stamp was too far ahead. Shown on the sync screen. */
    var skippedFuture by mutableIntStateOf(0)
        private set

    /** The newest stamp this phone has for record [id] of [table] (an edit or a delete), or -1 if none. */
    fun localStamp(table: String, id: String): Long {
        val k = "$table/$id"
        return maxOf(stamps[k]?.get(0) ?: -1, tombs[k]?.get(0) ?: -1)
    }

    /** Moves this phone's clock past [at] (unless [at] is too far ahead to believe), so the next stamp is newer. */
    fun observe(at: Long) {
        val hc = clock()
        if (at <= hc.limit()) hc.observe(at)
    }

    /**
     * Owner phone: stamps record [id] of [table] as changed now, without changing it, and returns the change to send:
     * the record, or a delete if this phone doesn't have it. Used to undo a change a staff phone wasn't allowed to
     * make; being newer than that change, it wins on the staff phone, and when the staff phone offers it back it is
     * no newer than this copy, so it is not refused again.
     */
    fun restamp(table: String, id: String): JSONObject? {
        val t = tables().firstOrNull { it.name == table } ?: return null
        val now = clock().now()
        val k = "$table/$id"
        val obj = t.list().firstOrNull { t.id(it) == id }
        return if (obj != null) {
            val v = t.json(obj)
            stamps[k] = longArrayOf(now, now)
            tombs.remove(k)
            val op = JSONObject().put("op", "put").put("t", table).put("at", now).put("seq", now).put("v", v)
            journal(listOf(op.toString()))
            JSONObject().put("t", table).put("at", now).put("v", v)
        } else {
            tombs[k] = longArrayOf(now, now)
            stamps.remove(k)
            val op = JSONObject().put("op", "del").put("t", table).put("id", id).put("at", now).put("seq", now)
            journal(listOf(op.toString()))
            JSONObject().put("t", table).put("id", id).put("at", now)
        }
    }

    /** An empty change set (nothing to send). */
    fun noChanges(): JSONObject =
        JSONObject().put("now", clock().now()).put("puts", JSONArray()).put("dels", JSONArray())

    /** Only edits made here are waiting to leave this phone; received edits are already on the main phone. */
    fun pendingCount(since: Long): Int = stamps.values.count { it[0] == it[1] && it[1] > since } +
        tombs.values.count { it[0] == it[1] && it[1] > since }

    /**
     * What changed after [since], to send to another phone. Call on the main thread: it takes a quick copy of the
     * lists and stamps; the returned [ChangeSource] turns the records into JSON one by one, on any thread, as they
     * are sent (a year of bills is never one big piece of JSON).
     */
    fun source(since: Long): ChangeSource {
        val lists = tables().map { t -> t to t.list().toList() }
        val stampsNow = HashMap(stamps)
        val tombsNow = HashMap(tombs)
        val now = clock().now()
        return ChangeSource(
            now,
            { put ->
                lists.forEach { (t, list) ->
                    list.forEach { obj ->
                        val st = stampsNow[t.name + "/" + t.id(obj)] ?: NEVER_STAMPED
                        if (st[1] > since || since == 0L) {
                            put(JSONObject().put("t", t.name).put("at", st[0]).put("v", t.json(obj)))
                        }
                    }
                }
            },
            { del ->
                tombsNow.forEach { (k, v) ->
                    if (v[1] > since) {
                        del(
                            JSONObject().put("t", k.substringBefore('/')).put("id", k.substringAfter('/'))
                                .put("at", v[0]),
                        )
                    }
                }
            },
        )
    }

    /**
     * Any thread: turns each record the other phone sent into an app record, the slow part of a merge, so
     * [applyChanges] on the main thread only decides which edit wins and swaps the lists. Repeated text in the
     * records (item names, units, store ids) is kept once ([SharedText]).
     */
    fun prepare(o: JSONObject): PreparedChanges {
        val byName = tables().associateBy { it.name }
        val shared = SharedText()
        val records = java.util.IdentityHashMap<JSONObject, Any>()
        // Only a put naming a table this app knows, with its record, is prepared here.
        val puts = o.optJSONArray("puts") ?: org.json.JSONArray()
        for (i in 0 until puts.length()) {
            val c = puts.optJSONObject(i)
            val t = byName[c?.optString("t")]
            val v = c?.optJSONObject("v")
            if (t != null && v != null) runCatching { t.from(v) }.getOrNull()?.let { records[v] = shared.record(it) }
        }
        return PreparedChanges(records)
    }

    /** Records changed on this phone (or received from others) after [since], as one change set (small sets, tests). */
    fun changesSince(since: Long): JSONObject = source(since).toJson()

    /**
     * Merges changes from another phone: for each record the newer edit wins. Returns how many records changed here.
     * Two edits with exactly the same stamp are settled the same way on every phone (a delete beats an edit;
     * between two edits the one whose text sorts higher wins), so phones can't end up disagreeing.
     */
    fun applyChanges(o: JSONObject, force: Boolean = false, prepared: PreparedChanges = PreparedChanges.NONE): Int {
        val merged = merge(o, force, prepared)
        finishMerge(merged.skipped)
        return merged.changed
    }

    /**
     * One piece of a change set that arrives in pieces: merged as [applyChanges] does, but the tidy-up waits for
     * [finishMerge], once every piece is here (a bank line's bill may still be on its way).
     */
    fun applyPiece(o: JSONObject, force: Boolean, prepared: PreparedChanges): Merged = merge(o, force, prepared)

    /** After the last piece: renumber clashing bills, unlink orphan bank lines, and show what was [skipped]. */
    fun finishMerge(skipped: Int) {
        afterMerge()
        skippedFuture = skipped
    }

    /**
     * Main thread: every record replaced by [copy] (a staff phone taking the owner's copy, or a new copy for a new
     * role). This phone's settings stay. The records count as written (the caller writes the whole data file next),
     * so none of them looks like an edit made on this phone; records dated too far ahead are skipped and counted.
     */
    fun replaceAll(copy: IncomingCopy) {
        val hc = clock()
        val limit = hc.limit()
        copy.putAt.values.forEach { if (it <= limit) hc.observe(it) }
        copy.delAt.values.forEach { if (it <= limit) hc.observe(it) }
        val now = hc.now()
        var skipped = 0
        stamps.clear()
        tombs.clear()
        tables().forEach { t ->
            val records = copy.records.getValue(t.name)
            val keep = ArrayList<Any>(records.size)
            val seen = HashMap<String, Any>(records.size)
            records.forEach { (id, obj) ->
                val k = "${t.name}/$id"
                val at = copy.putAt.getValue(k)
                if (at > limit) {
                    skipped++
                } else {
                    keep += obj
                    seen[id] = obj
                    stamps[k] = longArrayOf(at, now)
                }
            }
            @Suppress("UNCHECKED_CAST")
            (t.list() as SnapshotStateList<Any>).replace(keep)
            written[t.name] = seen
        }
        copy.delAt.forEach { (k, at) ->
            if (at > limit) skipped++ else tombs[k] = longArrayOf(at, now)
        }
        finishMerge(skipped)
    }

    private fun merge(o: JSONObject, force: Boolean, prepared: PreparedChanges): Merged {
        val hc = clock()
        // Move our clock past everything the other phone has stamped before stamping anything ourselves.
        // Stamps more than two days ahead of our clock are not believed: those records are skipped and counted.
        val limit = hc.limit()
        o.optJSONArray("puts")?.let { a -> each(a) { if (it.optLong("at") <= limit) hc.observe(it.optLong("at")) } }
        o.optJSONArray("dels")?.let { a -> each(a) { if (it.optLong("at") <= limit) hc.observe(it.optLong("at")) } }
        val run = MergeRun(force, prepared, limit, hc.now())
        o.optJSONArray("puts")?.let { a -> each(a, run::put) }
        o.optJSONArray("dels")?.let { a -> each(a, run::delete) }
        return run.finish()
    }

    /** Each change in [a] (every entry must be an object: a malformed set is refused whole). */
    private inline fun each(a: JSONArray, f: (JSONObject) -> Unit) {
        for (i in 0 until a.length()) f(a.getJSONObject(i))
    }

    /** One merge: the other phone's changes, one by one, against this phone's records. */
    private inner class MergeRun(
        private val force: Boolean,
        private val prepared: PreparedChanges,
        private val limit: Long,
        private val now: Long,
    ) {
        private val byName = tables().associateBy { it.name }
        private val ops = ArrayList<String>()
        private var changedRecords = 0
        private var skipped = 0

        // Changes are made to a plain copy of each table and written back to the screen's list once at the end.
        // Replacing records one by one in the observable list cost about 0.16 ms each (4.9 s for 30,000), far more
        // than everything else in a merge; one write-back per table is linear.
        private val work = HashMap<String, ArrayList<Any>>()

        // Where each record sits in its table, worked out once per table, so no record is found by walking the list.
        private val positions = HashMap<String, HashMap<String, Int>>()

        // Records to delete are taken out in one pass at the end, so positions stay valid meanwhile.
        private val gone = HashMap<String, HashSet<String>>()
        private val changed = HashSet<String>()

        private fun workOf(t: SyncTable) = work.getOrPut(t.name) { ArrayList(t.list()) }

        private fun positionsOf(t: SyncTable) = positions.getOrPut(t.name) {
            HashMap<String, Int>().also { m -> workOf(t).forEachIndexed { i, o -> m.putIfAbsent(t.id(o), i) } }
        }

        private fun localAt(k: String) = maxOf(stamps[k]?.get(0) ?: -1, tombs[k]?.get(0) ?: -1)

        /** A stamp too far ahead to believe: the change is skipped and counted. */
        private fun tooFarAhead(at: Long): Boolean = (at > limit).also { if (it) skipped++ }

        fun put(c: JSONObject) {
            val t = byName[c.optString("t")]
            val v = c.optJSONObject("v")
            val at = c.optLong("at")
            if (t == null || v == null || tooFarAhead(at)) return
            val obj = winner(t, v, at) ?: return
            val id = v.optString("id")
            val k = "${t.name}/$id"
            val list = workOf(t)
            val pos = positionsOf(t)[id]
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
            ops += JSONObject().put("op", "put").put("t", t.name).put("at", at).put("seq", now).put("v", v).toString()
            changedRecords++
        }

        /** The other phone's record [v] of [t], stamped [at], if its edit wins here; null if this phone's copy stays. */
        private fun winner(t: SyncTable, v: JSONObject, at: Long): Any? {
            val k = "${t.name}/${v.optString("id")}"
            val mine = positionsOf(t)[v.optString("id")]?.let { workOf(t)[it] }
            if (!MergeRules.mayReplace(at, localAt(k), tombs[k]?.get(0), mine != null, force)) return null
            val obj = prepared.records[v] ?: runCatching { t.from(v) }.getOrNull() ?: return null
            // Same stamp on both phones: keep the copy whose text sorts higher (identical copies change nothing).
            val keepMine = !force &&
                mine != null &&
                MergeRules.tieKeepsMine(at, localAt(k), { t.json(obj).toString() }, { t.json(mine).toString() })
            return obj.takeUnless { keepMine }
        }

        fun delete(c: JSONObject) {
            val t = byName[c.optString("t")] ?: return
            val id = c.optString("id")
            val k = "${t.name}/$id"
            val at = c.optLong("at")
            if (tooFarAhead(at)) return
            // on an exact tie the delete wins, on every phone
            if (!MergeRules.deleteApplies(at, stamps[k]?.get(0), force, deletedAt = tombs[k]?.get(0))) return
            if (positionsOf(t).remove(id) != null) {
                gone.getOrPut(t.name) { HashSet() } += id
                changed += t.name
                changedRecords++
            }
            written[t.name]?.remove(id)
            tombs[k] = longArrayOf(at, now)
            stamps.remove(k)
            ops += JSONObject().put("op", "del").put("t", t.name).put("id", id).put("at", at).put("seq", now)
                .toString()
        }

        /** Writes the changed tables back to the screen's lists and the merge to the journal. */
        fun finish(): Merged {
            changed.forEach { name -> writeBack(byName.getValue(name), work.getValue(name), gone[name]) }
            if (ops.isNotEmpty()) journal(ops)
            return Merged(changedRecords, skipped)
        }
    }

    /** The merged copy [list] of table [t], without the records [gone], becomes the screen's list. */
    private fun writeBack(t: SyncTable, list: ArrayList<Any>, gone: Set<String>?) {
        gone?.let { ids -> list.removeAll { t.id(it) in ids } }
        @Suppress("UNCHECKED_CAST")
        (t.list() as SnapshotStateList<Any>).replace(list)
    }

    private companion object {
        /** The stamp of a record saved before stamps existed: sent on a first sync only. */
        val NEVER_STAMPED = longArrayOf(0, 0)
    }
}
