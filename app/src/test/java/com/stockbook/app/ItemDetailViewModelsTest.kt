package com.stockbook.app

import com.stockbook.app.data.BomLine
import com.stockbook.app.data.Category
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.CategoriesViewModel
import com.stockbook.app.ui.CopyItemsViewModel
import com.stockbook.app.ui.ItemDetailViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The item page, Categories and Copy Items ViewModels with a plain ShopState: no testShop, no Robolectric. */
class ItemDetailViewModelsTest {
    private val shop = ShopState()
    private var rev = 0
    private var role = Role.OWNER
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        stores += Store(id = "s2", name = "Godown")
        settings = settings.copy(currentStoreId = "s1")
        items += Item(id = "flour", storeId = "s1", name = "Flour", openingStock = 10.0, purchasePrice = 40.0)
        items += Item(id = "bread", storeId = "s1", name = "Bread", bom = listOf(BomLine("flour", 0.5)))
        items += Item(id = "rice", storeId = "s2", name = "Rice")
        items += Item(id = "flour2", storeId = "s2", name = "flour")
        entries += Entry(
            id = "sale",
            type = EntryType.SALE,
            number = 1,
            date = 5,
            storeId = "s1",
            lines = listOf(EntryLine("flour", "Flour", 2.0, 50.0, 0.0, "KG")),
        )
    }
    private val policy = { AccessPolicy(role) }
    private val refuse: (
        Boolean,
        String,
    ) -> SaveResult.Denied? = { ok, _ -> if (ok) null else SaveResult.Denied("role") }
    private val queries = ShopQueries(shop, revision = { rev })
    private val items = ItemRepository(w, policy, refuse, { File("x.jpg") }, { SaveResult.Denied(it) }, { rev++ })
    private val audit = AuditRepository(w, policy, refuse, { "Owner" }, { 1 }, { rev++ })
    private val entries = EntryRepository(
        w,
        policy = policy,
        refuse = refuse,
        deny = { SaveResult.Denied(it) },
        audit = audit,
        avgCost = { queries.avgCostMap() },
        describe = object : EntryRepository.Describe {
            override fun added(e: Entry) = "added"

            override fun changed(old: Entry, new: Entry) = "changed"

            override fun deleted(e: Entry) = "deleted"
        },
        save = { rev++ },
    )

    @Test fun theItemPageShowsStockCostAndHistory() {
        val vm = ItemDetailViewModel(queries, entries, policy, "flour")
        assertEquals("Flour", vm.item?.name)
        assertEquals(8.0, vm.stock(), 1e-9)
        assertEquals(40.0, vm.averageCost(), 1e-9)
        assertEquals(listOf("sale"), vm.history().map { it.id })
        assertTrue(vm.canCreateAny)
        assertNull(ItemDetailViewModel(queries, entries, policy, "gone").item)
    }

    @Test fun makingBreadUsesUpFlour() {
        val vm = ItemDetailViewModel(queries, entries, policy, "bread")
        val made = vm.produce(4.0)
        assertEquals(EntryType.STOCK_IN, made?.type)
        rev++
        assertEquals(4.0, queries.stockOf("bread"), 1e-9)
        assertEquals("8 - 4 x 0.5", 6.0, queries.stockOf("flour"), 1e-9)
    }

    @Test fun categoriesAddRenameAssignAndDelete() {
        val vm = CategoriesViewModel(queries, items)
        vm.add("Bakery")
        val c = vm.categories.single()
        vm.rename(c, "Baked")
        assertEquals("Baked", vm.categories.single().name)
        val bread = shop.items.single { it.id == "bread" }
        vm.setCategory(bread, vm.categories.single(), want = true)
        assertEquals(c.id, shop.items.single { it.id == "bread" }.categoryId)
        vm.setCategory(shop.items.single { it.id == "bread" }, vm.categories.single(), want = false)
        assertNull(shop.items.single { it.id == "bread" }.categoryId)
        vm.delete(Category(id = c.id, name = "Baked"))
        assertTrue(vm.categories.isEmpty())
    }

    @Test fun copyingFromTheGodownSkipsNamesAlreadyHere() {
        val vm = CopyItemsViewModel(queries, items)
        assertEquals(listOf("s2"), vm.sources.map { it.id })
        assertEquals(listOf("flour", "Rice"), vm.itemsIn("s2").map { it.name })
        assertTrue("flour" in vm.namesHere())
        assertEquals(1, vm.copy(listOf("rice")))
        assertTrue(shop.items.any { it.storeId == "s1" && it.name == "Rice" })
        role = Role.VIEWER
        assertFalse(ItemDetailViewModel(queries, entries, policy, "flour").canCreateAny)
    }
}
