package com.stockbook.app.data.sync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.stockbook.app.data.replace
import org.json.JSONArray
import org.json.JSONObject

/** One synced table: its name, its list, and how a record turns into JSON and back. */
internal class SyncTable(
    val name: String,
    val list: () -> List<Any>,
    val id: (Any) -> String,
    val json: (Any) -> JSONObject,
    val from: (JSONObject) -> Any,
)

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

    /** An empty change set (nothing to send). */
    fun noChanges(): JSONObject =
        JSONObject().put("now", clock().now()).put("puts", JSONArray()).put("dels", JSONArray())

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
    fun applyChanges(o: JSONObject, force: Boolean = false): Int {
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
                val obj = runCatching { t.from(v) }.getOrNull() ?: continue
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
