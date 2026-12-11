package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.PartyRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.PartiesEvent
import com.stockbook.app.ui.PartiesViewModel
import com.stockbook.app.ui.PartyDetailViewModel
import com.stockbook.app.ui.PartyEditViewModel
import com.stockbook.app.ui.PartySave
import com.stockbook.app.util.buildReport
import com.stockbook.app.util.startOfDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The party screens' ViewModels with a plain ShopState: no testShop, no Robolectric. */
class PartyViewModelsTest {
    private val now = 1_700_000_000_000L
    private val day = 86_400_000L
    private val shop = ShopState()
    private var rev = 0
    private var role = Role.OWNER
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1", businessName = "Chai Corner")
        parties += Party(id = "c", name = "Ravi", phone = "98", openingBalance = Paise.of(100.0))
        parties += Party(id = "v", name = "Mill", type = PartyType.SUPPLIER, openingBalance = Paise.of(-300.0))
        entries += Entry(
            id = "s",
            type = EntryType.SALE,
            number = 1,
            date = now - 10 * day,
            dueDate = now - day,
            storeId = "s1",
            partyId = "c",
            lines = listOf(EntryLine("i1", "Tea", 2.0, 100.0, 0.0, "PCS")),
        )
    }
    private val queries = ShopQueries(shop, revision = { rev }, wallClock = { now })
    private val repo = PartyRepository(
        w,
        { AccessPolicy(role) },
        { ok, _ -> if (ok) null else SaveResult.Denied("role") },
        { _, _ -> },
        {},
        { rev++ },
    )

    @Test fun theListTotalsWhatToReceiveAndPayAndFilters() {
        val vm = PartiesViewModel(queries)
        assertEquals(300.0, vm.state.toReceive, 1e-9)
        assertEquals(300.0, vm.state.toPay, 1e-9)
        vm.onEvent(PartiesEvent.Filter(2))
        assertEquals(listOf("Mill"), vm.state.rows.map { it.first.name })
        vm.onEvent(PartiesEvent.Filter(0))
        vm.onEvent(PartiesEvent.Search("rav"))
        assertEquals(listOf("Ravi"), vm.state.rows.map { it.first.name })
        assertFalse(vm.state.noParties)
    }

    @Test fun listStateIsReusedUntilFiltersOrShopDataChange() {
        val vm = PartiesViewModel(queries)
        val initial = vm.state
        assertTrue(initial === vm.state)

        vm.onEvent(PartiesEvent.Search("rav"))
        val filtered = vm.state
        assertFalse(initial === filtered)
        assertEquals(listOf("Ravi"), filtered.rows.map { it.first.name })

        w.parties[0] = w.parties[0].copy(name = "Ravindra")
        rev++
        val updated = vm.state
        assertFalse(filtered === updated)
        assertEquals(listOf("Ravindra"), updated.rows.map { it.first.name })
    }

    @Test fun savingChecksTheNameAndDuplicates() {
        val vm = PartyEditViewModel(queries, repo, { AccessPolicy(role) }, "")
        assertNull("a new party", vm.existing)
        assertEquals(PartySave.NO_NAME, vm.save(Party(name = "")))
        assertEquals(PartySave.DUPLICATE, vm.save(Party(name = "ravi", phone = "98")))
        assertEquals(PartySave.SAVED, vm.save(Party(name = "Ravi", phone = "99")))
        assertEquals(3, shop.parties.size)
        assertFalse("nothing to delete yet", vm.canDelete)
    }

    @Test fun onlyOwnersAndAdminsDeleteAParty() {
        assertTrue(PartyEditViewModel(queries, repo, { AccessPolicy(role) }, "v").canDelete)
        role = Role.SALES_PURCHASE
        val vm = PartyEditViewModel(queries, repo, { AccessPolicy(role) }, "v")
        assertFalse(vm.canDelete)
        assertFalse(vm.delete())
        assertEquals(2, shop.parties.size)
    }

    @Test fun thePartyPageShowsBalanceOverdueBillsAndTheStatement() {
        val vm = PartyDetailViewModel(queries, { AccessPolicy(role) }, "c")
        val s = vm.state!!
        assertEquals(300.0, s.balance, 1e-9)
        assertEquals(listOf("s"), s.entries.map { it.id })
        assertEquals("the sale is past its due date", listOf("s"), s.overdue.map { it.first.id })
        assertEquals(listOf(EntryType.SALE, EntryType.PAYMENT_IN, EntryType.SALES_RETURN), s.actions)
        val r = vm.statement()!!
        assertEquals("Ravi – Statement", r.title)
        assertEquals("opening balance and the sale", 2, r.rows.size)
        assertTrue(vm.reminderText().contains("Chai Corner"))
        assertNull(PartyDetailViewModel(queries, { AccessPolicy(role) }, "gone").state)
    }

    @Test fun dueTodayIsNotOverdueUntilTheNextCalendarDay() {
        w.entries += Entry(
            id = "today", type = EntryType.SALE, number = 2,
            date = now - day, dueDate = startOfDay(now), storeId = "s1", partyId = "c",
            lines = listOf(EntryLine("i1", "Tea", 1.0, 50.0, 0.0, "PCS")),
        )
        val page = PartyDetailViewModel(queries, { AccessPolicy(role) }, "c")
        assertEquals(listOf("s"), page.state!!.overdue.map { it.first.id })
        val report = buildReport(queries, "overdue", 0L..now, "All")
        assertEquals(1, report.rows.size)
    }
}
