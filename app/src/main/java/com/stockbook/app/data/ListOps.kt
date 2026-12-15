package com.stockbook.app.data

import androidx.compose.runtime.snapshots.SnapshotStateList

// Small edits on the shop's snapshot lists, shared by ShopData and the repositories.

/** Replaces the whole list in one go. */
internal fun <T> SnapshotStateList<T>.replace(v: List<T>) {
    clear()
    addAll(v)
}

/** Replaces each record with [f] of it; records [f] returns unchanged are not touched (screens don't redraw). */
internal fun <T> SnapshotStateList<T>.mapInPlace(f: (T) -> T) {
    for (i in indices) {
        val n = f(this[i])
        if (n !== this[i]) this[i] = n
    }
}

/** Replaces the record with the same id, or adds it. */
internal fun <T> SnapshotStateList<T>.upsert(v: T, id: (T) -> String) {
    val idx = indexOfFirst { id(it) == id(v) }
    if (idx >= 0) this[idx] = v else add(v)
}

/** [upsert] for many records at once: each is found by its id without searching the whole list again. */
internal fun <T> SnapshotStateList<T>.upsertAll(changed: List<T>, id: (T) -> String) {
    val at = HashMap<String, Int>()
    forEachIndexed { i, v -> at.putIfAbsent(id(v), i) }
    val new = LinkedHashMap<String, T>()
    changed.forEach { v ->
        val i = at[id(v)]
        if (i != null) this[i] = v else new[id(v)] = v
    }
    addAll(new.values)
}
