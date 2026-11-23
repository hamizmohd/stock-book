package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.storage.MemoryShopStorage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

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
}
