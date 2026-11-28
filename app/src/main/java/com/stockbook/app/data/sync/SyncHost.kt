package com.stockbook.app.data.sync

import com.stockbook.app.data.Settings
import org.json.JSONObject

/**
 * Another phone's records already turned into app records, done off the main thread ([SyncHost.prepareChanges]),
 * so the main thread only decides which edit wins and swaps the lists.
 */
class PreparedChanges internal constructor(internal val records: Map<JSONObject, Any>) {
    companion object {
        /** Nothing prepared: the merge turns the records into app records itself. */
        val NONE = PreparedChanges(emptyMap())
    }
}

/** What sync between phones needs from the shop (ShopData provides it; tests can provide their own). */
interface SyncHost {
    val settings: Settings

    fun updateSettings(f: (Settings) -> Settings)

    /** The phone's own clock. */
    fun wallClock(): Long

    /** Records changed after [since], to send to the other phone. */
    fun changesSince(since: Long): JSONObject

    /**
     * Call on the main thread: takes a quick copy of what to send and returns the slow part (turning the records
     * into JSON), which may run on any thread.
     */
    fun changesSinceMaker(since: Long): () -> JSONObject {
        val c = changesSince(since)
        return { c }
    }

    /** An empty change set. */
    fun noChanges(): JSONObject

    /** Local records not yet acknowledged by the main phone. */
    fun pendingCount(since: Long): Int = 0

    /** Merges the other phone's changes; returns how many records changed here. */
    fun applyChanges(o: JSONObject, force: Boolean = false): Int

    /** Any thread: turns the other phone's records into app records ahead of [applyChanges]. */
    fun prepareChanges(o: JSONObject): PreparedChanges = PreparedChanges.NONE

    /** As [applyChanges], with records already turned into app records by [prepareChanges]. Main thread. */
    fun applyChanges(o: JSONObject, force: Boolean, prepared: PreparedChanges): Int = applyChanges(o, force)

    /** Nothing entered yet: the first sync takes the main phone's data as it is. */
    fun isEmptyShop(): Boolean

    /** After joining, drop this phone's own blank store. */
    fun dropEmptyLocalStores()

    /** Records the last merge skipped because their stamp was too far ahead. */
    val skippedFuture: Int
}
