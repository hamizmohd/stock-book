package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.data.storage.ShopFileReader
import com.stockbook.app.data.storage.ShopJournal
import com.stockbook.app.data.sync.SyncTable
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

    @Test fun backupSnapshotKeepsTheRecordsPresentWhenItWasTaken() {
        state.items += Item(id = "a", name = "Soap")
        val snapshot = journal.snapshotLists()
        state.items[0] = state.items[0].copy(name = "Oil")
        val lines = ArrayList<String>()
        snapshot { lines += it }
        val item = JSONObject(lines.single { it.startsWith("items\t") }.substringAfterLast('\t'))
        assertEquals("Soap", item.getString("name"))
        assertEquals("Oil", state.items.single().name)
    }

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

    @Test fun changingOneItemDoesNotWalkUnchangedBills() {
        state.items += Item(id = "a", name = "Soap")
        repeat(3) { state.entries += Entry(id = "e$it", type = EntryType.SALE, storeId = "s1") }
        var billReads = 0
        val tracked = listOf(
            SyncTable("items", { state.items }, { (it as Item).id }, { (it as Item).toJson() }, { Item.from(it) }),
            SyncTable("entries", { state.entries }, {
                billReads++
                (it as Entry).id
            }, { (it as Entry).toJson() }, { Entry.from(it) }),
        )
        val j = ShopJournal(
            tables = { tracked },
            settings = { state.settings },
            storage = { storage },
            clock = { ++now },
        )
        j.markAllWritten()
        billReads = 0
        state.items[0] = state.items[0].copy(name = "Soap 2")
        j.save()
        assertEquals("unchanged bill table is not scanned", 0, billReads)
        assertEquals("items", lines().single().getString("t"))
    }

    @Test fun aKnownBillEditAppendsOnlyThatBill() {
        state.entries += Entry(id = "e1", type = EntryType.SALE, storeId = "s1")
        state.entries += Entry(id = "e2", type = EntryType.SALE, storeId = "s1")
        journal.markAllWritten()
        val base = state.entries.toList()
        val changed = state.entries[0].copy(number = 7)
        state.entries[0] = changed
        journal.save(base, listOf(changed))
        assertEquals(listOf("e1"), lines().map { it.getJSONObject("v").getString("id") })
        assertTrue(journal.written["entries"]?.get("e1") === changed)
    }

    @Test fun aKnownBillEditDoesNotWalkEveryBill() {
        repeat(100) { state.entries += Entry(id = "e$it", type = EntryType.SALE, storeId = "s1") }
        var billReads = 0
        val tracked = listOf(
            SyncTable("entries", { state.entries }, {
                billReads++
                (it as Entry).id
            }, { (it as Entry).toJson() }, { Entry.from(it) }),
        )
        val j = ShopJournal(
            tables = { tracked },
            settings = { state.settings },
            storage = { storage },
            clock = { ++now },
        )
        j.markAllWritten()
        billReads = 0
        val base = state.entries.toList()
        val changed = state.entries[0].copy(number = 7)
        state.entries[0] = changed
        j.save(base, listOf(changed))
        assertEquals("the journal reads only the changed bill", 0, billReads)
        assertEquals(listOf("e0"), lines().map { it.getJSONObject("v").getString("id") })
    }

    @Test fun aStaleBillHintFallsBackAndSavesEveryChange() {
        state.entries += Entry(id = "e1", type = EntryType.SALE, storeId = "s1")
        state.entries += Entry(id = "e2", type = EntryType.SALE, storeId = "s1")
        journal.markAllWritten()
        state.entries[1] = state.entries[1].copy(number = 8)
        val staleBase = state.entries.toList()
        val changed = state.entries[0].copy(number = 7)
        state.entries[0] = changed
        journal.save(staleBase, listOf(changed))
        assertEquals(setOf("e1", "e2"), lines().map { it.getJSONObject("v").getString("id") }.toSet())
    }

    @Test fun afterARestoreTheWholeSnapshotIsWrittenAndReadsBack() {
        journal.markAllWritten()
        state.items += Item(id = "a", name = "Soap")
        journal.compactNext()
        journal.save()
        assertNotNull(storage.snapshot)
        // The journal starts again, with only the line naming the new snapshot's epoch (T2).
        val left = storage.journal.lines().filter { it.isNotEmpty() }
        assertEquals("the journal starts again", 1, left.size)
        assertEquals("epoch", org.json.JSONObject(left.single()).getString("op"))
        val back = ShopFileReader.read(storage, tables)!!
        assertEquals(listOf("Soap"), back.tables.getValue("items").map { (it as Item).name })
        assertTrue("stamps are kept in the snapshot", back.stamps.containsKey("items/a"))
    }
}
