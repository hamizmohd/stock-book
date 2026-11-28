package com.stockbook.app

import com.stockbook.app.data.Item
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.sync.HybridClock
import com.stockbook.app.data.sync.SyncMerger
import com.stockbook.app.data.sync.shopTables
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** SyncMerger on its own: a plain ShopState, a fake clock and an in-memory journal. No testShop, no Robolectric. */
class SyncMergerTest {
    private var wall = 1_000_000L
    private val shop = ShopState()
    private val state = shop.writer()
    private val stamps = HashMap<String, LongArray>()
    private val tombs = HashMap<String, LongArray>()
    private val written = HashMap<String, HashMap<String, Any>>()
    private val journal = ArrayList<String>()
    private var tidied = 0
    private val clock = HybridClock { wall }
    private val merger = SyncMerger(
        tables = { shopTables(state) },
        stamps = stamps,
        tombs = tombs,
        clock = { clock },
        written = written,
        journal = { journal += it },
        afterMerge = { tidied++ },
    )

    private fun put(item: Item, at: Long) = JSONObject().put("t", "items").put("at", at).put("v", item.toJson())

    private fun changes(puts: List<JSONObject> = emptyList(), dels: List<JSONObject> = emptyList()) =
        JSONObject().put("now", wall).put("puts", JSONArray(puts)).put("dels", JSONArray(dels))

    @Test fun aNewRecordFromTheOtherPhoneIsAddedAndJournalled() {
        val n = merger.applyChanges(changes(listOf(put(Item(id = "i1", name = "Soap"), wall - 10))))
        assertEquals(1, n)
        assertEquals(listOf("Soap"), state.items.map { it.name })
        assertEquals(1, journal.size)
        assertTrue(journal.single().contains("\"op\":\"put\""))
        assertEquals("what is on disk is updated too", "Soap", (written["items"]!!["i1"] as Item).name)
        assertEquals(1, tidied)
    }

    @Test fun theNewerEditWinsAndAnOlderOneIsIgnored() {
        merger.applyChanges(changes(listOf(put(Item(id = "i1", name = "New"), wall - 5))))
        merger.applyChanges(changes(listOf(put(Item(id = "i1", name = "Old"), wall - 50))))
        assertEquals(listOf("New"), state.items.map { it.name })
    }

    @Test fun aDeleteRemovesTheRecordAndLeavesATombstone() {
        merger.applyChanges(changes(listOf(put(Item(id = "i1", name = "Soap"), wall - 50))))
        val del = JSONObject().put("t", "items").put("id", "i1").put("at", wall - 5)
        assertEquals(1, merger.applyChanges(changes(dels = listOf(del))))
        assertTrue(state.items.isEmpty())
        assertTrue("items/i1" in tombs)
        assertTrue("items/i1" !in stamps)
    }

    @Test fun aStampFarInTheFutureIsSkippedAndCounted() {
        val far = wall + HybridClock.MAX_AHEAD_MS + 60_000
        assertEquals(0, merger.applyChanges(changes(listOf(put(Item(id = "i1", name = "Soap"), far)))))
        assertTrue(state.items.isEmpty())
        assertEquals(1, merger.skippedFuture)
    }

    @Test fun changesSinceSendsOnlyWhatChangedAfterThatTime() {
        merger.applyChanges(changes(listOf(put(Item(id = "i1", name = "Soap"), wall - 50))))
        val sinceNow = merger.changesSince(clock.now())
        assertEquals(0, sinceNow.getJSONArray("puts").length())
        val all = merger.changesSince(0)
        assertEquals(1, all.getJSONArray("puts").length())
        assertEquals("items", all.getJSONArray("puts").getJSONObject(0).getString("t"))
    }

    @Test fun pendingCountExcludesChangesJustReceivedFromTheMainPhone() {
        stamps["items/local"] = longArrayOf(wall + 1, wall + 1)
        tombs["items/deleted-here"] = longArrayOf(wall + 2, wall + 2)
        assertEquals(2, merger.pendingCount(wall))
        merger.applyChanges(changes(listOf(put(Item(id = "received", name = "Soap"), wall - 10))))
        assertEquals(2, merger.pendingCount(wall))
    }
}
