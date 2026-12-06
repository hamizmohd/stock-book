package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.Totals
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.rules.AccessPolicy
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Production, outstanding bills and copying items, each on plain lists without testShop. */
class ProductionAndOutstandingTest {
    private val shop = ShopState()
    private val state = shop.writer()
    private val refuse: (
        Boolean,
        String,
    ) -> SaveResult.Denied? = { ok, _ -> if (ok) null else SaveResult.Denied("role") }
    private val policy = { AccessPolicy(Role.OWNER) }
    private lateinit var entries: EntryRepository
    private val audit = AuditRepository(state, policy, refuse, { "Owner" }, { entries.nextIn(it) }, {})
    private val items = ItemRepository(state, policy, refuse, { File("none") }, { SaveResult.Denied(it) }, {})

    init {
        entries = EntryRepository(
            state,
            EntryRepository.Access(policy, refuse, { SaveResult.Denied(it) }),
            audit,
            avgCost = { mapOf("flour" to 30.0, "sugar" to 40.0) },
            describe = object : EntryRepository.Describe {
                override fun added(e: Entry) = "added"

                override fun changed(old: Entry, new: Entry) = "changed"

                override fun deleted(e: Entry) = "deleted"
            },
            save = {},
        )
    }

    @Test fun productionUsesUpRawMaterialsAtAverageCost() {
        state.items += Item(id = "flour", storeId = "main", name = "Flour", unit = "KG")
        state.items += Item(id = "sugar", storeId = "main", name = "Sugar", unit = "KG")
        val cake = Item(
            id = "cake",
            storeId = "main",
            name = "Cake",
            unit = "PCS",
            bom = listOf(BomLine("flour", 0.5), BomLine("sugar", 0.25)),
        )
        val made = entries.produce(cake, 4.0, date = 1_000, remark = "Diwali")!!
        val used = state.entries.first { it.type == EntryType.STOCK_OUT }
        assertEquals(listOf(2.0, 1.0), used.lines.map { it.qty })
        // 2 kg flour at 30 + 1 kg sugar at 40 = 100 for 4 cakes
        assertEquals(25.0, made.lines.single().price, 1e-9)
        assertEquals(used.id, made.linkId)
        assertEquals(made.id, used.linkId)
        assertTrue(used.remark.endsWith("· Diwali"))
        assertEquals("add", audit.all.single().action)
        assertNull("nothing to make it from", entries.produce(cake.copy(bom = emptyList()), 1.0))
    }

    @Test fun outstandingBillsKeepTheNewestOpen() {
        fun bill(id: String, date: Long, due: Double) = Entry(
            id = id,
            type = EntryType.SALE,
            date = date,
            lines = listOf(EntryLine("x", "X", 1.0, due, 0.0, "PCS")),
        )
        val bills = listOf(bill("old", 1, 100.0), bill("mid", 2, 100.0), bill("new", 3, 100.0))
        // 150 still owed: the newest bill is fully open, the middle one half.
        val open = Totals.outstandingBills(150.0, bills)
        assertEquals(listOf("mid" to 50.0, "new" to 100.0), open.map { it.first.id to it.second })
        assertTrue(Totals.outstandingBills(0.0, bills).isEmpty())
    }

    @Test fun copyingItemsSkipsNamesTheStoreAlreadyHas() {
        state.items += Item(id = "a", storeId = "main", name = "Rice", openingStock = 9.0)
        state.items += Item(id = "b", storeId = "main", name = "Dal")
        state.items += Item(id = "c", storeId = "godown", name = "rice")
        assertEquals(1, items.copy(listOf("a", "b"), "godown"))
        val dal = state.items.single { it.storeId == "godown" && it.name == "Dal" }
        assertEquals(0.0, dal.openingStock, 0.0)
        assertNotEquals("b", dal.id)
    }
}
