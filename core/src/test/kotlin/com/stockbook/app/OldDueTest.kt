package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.ledger.Totals
import org.junit.Assert.assertEquals
import org.junit.Test

class OldDueTest {
    @Test fun importedOldBillsReplaceOpeningBalanceWithoutChangingTheTotal() {
        val party = Party(id = "customer", name = "Ravi", openingBalance = Paise.of(1_500.0))
        val older = Entry(
            id = "older", type = EntryType.OLD_RECEIVABLE, partyId = party.id,
            date = 1_000L, dueDate = 2_000L, oldDueAmount = Paise.of(1_000.0),
            openingApplied = Paise.of(1_000.0),
        )
        val newer = Entry(
            id = "newer", type = EntryType.OLD_RECEIVABLE, partyId = party.id,
            date = 3_000L, dueDate = 4_000L, oldDueAmount = Paise.of(500.0),
            openingApplied = Paise.of(500.0),
        )
        val entries = listOf(older, newer)
        assertEquals(1_500.0, Totals.partyBalances(listOf(party), entries)[party.id]!!, 0.0)
        assertEquals(0.0, Totals.balanceBefore(party, older, entries), 0.0)
        assertEquals(listOf(older to 1_000.0, newer to 500.0), Totals.outstandingBills(1_500.0, entries))
        assertEquals(older, Entry.from(older.toJson()))
    }

    @Test fun paymentsSettleOldestBillAndSupplierOldBillsStayPayable() {
        val supplier = Party(
            id = "supplier", name = "Supplier", type = PartyType.SUPPLIER,
            openingBalance = Paise.of(-800.0),
        )
        val old = Entry(
            type = EntryType.OLD_PAYABLE, partyId = supplier.id,
            date = 1_000L, oldDueAmount = Paise.of(800.0), openingApplied = Paise.of(800.0),
        )
        val payment = Entry(
            type = EntryType.PAYMENT_OUT, partyId = supplier.id, date = 2_000L,
            paid = Paise.of(300.0),
        )
        assertEquals(-500.0, Totals.partyBalances(listOf(supplier), listOf(old, payment))[supplier.id]!!, 0.0)
        assertEquals(listOf(old to 500.0), Totals.outstandingBills(-500.0, listOf(old, payment)))
    }
}
