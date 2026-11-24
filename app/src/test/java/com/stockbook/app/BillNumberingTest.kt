package com.stockbook.app

import com.stockbook.app.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Calendar

/** Bills numbered with the owner's prefix and restarting each financial year; old bills keep their numbers. */
class BillNumberingTest {
    private lateinit var soap: Item

    @Before fun shop() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.session.user = null
        soap = Item(storeId = testShop.storeId, name = "Soap", openingStock = 100.0, salePrice = 10.0)
        testShop.saveItem(soap)
    }

    private fun day(y: Int, m: Int, d: Int): Long =
        Calendar.getInstance().apply { set(y, m - 1, d, 12, 0, 0) }.timeInMillis

    private fun bill(type: EntryType = EntryType.SALE, date: Long = day(2026, 11, 24)): Entry {
        val e = Entry(
            type = type,
            storeId = testShop.storeId,
            date = date,
            lines = listOf(EntryLine(soap.id, soap.name, 1.0, 10.0, 0.0, "PCS")),
        )
        testShop.saveEntry(e)
        return testShop.entries.first { it.id == e.id }
    }

    @Test fun byDefaultBillsAreNumberedAsBefore() {
        assertEquals("S-1", bill().numberStr)
        assertEquals("S-2", bill().numberStr)
        assertEquals("P-1", bill(EntryType.PURCHASE).numberStr)
    }

    @Test fun saleBillsTakeTheOwnersPrefixAndOldBillsKeepTheirs() {
        val old = bill()
        testShop.updateSettings { it.copy(salePrefix = "GM/") }
        assertEquals("GM/1", bill().numberStr)
        assertEquals("GM/2", bill().numberStr)
        assertEquals("purchases keep P-", "P-1", bill(EntryType.PURCHASE).numberStr)
        assertEquals("the old bill keeps its number", "S-1", testShop.entries.first { it.id == old.id }.numberStr)
    }

    @Test fun numbersStartAgainEachFinancialYear() {
        testShop.updateSettings { it.copy(salePrefix = "GM/", yearlyNumbers = true) }
        assertEquals("GM/25-26/1", bill(date = day(2026, 3, 30)).numberStr)
        assertEquals("GM/25-26/2", bill(date = day(2026, 3, 31)).numberStr)
        assertEquals("GM/26-27/1", bill(date = day(2026, 4, 1)).numberStr)
        assertEquals("P-26-27/1", bill(EntryType.PURCHASE, day(2026, 4, 2)).numberStr)
        assertEquals("GM/26-27/2", testShop.entriesRepo.nextNumberStr(EntryType.SALE, day(2026, 5, 1)))
        // The bills survive saving and reopening with their series.
        val saved = testShop.toJson().toString()
        testShop.restore(saved)
        assertEquals(
            listOf("GM/25-26/1", "GM/25-26/2", "GM/26-27/1", "P-26-27/1"),
            testShop.entries.sortedBy { it.date }.map { it.numberStr },
        )
    }

    @Test fun twoPhonesUsingTheSameNumberInASeriesAreSortedOut() {
        testShop.updateSettings { it.copy(salePrefix = "GM/") }
        val first = bill()
        // Another phone made "GM/1" too before syncing.
        testShop.restore(
            testShop.toJson().apply {
                val e = first.copy(id = "other", createdAt = first.createdAt + 1_000).toJson()
                getJSONArray("entries").put(e)
            }.toString(),
        )
        testShop.entriesRepo.renumberDuplicates()
        assertEquals(setOf("GM/1", "GM/2"), testShop.entries.map { it.numberStr }.toSet())
        assertEquals(
            "the bill made first keeps its number", "GM/1",
            testShop.entries.first {
                it.id == first.id
            }.numberStr,
        )
    }
}
