package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.Totals
import org.junit.Assert.*
import org.junit.Test

/** The running totals as pure functions over small hand-made lists: no testShop, no files. */
class TotalsTest {
    private val rice = Item(id = "rice", name = "Rice", openingStock = 10.0, purchasePrice = 40.0, unit = "KG")
    private val phone = Item(id = "phone", name = "Phone", trackSerial = true)
    private val milk = Item(id = "milk", name = "Milk", trackBatch = true)
    private val ravi = Party(id = "ravi", name = "Ravi", openingBalance = Paise.of(100.0))

    private fun line(i: Item, qty: Double, price: Double, batch: String = "", expiry: Long = 0, serials: String = "") =
        EntryLine(i.id, i.name, qty, price, 0.0, i.unit, batch = batch, expiry = expiry, serials = serials)

    private val entries = listOf(
        Entry(type = EntryType.PURCHASE, date = 1, lines = listOf(line(rice, 10.0, 46.0)), accountId = CASH_ACCOUNT),
        Entry(
            type = EntryType.SALE,
            date = 2,
            partyId = "ravi",
            lines = listOf(line(rice, 4.0, 50.0)),
            paid = Paise.of(50.0),
            accountId = CASH_ACCOUNT,
        ),
        Entry(type = EntryType.PURCHASE, date = 3, lines = listOf(line(phone, 2.0, 9000.0, serials = "A1, B2"))),
        Entry(type = EntryType.SALE, date = 4, lines = listOf(line(phone, 1.0, 9900.0, serials = "A1"))),
        Entry(type = EntryType.PURCHASE, date = 5, lines = listOf(line(milk, 5.0, 30.0, "M1", expiry = 900))),
        Entry(type = EntryType.PURCHASE, date = 6, lines = listOf(line(milk, 3.0, 30.0, "M2", expiry = 500))),
        Entry(
            type = EntryType.CONTRA,
            date = 7,
            paid = Paise.of(20.0),
            accountId = CASH_ACCOUNT,
            toAccountId = BANK_ACCOUNT,
        ),
    )

    @Test fun stockIsOpeningPlusMovements() {
        val s = Totals.stock(listOf(rice, phone, milk), entries)
        assertEquals(16.0, s.getValue("rice"), 1e-9)
        assertEquals(1.0, s.getValue("phone"), 1e-9)
        assertEquals(8.0, s.getValue("milk"), 1e-9)
    }

    @Test fun averageCostWeighsOpeningStockAndPurchases() {
        // 10 kg at 40 + 10 kg at 46 = 860 for 20 kg
        assertEquals(43.0, Totals.averageCost(listOf(rice), entries).getValue("rice"), 1e-9)
    }

    @Test fun batchesComeEarliestExpiryFirst() {
        val b = Totals.batches(listOf(milk), entries).getValue("milk")
        assertEquals(listOf("M2", "M1"), b.map { it.name })
        assertEquals(listOf(3.0, 5.0), b.map { it.qty })
    }

    @Test fun serialsLeaveStockWhenSold() {
        assertEquals(setOf("B2"), Totals.serials(entries).getValue("phone"))
    }

    @Test fun partyAndAccountBalancesAreExact() {
        // 100 opening + 200 billed - 50 paid
        assertEquals(250.0, Totals.partyBalances(listOf(ravi), entries).getValue("ravi"), 0.0)
        val cash = Account(id = CASH_ACCOUNT, name = "Cash", type = AccountType.CASH, openingBalance = Paise.of(1000.0))
        val bank = Account(id = BANK_ACCOUNT, name = "Bank", type = AccountType.BANK)
        val a = Totals.accountBalances(listOf(cash, bank), entries)
        // cash: 1000 opening + 50 from the sale - 20 moved to the bank (the purchases were not paid)
        assertEquals(1000.0 + 50.0 - 20.0, a.getValue(CASH_ACCOUNT), 0.0)
        assertEquals(20.0, a.getValue(BANK_ACCOUNT), 0.0)
        val tenths = List(10_000) { Entry(type = EntryType.PAYMENT_IN, partyId = "ravi", paid = Paise.of(0.10)) }
        assertEquals(-900.0, Totals.partyBalances(listOf(ravi), tenths).getValue("ravi"), 0.0)
    }

    @Test fun pointsAreEarnedOnSalesAndTakenBackOnReturns() {
        val sale = Entry(type = EntryType.SALE, partyId = "ravi", lines = listOf(line(rice, 10.0, 50.0)))
        val ret = Entry(type = EntryType.SALES_RETURN, partyId = "ravi", lines = listOf(line(rice, 2.0, 50.0)))
        val used = Entry(type = EntryType.SALE, partyId = "ravi", pointsUsed = 1.0)
        assertEquals(5.0 - 1.0 - 1.0, Totals.points(listOf(sale, ret, used), 1.0).getValue("ravi"), 1e-9)
    }
}
