package com.stockbook.app.data.sync

import com.stockbook.app.data.BillNumbers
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

/** One piece merged: how many records changed here, and how many were skipped as dated too far ahead. */
class Merged(val changed: Int, val skipped: Int)

/** What sync between phones needs from the shop (ShopData provides it; tests can provide their own). */
interface SyncHost {
    val syncGeneration: Any get() = this
    val syncAvailable: Boolean get() = true

    val settings: Settings

    fun updateSettings(f: (Settings) -> Settings)

    /** The phone's own clock. */
    fun wallClock(): Long

    /** Records changed after [since], to send to the other phone. */
    fun changesSince(since: Long): JSONObject

    /**
     * Call on the main thread: takes a quick copy of what changed after [since]; the [ChangeSource] turns it into
     * JSON record by record as it is sent, on any thread.
     */
    fun changesSource(since: Long): ChangeSource = ChangeSource.of(changesSince(since))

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

    /**
     * Main thread: merges one piece of a change set that arrives in pieces. The tidy-up after a merge waits for
     * [finishMerge], called once when every piece is here.
     */
    fun applyPiece(o: JSONObject, force: Boolean, prepared: PreparedChanges): Merged =
        Merged(applyChanges(o, force, prepared), skippedFuture)

    /** Main thread, after the last piece: tidies up and shows how many records were [skipped] in all. */
    fun finishMerge(skipped: Int) = Unit

    /** Nothing entered yet: the first sync takes the main phone's data as it is. */
    fun isEmptyShop(): Boolean

    /** After joining, drop this phone's own blank store. */
    fun dropEmptyLocalStores()

    /** Records the last merge skipped because their stamp was too far ahead. */
    val skippedFuture: Int

    /**
     * Main phone, main thread: the bill-number code of the paired phone with [deviceId] (docs/SYNC.md): the one it
     * was given before, or the next free one (never a code a staff phone has). "" when there is no free code.
     */
    fun phoneCodeFor(deviceId: String): String {
        if (deviceId.isBlank()) return ""
        settings.syncPhones[deviceId]?.let { return it }
        val taken = settings.syncPhones.values + settings.linkedDevices.map { it.series }
        val code = BillNumbers.nextPhoneCode(taken) ?: return ""
        updateSettings { it.copy(syncPhones = it.syncPhones + (deviceId to code)) }
        return code
    }
}
