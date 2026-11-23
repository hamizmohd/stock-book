package com.stockbook.app

import com.stockbook.app.data.Item
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.data.storage.ShopFileReader
import com.stockbook.app.data.storage.ShopJournal
import com.stockbook.app.data.sync.shopTables
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ShopJournal on its own: what a save appends, and that the files read back the same. No testShop, no Robolectric. */
class ShopJournalTest {
    private var now = 5_000L
    private val shop = ShopState()
    private val state = shop.writer()
    private val storage = MemoryShopStorage()
    private val tables = shopTables(state)
    private val journal =
        ShopJournal(tables = { tables }, settings = { state.settings }, storage = { storage }, clock = { ++now })

    private fun lines() = storage.journal.lines().filter { it.isNotEmpty() }.map { JSONObject(it) }

    @Test fun aSaveAppendsOnlyTheRecordsThatChanged() {
        journal.markAllWritten()
        state.items += Item(id = "a", name = "Soap")
        state.items += Item(id = "b", name = "Oil")
        journal.save()
        assertEquals(listOf("put", "put"), lines().map { it.getString("op") })
        state.items[0] = state.items[0].copy(name = "Soap 2")
        journal.save()
        assertEquals("one more line for the one changed item", 3, lines().size)
        assertEquals("a", lines().last().getJSONObject("v").getString("id"))
        journal.save()
        assertEquals("nothing changed: nothing written", 3, lines().size)
    }

    @Test fun aRemovedRecordIsJournalledAsADeleteWithATombstone() {
        journal.markAllWritten()
        state.items += Item(id = "a", name = "Soap")
        journal.save()
        state.items.clear()
        journal.save()
        assertEquals("del", lines().last().getString("op"))
        assertTrue("items/a" in journal.tombs)
    }

    @Test fun aSettingsChangeIsJournalled() {
        journal.markAllWritten()
        state.settings = state.settings.copy(currency = "Rs ")
        journal.save()
        assertEquals("settings", lines().single().getString("op"))
    }

    @Test fun afterARestoreTheWholeSnapshotIsWrittenAndReadsBack() {
        journal.markAllWritten()
        state.items += Item(id = "a", name = "Soap")
        journal.compactNext()
        journal.save()
        assertNotNull(storage.snapshot)
        assertTrue("the journal starts again", storage.journal.isEmpty())
        val back = ShopFileReader.read(storage, tables)!!
        assertEquals(listOf("Soap"), back.tables.getValue("items").map { (it as Item).name })
        assertTrue("stamps are kept in the snapshot", back.stamps.containsKey("items/a"))
    }
}
