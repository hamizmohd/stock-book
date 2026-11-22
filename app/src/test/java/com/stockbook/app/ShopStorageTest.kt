package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.storage.MemoryShopStorage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Db reads and writes only through ShopStorage: the same shop round-trips through memory as through files. */
class ShopStorageTest {
    @Test fun aShopRoundTripsThroughMemoryStorage() {
        val mem = MemoryShopStorage()
        Db.reopen(mem)
        Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        val rice = Item(storeId = Db.storeId, name = "Rice", openingStock = 10.0, salePrice = 52.5)
        Db.saveItem(rice)
        assertNotNull("restore writes a snapshot", mem.snapshot)
        val ravi = Party(name = "Ravi").also { Db.saveParty(it) }
        Db.saveEntry(
            Entry(
                type = EntryType.SALE,
                storeId = Db.storeId,
                partyId = ravi.id,
                lines = listOf(EntryLine(rice.id, "Rice", 2.0, 52.5, 0.0, "KG")),
                paid = Paise.of(5.0),
            ),
        )
        assertTrue("later changes go to the journal", mem.journalLineCount() >= 2)

        Db.reopen(mem)
        assertEquals(8.0, Db.stockOf(rice.id), 1e-9)
        assertEquals(100.0, Db.partyBalance(Db.party(ravi.id)!!), 1e-9)
        assertEquals(1, Db.entries.size)
    }

    @Test fun aTornLastJournalLineIsSkipped() {
        val mem = MemoryShopStorage()
        Db.reopen(mem)
        Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        Db.saveItem(Item(storeId = Db.storeId, name = "Dal"))
        mem.journal.append("{\"op\":\"put\",\"t\":\"items\",\"v\":{\"id\":\"half") // power cut mid-line
        Db.reopen(mem)
        assertEquals(listOf("Dal"), Db.items.map { it.name })
    }
}
