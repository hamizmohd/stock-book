package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ShopQueries on its own: lookups and totals cached per revision. No testShop, no Robolectric. */
class ShopQueriesTest {
    private var rev = 0
    private val shop = ShopState()
    private val state = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1")
    }
    private val q = ShopQueries(shop, revision = { rev }, wallClock = { 42L })

    private fun sale(id: String, item: Item, qty: Double, party: Party? = null) = Entry(
        id = id,
        type = EntryType.SALE,
        storeId = "s1",
        partyId = party?.id,
        lines = listOf(EntryLine(item.id, item.name, qty, 10.0, 0.0, item.unit)),
    )

    @Test fun findsRecordsByIdAndSaysNullForUnknownIds() {
        val soap = Item(id = "i1", storeId = "s1", name = "Soap")
        state.items += soap
        assertEquals(soap, q.item("i1"))
        assertNull(q.item("nope"))
        assertNull(q.item(null))
        assertEquals("Main", q.currentStore.name)
        assertEquals(42L, q.now())
    }

    @Test fun stockIsCachedUntilTheRevisionMoves() {
        val soap = Item(id = "i1", storeId = "s1", name = "Soap", openingStock = 10.0)
        state.items += soap
        assertEquals(10.0, q.stockOf("i1"), 1e-9)
        state.entries += sale("e1", soap, 3.0)
        assertEquals("same revision: the cached value", 10.0, q.stockOf("i1"), 1e-9)
        rev++
        assertEquals(7.0, q.stockOf("i1"), 1e-9)
    }

    @Test fun groupsBillsByPartyAndItem() {
        val soap = Item(id = "i1", storeId = "s1", name = "Soap")
        val ravi = Party(id = "p1", name = "Ravi")
        state.items += soap
        state.parties += ravi
        state.entries += sale("e1", soap, 1.0, ravi)
        state.entries += sale("e2", soap, 2.0)
        rev++
        assertEquals(listOf("e1"), q.partyEntries("p1").map { it.id })
        assertEquals(listOf("e1", "e2"), q.itemEntries("i1").map { it.id })
        assertEquals(2, q.storeEntries().size)
    }

    @Test fun netProfitAddsIncomeAndTakesOffExpensesInWholePaise() {
        val list = listOf(
            Entry(id = "a", type = EntryType.INCOME, paid = Paise.of(0.1)),
            Entry(id = "b", type = EntryType.INCOME, paid = Paise.of(0.2)),
            Entry(id = "c", type = EntryType.EXPENSE, paid = Paise.of(0.3)),
        )
        assertEquals(0.0, q.netProfit(list, emptyMap()), 0.0)
    }
}
