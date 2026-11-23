package com.stockbook.app

import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.ui.AccountsEvent
import com.stockbook.app.ui.AccountsViewModel
import com.stockbook.app.util.Books
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AccountsViewModel with a plain ShopState: no testShop, no Robolectric. */
class AccountsViewModelTest {
    private val shop = ShopState()
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1", businessName = "Chai Corner")
        parties += Party(id = "p1", name = "Ravi", openingBalance = Paise.of(500.0))
    }
    private var rev = 0
    private val vm = AccountsViewModel(ShopQueries(shop, revision = { rev }, wallClock = { 0L }))

    @Test fun theBooksBalanceAndShowTheOpeningBalance() {
        val s = vm.state
        assertEquals("Chai Corner", s.businessName)
        assertEquals(500.0, s.trialBalance.single { it.ledger == "Ravi" }.amount, 1e-9)
        assertEquals(-500.0, s.trialBalance.single { it.ledger == Books.CAPITAL }.amount, 1e-9)
        assertEquals(s.sheet.totalAssets, s.sheet.totalLiabilities, 1e-9)
    }

    @Test fun tabsChooseWhichReportIsExported() {
        assertEquals("Balance Sheet", vm.report()!!.title)
        vm.onEvent(AccountsEvent.SelectTab(1))
        assertEquals("Profit & Loss", vm.report()!!.title)
        vm.onEvent(AccountsEvent.SelectTab(2))
        assertEquals("Trial Balance", vm.report()!!.title)
        vm.onEvent(AccountsEvent.SelectTab(3))
        assertFalse("the ledgers tab has no single report", vm.state.canExport)
        assertNull(vm.report())
    }

    @Test fun openingALedgerShowsItsPostingsAndClosingHidesThem() {
        vm.onEvent(AccountsEvent.OpenLedger("Ravi"))
        assertEquals("Ravi", vm.state.ledger)
        assertEquals(500.0, vm.state.ledgerRows.single().second, 1e-9)
        assertEquals("Ledger: Ravi", vm.ledgerReport()!!.title)
        vm.onEvent(AccountsEvent.CloseLedger)
        assertNull(vm.state.ledger)
        assertTrue(vm.state.ledgerRows.isEmpty())
    }

    @Test fun theBooksFollowANewRecord() {
        w.parties += Party(id = "p2", name = "Sita", openingBalance = Paise.of(-200.0))
        rev++
        assertEquals(-200.0, vm.state.trialBalance.single { it.ledger == "Sita" }.amount, 1e-9)
    }
}
