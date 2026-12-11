package com.stockbook.app

import com.stockbook.app.data.Audit
import com.stockbook.app.data.BillWarnings
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.Item
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BillWarningsTest {
    private val now = 1_800_000_000_000L
    private val rice = Item(id = "rice", storeId = "s1", name = "Rice", purchasePrice = 12.0, openingStock = 2_000.0)
    private fun line(qty: Double = 10.0, price: Double = 15.0) = EntryLine("rice", "Rice", qty, price, 0.0, "KG")
    private fun sale(qty: Double = 10.0, price: Double = 15.0) = Entry(
        id = "new", storeId = "s1", createdAt = now, date = now, lines = listOf(line(qty, price)),
    )

    private fun shop(old: Entry? = null, savedAt: Long? = null): ShopQueries {
        val state = ShopState()
        state.writer().apply {
            stores += Store(id = "s1", name = "Main")
            settings = settings.copy(currentStoreId = "s1")
            items += rice
            if (old != null) {
                entries += old
                if (savedAt != null) audits += Audit(at = savedAt, action = "add", entryId = old.id)
            }
        }
        return ShopQueries(state, { 0 }, { now })
    }

    @Test fun ordinarySaleHasNoWarningAndStaffCannotLearnCost() {
        assertEquals(emptyList<String>(), BillWarnings.find(shop(), sale(), null, canSeeCost = true))
        assertEquals(emptyList<String>(), BillWarnings.find(shop(), sale(price = 10.0), null, canSeeCost = false))
    }

    @Test fun belowCostAndThousandInsteadOfTenAskBeforeSaving() {
        assertTrue(BillWarnings.find(shop(), sale(price = 10.0), null, canSeeCost = true).single().contains("below"))
        val previous = sale().copy(id = "old", createdAt = now - 86_400_000L)
        assertTrue(
            BillWarnings.find(shop(previous), sale(qty = 1_000.0), null, canSeeCost = true)
                .single().contains("quantity"),
        )
        val existing = sale(price = 10.0).copy(id = "saved")
        assertEquals(emptyList<String>(), BillWarnings.find(shop(existing), existing, existing, true))
        val changedPrice = existing.copy(lines = listOf(line(price = 9.0)))
        assertTrue(BillWarnings.find(shop(existing), changedPrice, existing, true).single().contains("below"))
    }

    @Test fun sameBillWithinMinuteWarnsButOlderBillDoesNot() {
        val recent = sale().copy(id = "old", createdAt = now - 600_000L)
        assertTrue(
            BillWarnings.find(shop(recent, now - 30_000L), sale(), null, true)
                .single().contains("matching bill"),
        )
        assertEquals(
            emptyList<String>(),
            BillWarnings.find(shop(recent, now - 61_000L), sale(), null, true),
        )
    }
}
