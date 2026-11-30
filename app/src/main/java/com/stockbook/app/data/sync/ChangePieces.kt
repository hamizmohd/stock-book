package com.stockbook.app.data.sync

import com.stockbook.app.data.storage.SharedText
import org.json.JSONArray
import org.json.JSONObject

/**
 * A change set to send to another phone, record by record, never built whole: a big shop's first sync is hundreds of
 * MB of JSON. Made on the main thread from a quick copy of the lists and stamps; [puts] and [dels] turn each record
 * into JSON when it is sent, on any thread. [now] is the sender's clock when the copy was taken.
 */
class ChangeSource internal constructor(
    val now: Long,
    private val puts: ((JSONObject) -> Unit) -> Unit,
    private val dels: ((JSONObject) -> Unit) -> Unit,
) {
    /** Each change: every put (`{"t","at","v"}`) first, then every delete (`{"t","id","at"}`), as a merge applies them. */
    fun forEach(put: (JSONObject) -> Unit, del: (JSONObject) -> Unit) {
        puts(put)
        dels(del)
    }

    /** This set and then [extra]'s puts and deletes (puts still all before deletes). */
    fun plus(extra: JSONObject): ChangeSource = ChangeSource(
        now,
        { f ->
            puts(f)
            eachOf(extra.optJSONArray("puts"), f)
        },
        { f ->
            dels(f)
            eachOf(extra.optJSONArray("dels"), f)
        },
    )

    /** The whole set as one change set (tests and small sets only). */
    fun toJson(): JSONObject {
        val p = JSONArray()
        val d = JSONArray()
        forEach({ p.put(it) }, { d.put(it) })
        return JSONObject().put("now", now).put("puts", p).put("dels", d)
    }

    companion object {
        /** A change set already made whole. */
        fun of(o: JSONObject): ChangeSource = ChangeSource(
            o.optLong("now"),
            { f -> eachOf(o.optJSONArray("puts"), f) },
            { f -> eachOf(o.optJSONArray("dels"), f) },
        )

        private fun eachOf(a: JSONArray?, f: (JSONObject) -> Unit) {
            if (a == null) return
            for (i in 0 until a.length()) a.optJSONObject(i)?.let(f)
        }
    }
}

/**
 * A whole copy of the shop arriving in pieces (a staff phone's copy from the owner), collected off the main thread
 * as app records, and swapped in on the main thread when every piece is here ([StaffLinkHost.replaceAllWith]). Only
 * one piece of JSON is in memory at a time; the records themselves are what the phone keeps anyway, with their
 * repeated text shared ([SharedText]). Nothing on the phone changes until the copy is complete.
 *
 * One thread at a time ([add] is called piece after piece by the connection reading them).
 */
class IncomingCopy internal constructor(tables: List<SyncTable>) {
    private val byName = tables.associateBy { it.name }

    /** Per table, in arrival order: id -> record. A later put of the same id replaces it, as in a merge. */
    internal val records: Map<String, LinkedHashMap<String, Any>> =
        LinkedHashMap<String, LinkedHashMap<String, Any>>().apply { tables.forEach { put(it.name, LinkedHashMap()) } }

    /** "table/id" -> the stamp of the edit, for records in [records]. */
    internal val putAt = HashMap<String, Long>()

    /** "table/id" -> the stamp of the delete, for records deleted on the owner phone. */
    internal val delAt = HashMap<String, Long>()

    private val shared = SharedText()

    /** Adds one piece (`{"puts":[…], "dels":[…]}`). Records this app can't read are left out, as in a merge. */
    fun add(piece: JSONObject) {
        piece.optJSONArray("puts")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let(::put) }
        piece.optJSONArray("dels")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let(::delete) }
    }

    private fun put(c: JSONObject) {
        val t = byName[c.optString("t")] ?: return
        val v = c.optJSONObject("v") ?: return
        val obj = runCatching { t.from(v) }.getOrNull() ?: return
        val id = t.id(obj)
        records.getValue(t.name)[id] = shared.record(obj)
        putAt["${t.name}/$id"] = c.optLong("at")
        delAt.remove("${t.name}/$id")
    }

    /** As in a forced merge (the owner's copy is taken as it is): the delete always applies. */
    private fun delete(c: JSONObject) {
        val t = byName[c.optString("t")] ?: return
        val id = c.optString("id")
        val k = "${t.name}/$id"
        records.getValue(t.name).remove(id)
        putAt.remove(k)
        delAt[k] = c.optLong("at")
    }
}
