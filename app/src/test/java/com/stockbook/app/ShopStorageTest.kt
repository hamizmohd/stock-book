package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.storage.FileShopStorage
import com.stockbook.app.data.storage.MemoryShopStorage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** testShop reads and writes only through ShopStorage: the same shop round-trips through memory as through files. */
class ShopStorageTest {
    @Test fun aShopRoundTripsThroughMemoryStorage() {
        val mem = MemoryShopStorage()
        testShop.reopen(mem)
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        val rice = Item(storeId = testShop.storeId, name = "Rice", openingStock = 10.0, salePrice = 52.5)
        testShop.saveItem(rice)
        assertNotNull("restore writes a snapshot", mem.snapshot)
        val ravi = Party(name = "Ravi").also { testShop.saveParty(it) }
        testShop.saveEntry(
            Entry(
                type = EntryType.SALE,
                storeId = testShop.storeId,
                partyId = ravi.id,
                lines = listOf(EntryLine(rice.id, "Rice", 2.0, 52.5, 0.0, "KG")),
                paid = Paise.of(5.0),
            ),
        )
        assertTrue("later changes go to the journal", mem.journalLineCount() >= 2)

        testShop.reopen(mem)
        assertEquals(8.0, testShop.stockOf(rice.id), 1e-9)
        assertEquals(100.0, testShop.partyBalance(testShop.party(ravi.id)!!), 1e-9)
        assertEquals(1, testShop.entries.size)
    }

    @Test fun aTornLastJournalLineIsSkipped() {
        val mem = MemoryShopStorage()
        testShop.reopen(mem)
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Dal"))
        mem.journal.append("{\"op\":\"put\",\"t\":\"items\",\"v\":{\"id\":\"half") // power cut mid-line
        testShop.reopen(mem)
        assertEquals(listOf("Dal"), testShop.items.map { it.name })
    }

    /** A shop in real files: a snapshot with Rice, then Dal in the journal; the previous snapshot (empty) is kept. */
    private fun shopInFiles(): File {
        val dir = Files.createTempDirectory("stockbook").toFile()
        testShop.reopen(FileShopStorage(dir))
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Rice"))
        testShop.restore(testShop.toJson().toString()) // writes a new snapshot; the first one becomes the .bak
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Dal"))
        testShop.flush()
        assertTrue("previous snapshot kept", File(dir, "stockbook.json.bak").exists())
        return dir
    }

    @Test fun aDamagedSnapshotOpensThePreviousOneAndSaysSo() {
        val dir = shopInFiles()
        File(dir, "stockbook.json").writeText("{ this is not json")
        testShop.reopen(FileShopStorage(dir))
        assertTrue("journal changes are still there", testShop.items.any { it.name == "Dal" })
        assertNotNull("the owner is told", testShop.loadNotice)
        assertTrue(testShop.loadNotice!!.contains("previous copy"))
    }

    @Test fun aPowerCutBetweenTheTwoMovesStillOpensEverything() {
        val dir = shopInFiles()
        // The old snapshot was moved aside and the new one not yet moved in: only the .bak is there.
        val snap = File(dir, "stockbook.json")
        snap.copyTo(File(dir, "stockbook.json.bak"), overwrite = true)
        snap.delete()
        testShop.reopen(FileShopStorage(dir))
        assertEquals(setOf("Rice", "Dal"), testShop.items.map { it.name }.toSet())
        assertNull("nothing was lost, so nothing to report", testShop.loadNotice)
    }

    @Test fun oneDamagedRecordIsSkippedNotTheWholeShop() {
        val dir = shopInFiles()
        File(dir, "stockbook.json").appendText("items\t1\t1\t{\"id\": broken\n")
        testShop.reopen(FileShopStorage(dir))
        assertEquals(setOf("Rice", "Dal"), testShop.items.map { it.name }.toSet())
        assertTrue(testShop.loadNotice!!.startsWith("1 damaged"))
        assertTrue("a copy is kept", dir.listFiles()!!.any { it.name.startsWith("stockbook.json.skipped-") })
    }
}
