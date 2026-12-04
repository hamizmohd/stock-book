package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.Role
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.PartyDetailViewModel
import com.stockbook.app.ui.rowDueAmount
import com.stockbook.app.util.Books
import com.stockbook.app.util.ThermalPrinter
import com.stockbook.app.util.buildReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OldDueAccountingTest {
    private val day = 86_400_000L
    private val now = 1_700_000_000_000L

    @Test fun oldBillsAppearInAgeingAndStatementWithoutCreatingSalesOrCash() {
        val state = ShopState()
        val writer = state.writer()
        writer.stores += Store(id = "main", name = "Main")
        writer.settings = writer.settings.copy(currentStoreId = "main")
        val party = Party(id = "ravi", name = "Ravi", openingBalance = Paise.of(1_500.0))
        writer.parties += party
        writer.entries += Entry(
            type = EntryType.OLD_RECEIVABLE, storeId = "main", partyId = party.id,
            oldBillRef = "OLD-1", oldDueAmount = Paise.of(1_000.0), openingApplied = Paise.of(1_000.0),
            date = now - 90 * day, dueDate = now - 60 * day,
        )
        writer.entries += Entry(
            type = EntryType.OLD_RECEIVABLE, storeId = "main", partyId = party.id,
            oldBillRef = "OLD-2", oldDueAmount = Paise.of(500.0), openingApplied = Paise.of(500.0),
            date = now - 70 * day, dueDate = now - 40 * day,
        )
        writer.entries += Entry(
            type = EntryType.PAYMENT_IN, storeId = "main", partyId = party.id,
            date = now - day, paid = Paise.of(300.0),
        )
        val shop = ShopQueries(state, revision = { 0 }, wallClock = { now })
        val page = PartyDetailViewModel(shop, { AccessPolicy(Role.OWNER) }, party.id)
        assertEquals(1_200.0, page.state!!.balance, 0.001)
        assertEquals(listOf("OLD-1", "OLD-2"), page.state!!.overdue.map { it.first.numberStr })
        assertEquals(listOf(700.0, 500.0), page.state!!.overdue.map { it.second })
        assertEquals(700.0, page.state!!.outstanding[writer.entries[0].id]!!, 0.001)
        assertEquals(700.0, rowDueAmount(shop, writer.entries[0], null), 0.001)
        val statement = page.statement()!!
        assertEquals("OLD-1", statement.rows[1][1])
        assertEquals("OLD-2", statement.rows[2][1])
        assertTrue(statement.rows.last().last().contains("1,200"))
        assertEquals("1,200.00", statement.footer!!.last())
        val overdue = buildReport(shop, "overdue", 0L..now, "All")
        assertEquals(listOf("OLD-1", "OLD-2"), overdue.rows.map { it[1] })
        assertEquals(0.0, Books.profitAndLoss(shop).sales, 0.001)
        assertEquals(0.0, Books.trialBalance(shop).sumOf { it.amount }, 0.001)
        assertEquals(1_200.0, Books.trialBalance(shop).single { it.ledger == "Ravi" }.amount, 0.001)
        val receipt = String(ThermalPrinter.receipt(shop, writer.entries.first()), Charsets.US_ASCII)
        assertTrue(receipt.contains("Original unpaid"))
        assertTrue(receipt.contains("Still due"))
        assertTrue(!receipt.contains("Items: 0"))
    }
}
