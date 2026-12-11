package com.stockbook.app

import com.stockbook.app.data.BillRules
import com.stockbook.app.data.Category
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.ItemDetailViewModel
import com.stockbook.app.ui.ItemEditViewModel
import com.stockbook.app.ui.ItemsEvent
import com.stockbook.app.ui.ItemsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The item screens' ViewModels with a plain ShopState: no testShop, no Robolectric. */
class ItemViewModelsTest {
    private val shop = ShopState()
    private var rev = 0
    private var role = Role.OWNER
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        stores += Store(id = "s2", name = "Godown")
        settings = settings.copy(currentStoreId = "s1")
        categories += Category(id = "c1", name = "Soaps")
        items +=
            Item(
                id = "a",
                storeId = "s1",
                name = "Soap",
                categoryId = "c1",
                openingStock = 2.0,
                lowStock = 5.0,
                purchasePrice = 10.0,
            )
        items +=
            Item(id = "b", storeId = "s1", name = "Oil", barcode = "890", openingStock = 20.0, purchasePrice = 50.0)
        items += Item(id = "x", storeId = "s2", name = "Rice", openingStock = 9.0)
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
        EntryRepository.Access(policy, refuse, { SaveResult.Denied(it) }),
        audit = audit,
        avgCost = { emptyMap() },
        describe = object : EntryRepository.Describe {
            override fun added(e: Entry) = "added"

            override fun changed(old: Entry, new: Entry) = "changed"

            override fun deleted(e: Entry) = "deleted"
        },
        save = { rev++ },
    )

    @Test fun theItemsTabShowsThisStoreWithStockAndValue() {
        val vm = ItemsViewModel(queries, items, policy)
        val s = vm.state
        assertEquals(listOf("Oil", "Soap"), s.rows.map { it.first.name })
        assertEquals(20 * 50.0 + 2 * 10.0, s.listValue, 1e-9)
        assertTrue(s.canCopy)
        assertEquals("Oil", vm.findByBarcode("890")?.name)
        assertNull("other stores' items are not found", vm.findByBarcode("nope"))
    }

    @Test fun listStateIsReusedUntilQueryRoleOrShopChanges() {
        val vm = ItemsViewModel(queries, items, policy)
        val initial = vm.state
        assertSame(initial, vm.state)
        vm.onEvent(ItemsEvent.Search("soap"))
        val filtered = vm.state
        assertFalse(initial === filtered)
        assertEquals(listOf("Soap"), filtered.rows.map { it.first.name })
        role = Role.VIEWER
        val viewer = vm.state
        assertFalse(filtered === viewer)
        assertFalse(viewer.canSeeCost)
        w.items[0] = w.items[0].copy(name = "Soap Bar")
        rev++
        assertEquals(listOf("Soap Bar"), vm.state.rows.map { it.first.name })
    }

    @Test fun archivingHidesNewBillChoicesWithoutChangingOldBills() {
        val old = shop.items.single { it.id == "a" }
        val bill = Entry(
            id = "old-sale",
            type = EntryType.SALE,
            storeId = "s1",
            lines = listOf(EntryLine(old.id, old.name, 1.0, 20.0, 0.0, old.unit)),
            paid = Paise.of(20.0),
        )
        w.entries += bill
        rev++
        val detail = ItemDetailViewModel(queries, entries, policy, old.id, items)
        assertTrue(detail.toggleArchive().ok)
        assertTrue(detail.item!!.archived)
        assertTrue(Item.from(detail.item!!.toJson()).archived)
        assertFalse(Item.from(old.toJson().apply { remove("archived") }).archived)
        assertEquals(bill, shop.entries.single())
        val list = ItemsViewModel(queries, items, policy)
        assertEquals(listOf("Oil"), list.state.rows.map { it.first.name })
        list.onEvent(ItemsEvent.ShowArchived)
        assertEquals(listOf("Soap"), list.state.rows.map { it.first.name })
        assertTrue(
            BillRules.check(queries, shop.settings, bill.copy(id = "new-sale"), null, null) is BillRules.Result.Stop,
        )
        assertSame(BillRules.Result.Ok, BillRules.check(queries, shop.settings, bill, bill, null))
        assertTrue(detail.toggleArchive().ok)
        list.onEvent(ItemsEvent.ShowAll)
        assertEquals(listOf("Oil", "Soap"), list.state.rows.map { it.first.name })
    }

    @Test fun filtersSortAndSearch() {
        val vm = ItemsViewModel(queries, items, policy)
        vm.onEvent(ItemsEvent.ToggleLow)
        assertEquals(listOf("Soap"), vm.state.rows.map { it.first.name })
        vm.onEvent(ItemsEvent.ShowAll)
        vm.onEvent(ItemsEvent.Sort(2))
        assertEquals("stock high to low", listOf("Oil", "Soap"), vm.state.rows.map { it.first.name })
        vm.onEvent(ItemsEvent.Category("c1"))
        assertEquals(listOf("Soap"), vm.state.rows.map { it.first.name })
        vm.onEvent(ItemsEvent.Category("c1"))
        assertEquals("tapping the same category again shows all", 2, vm.state.rows.size)
        vm.onEvent(ItemsEvent.Search("89"))
        assertEquals(listOf("Oil"), vm.state.rows.map { it.first.name })
    }

    @Test fun staffWhoMayNotSeeCostDontGetIt() {
        role = Role.VIEWER
        val s = ItemsViewModel(queries, items, policy).state
        assertFalse(s.canSeeCost)
        assertFalse(s.canManage)
        assertFalse(s.canCopy)
    }

    @Test fun theEditorChecksAndSavesOpeningSerialsAsAStockIn() {
        val vm = ItemEditViewModel(queries, items, entries, policy, "")
        assertNull(vm.existing)
        assertEquals("s1", vm.storeId)
        assertEquals(listOf("Oil", "Soap"), vm.others("new").map { it.name }.sorted())
        val phone =
            Item(
                id = "p",
                storeId = "s1",
                name = "Phone",
                trackSerial = true,
                openingStock = 2.0,
                purchasePrice = 9000.0,
            )
        assertTrue(vm.save(phone).ok)
        vm.recordOpeningSerials(phone, listOf("IMEI1", "IMEI2"))
        assertEquals(0.0, shop.items.single { it.id == "p" }.openingStock, 0.0)
        val stockIn = shop.entries.single()
        assertEquals(EntryType.STOCK_IN, stockIn.type)
        assertEquals("IMEI1, IMEI2", stockIn.lines.single().serials)
        assertEquals(
            "not itself, not Oil (already a material)",
            listOf("Soap"),
            vm.materials("p", listOf("b")).map {
                it.name
            },
        )
    }

    @Test fun onlyOwnersAndAdminsDeleteAnItem() {
        assertTrue(ItemEditViewModel(queries, items, entries, policy, "a").canDelete)
        role = Role.SALES_PURCHASE
        val vm = ItemEditViewModel(queries, items, entries, policy, "a")
        assertFalse(vm.canDelete)
        assertFalse(vm.delete())
        assertTrue(shop.items.any { it.id == "a" })
    }
}
