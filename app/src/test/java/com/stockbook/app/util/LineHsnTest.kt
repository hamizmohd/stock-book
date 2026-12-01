package com.stockbook.app.util

import com.stockbook.app.data.*
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.testShop
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * T3 (docs/PLAN_PROGRESS.md): a saved bill never changes. Each line keeps the HSN code it was saved with, so changing
 * the item's code or deleting the item doesn't change the bill's tax summary, e-invoice or e-way bill. Bills saved
 * before get the item's code once when the shop opens.
 */
@RunWith(RobolectricTestRunner::class)
class LineHsnTest {
    private lateinit var soap: Item
    private lateinit var ravi: Party

    @Before fun seed() {
        testShop.reopen(MemoryShopStorage())
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings {
            it.copy(language = "en", pin = "", gstin = "23AAKPR5678M1Z3", pincode = "452010", state = "Madhya Pradesh")
        }
        testShop.session.user = null
        testShop.session.unlocked = true
        soap = Item(storeId = testShop.storeId, name = "Soap", hsn = "3401", salePrice = 100.0, gst = 18.0)
        testShop.saveItem(soap)
        ravi = Party(name = "Ravi", gstin = "23ABCDE1234F1Z5", pincode = "452001", state = "Madhya Pradesh")
        testShop.saveParty(ravi)
    }

    private fun sale(): Entry {
        val e = Entry(
            type = EntryType.SALE,
            storeId = testShop.storeId,
            partyId = ravi.id,
            lines = listOf(EntryLine(soap.id, soap.name, 600.0, 100.0, 18.0, soap.unit)),
            distanceKm = 12,
            vehicleNo = "MP09AB1234",
        )
        assertTrue(testShop.saveEntry(e).ok)
        return testShop.entry(e.id)!!
    }

    @Test fun theLineKeepsItsCode() {
        val bill = sale()
        assertEquals("3401", bill.lines.single().hsn)
        assertEquals(bill.lines.single(), EntryLine.from(bill.lines.single().toJson()))
        assertFalse("no code, nothing written", EntryLine("i", "x", 1.0, 1.0, 0.0, "PCS").toJson().has("hsn"))
    }

    @Test fun changingOrDeletingTheItemDoesNotChangeTheBill() {
        val bill = sale()
        testShop.saveItem(testShop.item(soap.id)!!.copy(hsn = "9999"))
        assertEquals(listOf("3401"), taxRows(testShop.queries, bill).map { it.hsn })
        testShop.deleteItem(soap.id)
        val q = testShop.queries
        assertEquals(listOf("3401"), taxRows(q, bill).map { it.hsn })
        val inv = EInvoice.invoice(q, bill).getJSONArray("ItemList").getJSONObject(0)
        assertEquals("3401", inv.getString("HsnCd"))
        val ewb = EWayBill.bill(q, bill).getJSONArray("itemList").getJSONObject(0)
        assertEquals(3401L, ewb.getLong("hsnCode"))
        assertTrue("the code counts as there", EInvoice.problems(q, bill).none { it.startsWith("HSN") })
    }

    @Test fun olderBillsGetTheCodeOnceWhenTheShopOpens() {
        val bill = sale()
        // As written by an older version: no code on the line.
        val old = bill.copy(lines = bill.lines.map { it.copy(hsn = "") })
        val mem = MemoryShopStorage()
        testShop.reopen(mem)
        testShop.restore(
            JSONObject().put("items", JSONArray().put(soap.toJson())).put("stores", JSONArray())
                .put("parties", JSONArray().put(ravi.toJson())).put("entries", JSONArray().put(old.toJson()))
                .toString(),
        )
        testShop.reopen(mem)
        assertEquals("3401", testShop.entry(bill.id)!!.lines.single().hsn)
    }
}
