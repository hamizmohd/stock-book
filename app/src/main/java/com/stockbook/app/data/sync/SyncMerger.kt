package com.stockbook.app.data.sync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.stockbook.app.data.replace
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
     * As [changesSince], in two steps: on the main thread a quick copy of the lists and stamps; the returned
     * function turns them into JSON on any thread (the slow part with a year of bills).
     */
    fun changesSinceMaker(since: Long): () -> JSONObject {
        val lists = tables().map { t -> t to t.list().toList() }
        val stampsNow = HashMap(stamps)
        val tombsNow = HashMap(tombs)
        val now = clock().now()
        return {
            val puts = JSONArray()
            val dels = JSONArray()
            lists.forEach { (t, list) ->
                list.forEach { obj ->
                    val st = stampsNow[t.name + "/" + t.id(obj)] ?: longArrayOf(0, 0)
                    if (st[1] > since || since == 0L) {
                        puts.put(JSONObject().put("t", t.name).put("at", st[0]).put("v", t.json(obj)))
                    }
                }
            }
            tombsNow.forEach { (k, v) ->
                if (v[1] > since) {
                    dels.put(
                        JSONObject().put("t", k.substringBefore('/')).put("id", k.substringAfter('/')).put("at", v[0]),
                    )
                }
            }
            JSONObject().put("now", now).put("puts", puts).put("dels", dels)
        }
    }

    /**
     * Any thread: turns each record the other phone sent into an app record, the slow part of a merge, so
     * [applyChanges] on the main thread only decides which edit wins and swaps the lists.
     */
    fun prepare(o: JSONObject): PreparedChanges {
        val byName = tables().associateBy { it.name }
        val records = java.util.IdentityHashMap<JSONObject, Any>()
        o.optJSONArray("puts")?.let { a ->
            for (i in 0 until a.length()) {
                val c = a.optJSONObject(i) ?: continue
                val t = byName[c.optString("t")] ?: continue
                val v = c.optJSONObject("v") ?: continue
                runCatching { t.from(v) }.getOrNull()?.let { records[v] = it }
            }
        }
        return PreparedChanges(records)
    }

    /** Records changed on this phone (or received from others) after [since], for sending to another phone. */
    fun changesSince(since: Long): JSONObject {
        val puts = JSONArray()
        val dels = JSONArray()
        tables().forEach { t ->
            t.list().forEach { obj ->
                val k = t.name + "/" + t.id(obj)
                val st = stamps[k] ?: longArrayOf(0, 0)
                if (st[1] > since || since == 0L) {
                    puts.put(JSONObject().put("t", t.name).put("at", st[0]).put("v", t.json(obj)))
                }
            }
        }
        tombs.forEach { (k, v) ->
            if (v[1] > since) {
                dels.put(JSONObject().put("t", k.substringBefore('/')).put("id", k.substringAfter('/')).put("at", v[0]))
            }
        }
        return JSONObject().put("now", clock().now()).put("puts", puts).put("dels", dels)
    }

    /**
     * Merges changes from another phone: for each record the newer edit wins. Returns how many records changed here.
     * Two edits with exactly the same stamp are settled the same way on every phone (a delete beats an edit;
     * between two edits the one whose text sorts higher wins), so phones can't end up disagreeing.
     */
    fun applyChanges(o: JSONObject, force: Boolean = false, prepared: PreparedChanges = PreparedChanges.NONE): Int {
        val hc = clock()
        // Move our clock past everything the other phone has stamped before stamping anything ourselves.
        // Stamps more than two days ahead of our clock are not believed: those records are skipped and counted.
        val limit = hc.limit()
        var skipped = 0
        for (key in listOf("puts", "dels")) {
            o.optJSONArray(key)?.let { a ->
                for (i in 0 until a.length()) {
                    a.optJSONObject(i)?.optLong("at")?.let { if (it <= limit) hc.observe(it) }
                }
            }
        }
        val now = hc.now()
        val ops = ArrayList<String>()
        var n = 0
        val byName = tables().associateBy { it.name }
        fun localAt(k: String) = maxOf(stamps[k]?.get(0) ?: -1, tombs[k]?.get(0) ?: -1)
        // Changes are made to a plain copy of each table and written back to the screen's list once at the end.
        // Replacing records one by one in the observable list cost about 0.16 ms each (4.9 s for 30,000), far more
        // than everything else in a merge; one write-back per table is linear.
        val work = HashMap<String, ArrayList<Any>>()
        fun workOf(t: SyncTable) = work.getOrPut(t.name) { ArrayList(t.list()) }
        // Where each record sits in its table, worked out once per table, so no record is found by walking the list.
        val positions = HashMap<String, HashMap<String, Int>>()
        fun positionsOf(t: SyncTable) = positions.getOrPut(t.name) {
            HashMap<String, Int>().also { m -> workOf(t).forEachIndexed { i, o -> m.putIfAbsent(t.id(o), i) } }
        }
        // Records to delete are taken out in one pass at the end, so positions stay valid meanwhile.
        val gone = HashMap<String, HashSet<String>>()
        val changed = HashSet<String>()
        o.optJSONArray("puts")?.let { a ->
            for (i in 0 until a.length()) {
                val c = a.getJSONObject(i)
                val t = byName[c.optString("t")] ?: continue
                val v = c.optJSONObject("v") ?: continue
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
                if (!MergeRules.mayReplace(at, localAt(k), tombs[k]?.get(0), exists, force)) continue
                val obj = prepared.records[v] ?: runCatching { t.from(v) }.getOrNull() ?: continue
                // Same stamp on both phones: keep the copy whose text sorts higher (identical copies change nothing).
                if (!force &&
                    mine != null &&
                    MergeRules.tieKeepsMine(at, localAt(k), { t.json(obj).toString() }, { t.json(mine).toString() })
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
                if (!MergeRules.deleteApplies(at, stamps[k]?.get(0), force)) continue
                if (positionsOf(t).remove(id) != null) {
                    gone.getOrPut(t.name) { HashSet() } += id
                    changed += t.name
                    n++
                }
                written[t.name]?.remove(id)
                tombs[k] = longArrayOf(at, now)
                stamps.remove(k)
                ops += JSONObject().put("op", "del").put("t", t.name).put("id", id).put("at", at).put("seq", now)
                    .toString()
            }
        }
        changed.forEach { name ->
            val t = byName.getValue(name)
            val list = workOf(t)
            gone[name]?.let { ids -> list.removeAll { t.id(it) in ids } }
            @Suppress("UNCHECKED_CAST")
            (t.list() as SnapshotStateList<Any>).replace(list)
        }
        if (ops.isNotEmpty()) journal(ops)
        afterMerge()
        skippedFuture = skipped
        return n
    }
}
