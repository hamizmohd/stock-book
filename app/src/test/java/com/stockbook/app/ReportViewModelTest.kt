package com.stockbook.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.stockbook.app.data.Item
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.ui.ReportEvent
import com.stockbook.app.ui.ReportViewModel
import com.stockbook.app.ui.ReportsViewModel
import com.stockbook.app.util.Period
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
 * ReportViewModel / ReportsViewModel with a plain ShopState: no testShop, no Robolectric. The main thread and the
 * background worker are separate test dispatchers on one clock, so a test can look between the two.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReportViewModelTest {
    private val shop = ShopState()
    private var rev by mutableIntStateOf(0)
    private val clock = TestCoroutineScheduler()
    private val main = StandardTestDispatcher(clock, "main")
    private val worker = StandardTestDispatcher(clock, "worker")
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main Store")
        settings = settings.copy(currentStoreId = "s1")
        items += Item(id = "i1", storeId = "s1", name = "Soap", openingStock = 5.0, purchasePrice = 30.0)
    }
    private val queries = ShopQueries(shop, revision = { rev }, wallClock = { 1_700_000_000_000L })

    @Before fun mainDispatcher() = Dispatchers.setMain(main)

    @After fun resetMainDispatcher() = Dispatchers.resetMain()

    /** Lets snapshot changes reach the ViewModel, then runs everything waiting on both dispatchers. */
    private fun settle() {
        Snapshot.sendApplyNotifications()
        clock.advanceUntilIdle()
    }

    @Test fun theListShowsTheStoreName() {
        assertEquals("Main Store", ReportsViewModel(queries).state.storeName)
    }

    @Test fun theStockSummaryListsTheItemsAndFollowsChanges() {
        val vm = ReportViewModel(queries, "stock", worker)
        assertEquals("stock", vm.state.kind.key)
        settle()
        assertTrue(vm.state.report!!.rows.any { "Soap" in it })
        w.items += Item(id = "i2", storeId = "s1", name = "Oil", openingStock = 2.0)
        rev++
        settle()
        assertTrue("a new item shows up", vm.state.report!!.rows.any { "Oil" in it })
    }

    @Test fun theReportIsBuiltOnTheWorkerAndShowsLoadingFirst() {
        // A worker with its own clock: it runs only when the test says so, like a busy background thread.
        val workerClock = TestCoroutineScheduler()
        val vm = ReportViewModel(queries, "stock", StandardTestDispatcher(workerClock, "slow worker"))
        clock.advanceUntilIdle() // everything the main thread can do
        assertTrue("loading first", vm.state.loading)
        assertNull("no report until the worker builds it", vm.state.report)
        workerClock.advanceUntilIdle() // the worker builds the report
        clock.advanceUntilIdle() // the main thread shows it
        assertFalse(vm.state.loading)
        assertTrue(vm.state.report!!.rows.any { "Soap" in it })
        // A new period: the last report stays on screen while the next one is built.
        vm.onEvent(ReportEvent.ChangePeriod(Period.ALL, 0L, 0L))
        Snapshot.sendApplyNotifications()
        clock.advanceUntilIdle()
        assertTrue(vm.state.loading)
        assertTrue("the last report stays", vm.state.report != null)
        workerClock.advanceUntilIdle()
        clock.advanceUntilIdle()
        assertFalse(vm.state.loading)
    }

    @Test fun choosingAPeriodChangesTheReportsRange() {
        val key = com.stockbook.app.util.REPORT_KINDS.first { it.usesPeriod }.key
        val vm = ReportViewModel(queries, key, worker)
        assertEquals(Period.MONTH, vm.state.period)
        vm.onEvent(ReportEvent.ChangePeriod(Period.ALL, 0L, 0L))
        assertEquals(Period.ALL, vm.state.period)
        assertEquals(key, vm.state.kind.key)
    }

    @Test fun anUnknownKeyFallsBackToTheFirstReport() {
        assertEquals(
            com.stockbook.app.util.REPORT_KINDS.first().key,
            ReportViewModel(queries, "nope", worker).state.kind.key,
        )
    }
}
