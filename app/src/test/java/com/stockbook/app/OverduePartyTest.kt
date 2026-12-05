package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.ui.overduePartyRows
import com.stockbook.app.ui.validReminderPhone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverduePartyTest {
    private val day = 86_400_000L
    private val now = 2_000_000_000_000L

    @Test fun groupsOnlyUnpaidPastDueCustomerBills() {
        val state = ShopState()
        val w = state.writer()
        val a = Party(id = "a", name = "A Grocery")
        val b = Party(id = "b", name = "B Grocery")
        val supplier = Party(id = "c", name = "C Supplier", type = PartyType.SUPPLIER)
        w.stores += Store(id = "main", name = "Main")
        w.parties.addAll(listOf(a, b, supplier))
        fun bill(id: String, party: Party, amount: Double, due: Long, type: EntryType = EntryType.SALE) = Entry(
            id = id, type = type, storeId = "main", partyId = party.id, date = due - day,
            dueDate = due, lines = listOf(EntryLine(id, id, 1.0, amount, 0.0, "PCS")),
        )
        w.entries += bill("a-old", a, 100.0, now - 3 * day)
        w.entries += bill("a-new", a, 50.0, now + 3 * day)
        w.entries += bill("b-old", b, 20.0, now - day)
        w.entries += bill("c-old", supplier, 500.0, now - day, EntryType.PURCHASE)
        w.entries += Entry(
            id = "a-paid", type = EntryType.PAYMENT_IN, storeId = "main", partyId = a.id,
            date = now, paid = Paise.of(30.0),
        )

        val rows = overduePartyRows(ShopQueries(state, revision = { 0 }), now)
        assertEquals(listOf("a", "b"), rows.map { it.party.id })
        assertEquals(listOf(Paise.of(70.0), Paise.of(20.0)), rows.map { it.amount })
        assertEquals(listOf(1, 1), rows.map { it.bills })
    }

    @Test fun reminderHistorySurvivesJsonAndPhoneNeedsEnoughDigits() {
        val original = Party(id = "a", name = "A", lastReminderOpenedAt = now)
        assertEquals(now, Party.from(original.toJson()).lastReminderOpenedAt)
        assertEquals(0L, Party.from(Party(id = "old", name = "Old").toJson()).lastReminderOpenedAt)
        assertTrue(validReminderPhone("98765 43210"))
        assertTrue(validReminderPhone("+91 98765 43210"))
        assertFalse(validReminderPhone("1234"))
        assertFalse(validReminderPhone("call 9876543210"))
        assertFalse(validReminderPhone("1234567890123456"))
    }
}
