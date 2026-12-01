package com.stockbook.app

import com.stockbook.app.data.Audit
import com.stockbook.app.data.Item
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.PriceList
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.repo.PartyRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.ActivityEvent
import com.stockbook.app.ui.ActivityViewModel
import com.stockbook.app.ui.LabelsEvent
import com.stockbook.app.ui.LabelsViewModel
import com.stockbook.app.ui.PriceListsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The Tools screens' ViewModels (labels, price lists, activity) with a plain ShopState: no testShop, no Robolectric. */
class ToolsViewModelsTest {
    private val shop = ShopState()
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1")
        items += Item(id = "a", storeId = "s1", name = "Soap", barcode = "111", openingStock = 3.0)
        items += Item(id = "b", storeId = "s1", name = "Oil", openingStock = 0.0)
        parties += Party(id = "p1", name = "Hotel Sun", priceListId = "pl1")
    }
    private var rev = 0
    private var role = Role.OWNER
    private val refuse: (
        Boolean,
        String,
    ) -> SaveResult.Denied? = { ok, _ -> if (ok) null else SaveResult.Denied("role") }
    private val queries = ShopQueries(shop, revision = { rev })
    private val items =
        ItemRepository(w, { AccessPolicy(role) }, refuse, { File("x.jpg") }, { SaveResult.Denied(it) }, { rev++ })
    private val parties = PartyRepository(w, { AccessPolicy(role) }, refuse, { _, _ -> }, {}, { rev++ })

    @Test fun labelsCountCopiesAndGiveMissingBarcodes() {
        val vm = LabelsViewModel(queries, items)
        vm.onEvent(LabelsEvent.OnePerPiece)
        assertEquals("3 for Soap (3 in stock) and 1 for Oil (none in stock)", 4, vm.state.total)
        vm.onEvent(LabelsEvent.SetCopies("a", -2))
        assertEquals("never below zero", 0, vm.state.rows.single { it.item.id == "a" }.copies)
        val print = vm.labelsToPrint()
        assertEquals(listOf("Oil"), print.map { it.first.name })
        assertTrue("Oil gets a barcode", print.single().first.barcode.isNotBlank())
        vm.onEvent(LabelsEvent.Clear)
        assertTrue(vm.labelsToPrint().isEmpty())
    }

    @Test fun labelsSearchByNameOrBarcode() {
        val vm = LabelsViewModel(queries, items)
        vm.onEvent(LabelsEvent.Search("111"))
        assertEquals(listOf("Soap"), vm.state.rows.map { it.item.name })
    }

    @Test fun priceListsCountTheirPartiesAndDropEmptyPrices() {
        val vm = PriceListsViewModel(queries, parties)
        val pl = vm.create("Hotels").copy(id = "pl1")
        parties.savePriceList(pl)
        vm.save(pl, mapOf("a" to 40.0, "b" to 0.0))
        val row = vm.rows.single { it.list.id == "pl1" }
        assertEquals(1, row.parties)
        assertEquals(mapOf("a" to 40.0), row.list.prices)
        assertEquals(listOf("Oil", "Soap"), vm.editorItems("").map { it.name })
    }

    @Test fun priceListPicksItsCustomersAndAddsNewOnes() {
        w.parties += Party(id = "p2", name = "Anand Store", phone = "98765")
        w.parties += Party(id = "p3", name = "Bharat Traders", type = PartyType.SUPPLIER)
        val vm = PriceListsViewModel(queries, parties)
        val pl = PriceList(id = "pl2", name = "Retailers")
        parties.savePriceList(pl)
        assertEquals("customers only, A to Z", listOf("Anand Store", "Hotel Sun"), vm.customers("").map { it.name })
        assertEquals(listOf("Anand Store"), vm.customers("987").map { it.name })

        // Hotel Sun moves over from Hotels; Anand Store joins.
        vm.save(pl, emptyMap(), setOf("p1", "p2"))
        assertEquals(setOf("p1", "p2"), vm.members("pl2"))
        assertEquals("Retailers", vm.listName(parties.all.single { it.id == "p1" }.priceListId))

        // Unticked goes back to normal prices; a new customer is added straight onto the list.
        vm.save(pl, emptyMap(), setOf("p2"))
        assertEquals(null, parties.all.single { it.id == "p1" }.priceListId)
        val added = vm.addCustomer("Chetan Kirana", "", "pl2")
        assertEquals(setOf("p2", added.id), vm.members("pl2"))
    }

    @Test fun activitySearchesAndOnlyOwnersAndAdminsMayRestore() {
        w.audits += Audit(id = "x1", action = "add", entryId = "e1", summary = "S-1 added", by = "Owner")
        w.audits += Audit(id = "x2", action = "edit", entryId = "e2", summary = "P-4 changed", by = "Ravi")
        val audit = AuditRepository(w, { AccessPolicy(role) }, refuse, { "Owner" }, { 1 }, { rev++ })
        val vm = ActivityViewModel(queries, audit) { AccessPolicy(role) }
        vm.onEvent(ActivityEvent.Search("ravi"))
        assertEquals(listOf("x2"), vm.state.activity.map { it.id })
        assertTrue(vm.state.canRestore)
        assertFalse("no bill e1 in the shop", vm.billExists("e1"))
        role = Role.VIEWER
        assertFalse(vm.state.canRestore)
        vm.onEvent(ActivityEvent.SelectTab(1))
        assertEquals(1, vm.state.tab)
    }
}
