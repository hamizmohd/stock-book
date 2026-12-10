package com.stockbook.app

import com.stockbook.app.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A party's bill shows what they owed before it and the total due after it. */
class BillBalanceTest {
    private lateinit var soap: Item
    private val day = 86_400_000L
    private val start = 1_764_000_000_000L

    @Before fun shop() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.session.user = null
        soap = Item(storeId = testShop.storeId, name = "Soap", openingStock = 100.0, salePrice = 100.0)
        testShop.saveItem(soap)
    }

    private fun bill(party: Party, type: EntryType, paid: Double, date: Long): Entry {
        val e = Entry(
            type = type,
            storeId = testShop.storeId,
            partyId = party.id,
            date = date,
            lines = listOf(EntryLine(soap.id, soap.name, 1.0, 100.0, 0.0, "PCS")),
            paid = Paise.of(paid),
        )
        testShop.saveEntry(e)
        return testShop.entries.first { it.id == e.id }
    }

    /** Previous balance and total due, as on the bill's date. */
    private fun balance(e: Entry) = testShop.queries.billBalance(e)?.let { it.before to it.total }

    private fun pay(party: Party, amount: Double, date: Long) = testShop.saveEntry(
        Entry(
            type = EntryType.PAYMENT_IN, storeId = testShop.storeId, partyId = party.id, date = date,
            paid = Paise.of(amount),
        ),
    )

    @Test fun aSaleShowsTheOldDueAndTheTotal() {
        val ravi = Party(name = "Ravi", openingBalance = Paise.of(500.0)).also { testShop.saveParty(it) }
        val first = bill(ravi, EntryType.SALE, paid = 0.0, date = start)
        assertEquals(500.0 to 600.0, balance(first))
        val second = bill(ravi, EntryType.SALE, paid = 50.0, date = start + day)
        assertEquals("the earlier bill counts", 600.0 to 650.0, balance(second))
        assertEquals("a later bill doesn't change an older one", 500.0 to 600.0, balance(first))
    }

    @Test fun nothingOwedBeforeShowsNothingExtra() {
        val new = Party(name = "New customer").also { testShop.saveParty(it) }
        assertNull(balance(bill(new, EntryType.SALE, paid = 0.0, date = start)))
    }

    @Test fun aPurchaseShowsWhatTheShopOwesAndAnAdvanceShowsBelowZero() {
        val supplier = Party(name = "Supplier", type = PartyType.SUPPLIER, openingBalance = Paise.of(-300.0))
        testShop.saveParty(supplier)
        assertEquals(300.0 to 400.0, balance(bill(supplier, EntryType.PURCHASE, 0.0, start)))
        val ahead = Party(name = "Paid ahead", openingBalance = Paise.of(-200.0)).also { testShop.saveParty(it) }
        assertEquals(-200.0 to -100.0, balance(bill(ahead, EntryType.SALE, 0.0, start)))
        assertEquals("Advance ₹100.00", com.stockbook.app.util.dueText(-100.0, english = true))
    }

    @Test fun aBillPaidLaterShowsWhatWasPaidAndTodaysBalance() {
        val ravi = Party(name = "Ravi", openingBalance = Paise.of(500.0)).also { testShop.saveParty(it) }
        val sale = bill(ravi, EntryType.SALE, paid = 0.0, date = start)
        val asMade = testShop.queries.billBalance(sale)!!
        assertEquals(600.0, asMade.now, 0.0)
        assertFalse("nothing happened since", asMade.changed)
        assertEquals(0.0, testShop.queries.paidLater(sale), 0.0)

        pay(ravi, 560.0, start + day)
        val after = testShop.queries.billBalance(sale)!!
        assertEquals("the bill still says what was due on its day", 500.0 to 600.0, after.before to after.total)
        assertEquals(40.0, after.now, 0.0)
        assertTrue(after.changed)
        val later = testShop.queries.paidLater(sale)
        assertEquals("paid later plus still due is what the bill left due", 100.0, later + stillDue(ravi, sale), 1e-9)
        assertTrue(later > 0.0)
    }

    private fun stillDue(p: Party, e: Entry) =
        testShop.queries.outstandingBills(p).firstOrNull { it.first.id == e.id }?.second ?: 0.0

    @Test fun aBillWithoutAPartyHasNothingPaidLater() {
        val e = Entry(
            type = EntryType.SALE, storeId = testShop.storeId,
            lines = listOf(EntryLine(soap.id, soap.name, 1.0, 100.0, 0.0, "PCS")), paid = Paise.of(100.0),
        )
        testShop.saveEntry(e)
        assertEquals(0.0, testShop.queries.paidLater(testShop.entries.first { it.id == e.id }), 0.0)
    }

    @Test fun theSettingTurnsItOff() {
        val ravi = Party(name = "Ravi", openingBalance = Paise.of(500.0)).also { testShop.saveParty(it) }
        val e = bill(ravi, EntryType.SALE, paid = 0.0, date = start)
        testShop.updateSettings { it.copy(showBalanceOnBill = false) }
        assertNull(balance(e))
    }
}
