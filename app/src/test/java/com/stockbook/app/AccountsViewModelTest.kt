package com.stockbook.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.ui.AccountsEvent
import com.stockbook.app.ui.AccountsViewModel
import com.stockbook.app.util.Books
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * AccountsViewModel with a plain ShopState: no testShop, no Robolectric. The main thread and the background worker are
 * separate test dispatchers on one clock, so a test can look between the two.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountsViewModelTest {
    private val shop = ShopState()
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1", businessName = "Chai Corner")
        parties += Party(id = "p1", name = "Ravi", openingBalance = Paise.of(500.0))
    }
    private var rev by mutableIntStateOf(0)
    private val clock = TestCoroutineScheduler()
    private val main = StandardTestDispatcher(clock, "main")
    private val queries = ShopQueries(shop, revision = { rev }, wallClock = { 0L })
    private lateinit var vm: AccountsViewModel

    @Before fun start() {
        Dispatchers.setMain(main)
        vm = AccountsViewModel(queries, worker = StandardTestDispatcher(clock, "worker"))
        settle()
    }

    @After fun resetMainDispatcher() = Dispatchers.resetMain()

    /** Lets snapshot changes reach the ViewModel, then runs everything waiting on both dispatchers. */
    private fun settle() {
        Snapshot.sendApplyNotifications()
        clock.advanceUntilIdle()
    }

    @Test fun theBooksBalanceAndShowTheOpeningBalance() {
        val s = vm.state
        assertEquals("Chai Corner", s.businessName)
        val b = s.books!!
        assertEquals(500.0, b.trialBalance.single { it.ledger == "Ravi" }.amount, 1e-9)
        assertEquals(-500.0, b.trialBalance.single { it.ledger == Books.CAPITAL }.amount, 1e-9)
        assertEquals(b.sheet.totalAssets, b.sheet.totalLiabilities, 1e-9)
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
        settle()
        assertEquals("Ravi", vm.state.ledger)
        assertEquals(500.0, vm.state.ledgerRows.single().second, 1e-9)
        assertEquals("Ledger: Ravi", vm.ledgerReport()!!.title)
        vm.onEvent(AccountsEvent.CloseLedger)
        settle()
        assertNull(vm.state.ledger)
        assertTrue(vm.state.ledgerRows.isEmpty())
    }

    @Test fun theBooksFollowANewRecord() {
        w.parties += Party(id = "p2", name = "Sita", openingBalance = Paise.of(-200.0))
        rev++
        settle()
        assertEquals(-200.0, vm.state.books!!.trialBalance.single { it.ledger == "Sita" }.amount, 1e-9)
    }

    /** ECC review #8: the books are added up on the worker, never on the main thread; the old ones stay meanwhile. */
    @Test fun theBooksAreAddedUpAwayFromTheMainThread() {
        Dispatchers.setMain(StandardTestDispatcher(clock, "main 2"))
        val workerClock = TestCoroutineScheduler()
        val slow = AccountsViewModel(queries, worker = StandardTestDispatcher(workerClock, "slow worker"))
        clock.advanceUntilIdle() // everything the main thread can do
        assertTrue("loading until the worker has added them up", slow.state.loading)
        assertNull(slow.report())
        workerClock.advanceUntilIdle()
        clock.advanceUntilIdle()
        assertFalse(slow.state.loading)
        assertEquals("Balance Sheet", slow.report()!!.title)

        w.parties += Party(id = "p2", name = "Sita", openingBalance = Paise.of(-200.0))
        rev++
        Snapshot.sendApplyNotifications()
        clock.advanceUntilIdle()
        assertTrue("the last books stay on screen", slow.state.books!!.trialBalance.none { it.ledger == "Sita" })
        workerClock.advanceUntilIdle()
        clock.advanceUntilIdle()
        assertTrue(slow.state.books!!.trialBalance.any { it.ledger == "Sita" })
    }
}
