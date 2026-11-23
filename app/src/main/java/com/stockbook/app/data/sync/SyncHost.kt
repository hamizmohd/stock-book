package com.stockbook.app.data.sync

import com.stockbook.app.data.Settings
import org.json.JSONObject

/** What sync between phones needs from the shop (ShopData provides it; tests can provide their own). */
interface SyncHost {
    val settings: Settings

    fun updateSettings(f: (Settings) -> Settings)

    /** The phone's own clock. */
    fun wallClock(): Long

    /** Records changed after [since], to send to the other phone. */
    fun changesSince(since: Long): JSONObject

    /** An empty change set. */
    fun noChanges(): JSONObject

    /** Merges the other phone's changes; returns how many records changed here. */
    fun applyChanges(o: JSONObject, force: Boolean = false): Int

    /** Nothing entered yet: the first sync takes the main phone's data as it is. */
    fun isEmptyShop(): Boolean

    /** After joining, drop this phone's own blank store. */
    fun dropEmptyLocalStores()

    /** Records the last merge skipped because their stamp was too far ahead. */
    val skippedFuture: Int
}
