package com.stockbook.app

import com.stockbook.app.data.Item
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.repo.StoreRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.BusinessEvent
import com.stockbook.app.ui.BusinessViewModel
import com.stockbook.app.ui.StoresEvent
import com.stockbook.app.ui.StoresViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** BusinessViewModel and StoresViewModel with a plain ShopState: no testShop, no Robolectric. */
class BusinessViewModelTest {
    private val shop = ShopState()
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        stores += Store(id = "s2", name = "Godown")
        settings = settings.copy(currentStoreId = "s1", businessName = "Old name")
        items += Item(id = "i1", storeId = "s2", name = "Rice", openingStock = 40.0)
    }
    private var rev = 0
    private var saves = 0
    private var role = Role.OWNER
    private val settings = SettingsRepository(w) {
        saves++
        rev++
    }
    private val stores = StoreRepository(
        w,
        policy = { AccessPolicy(role) },
        refuse = { ok, _ -> if (ok) null else SaveResult.Denied("role") },
        deny = { SaveResult.Denied(it) },
        afterDelete = { rev++ },
        save = { rev++ },
    )
    private val queries = ShopQueries(shop, revision = { rev })

    @Test fun theFormStartsFromTheSettingsAndSavesTidied() {
        val vm = BusinessViewModel(settings)
        assertEquals("Old name", vm.form.name)
        vm.onEvent(BusinessEvent.Edit { it.copy(name = "  Chai Corner ", gstin = "27akupd0205a2zr", compRate = "0") })
        assertEquals("nothing is saved while typing", "Old name", shop.settings.businessName)
        vm.onEvent(BusinessEvent.Save)
        assertEquals("Chai Corner", shop.settings.businessName)
        assertEquals("27AKUPD0205A2ZR", shop.settings.gstin)
        assertEquals("Maharashtra", shop.settings.state)
        assertEquals("a rate of 0 falls back to 1%", 1.0, shop.settings.compositionRate, 0.0)
        assertEquals(1, saves)
    }

    @Test fun invalidGstinCannotBeSavedWithOtherBusinessChanges() {
        val vm = BusinessViewModel(settings)
        vm.onEvent(BusinessEvent.Edit { it.copy(name = "Changed", gstin = "27AKUPD0205A2ZS") })
        assertEquals("GSTIN check digit does not match.", vm.gstinProblem)
        assertFalse(vm.save())
        assertEquals("Old name", shop.settings.businessName)
        assertEquals(0, saves)
    }

    @Test fun storesListCountsItemsAndStockAndMarksTheCurrentOne() {
        val vm = StoresViewModel(queries, stores, settings)
        val rows = vm.state.rows
        assertEquals(listOf("Main", "Godown"), rows.map { it.store.name })
        assertTrue(rows[0].current)
        assertEquals(1, rows[1].items)
        assertEquals(40.0, rows[1].stock, 1e-9)
        assertTrue(vm.state.canDelete)
        assertNull(vm.onEvent(StoresEvent.Select("s2")))
        assertTrue(vm.state.rows[1].current)
    }

    @Test fun deletingAStoreTakesItsItemsAndTheLastOneStays() {
        val vm = StoresViewModel(queries, stores, settings)
        assertEquals(SaveResult.Ok, vm.onEvent(StoresEvent.Delete("s2")))
        assertTrue(shop.items.isEmpty())
        assertFalse(vm.state.canDelete)
        assertTrue("the last store can't be deleted", vm.onEvent(StoresEvent.Delete("s1")) is SaveResult.Denied)
    }

    @Test fun staffWhoMayNotDeleteCannotChangeStores() {
        role = Role.VIEWER
        val vm = StoresViewModel(queries, stores, settings)
        assertTrue(vm.onEvent(StoresEvent.Save(Store(name = "New"))) is SaveResult.Denied)
        assertTrue(vm.onEvent(StoresEvent.Delete("s2")) is SaveResult.Denied)
        assertEquals(2, shop.stores.size)
    }
}
