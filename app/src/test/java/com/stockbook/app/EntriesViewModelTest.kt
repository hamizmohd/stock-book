package com.stockbook.app

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Party
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.ui.BACKGROUND_FROM
import com.stockbook.app.ui.EntriesEvent
import com.stockbook.app.ui.EntriesViewModel
import com.stockbook.app.util.Period
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.Executors

/** EntriesViewModel with a plain ShopState: filters, search and totals, without a phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class EntriesViewModelTest {
    /** Stands in for the phone's main thread, which the ViewModel follows the shop's changes on. */
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher().also { Dispatchers.setMain(it) }

    private val day = 86_400_000L
    private val now = 1_700_000_000_000L
    private val shop = ShopState()
    private var rev = 0
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1")
        parties += Party(id = "p1", name = "Ravi Traders")
        fun bill(id: String, type: EntryType, n: Int, date: Long, party: String? = null, item: String = "Tea") = Entry(
            id = id,
            type = type,
            number = n,
            date = date,
            storeId = "s1",
            partyId = party,
            lines = listOf(EntryLine("i1", item, 1.0, 100.0, 0.0, "PCS")),
        )
        entries += bill("a", EntryType.SALE, 1, now, "p1")
        entries += bill("b", EntryType.PURCHASE, 1, now - day, item = "Sugar")
        entries += bill("c", EntryType.SALE, 2, now - 2 * day)
    }
    private val vm = EntriesViewModel(ShopQueries(shop, revision = { rev }, wallClock = { now })).apply {
        // "This month" follows the real date; the test bills are dated 2023.
        onEvent(EntriesEvent.ChangePeriod(Period.ALL, 0L, 0L))
    }

    @After fun leaveMain() {
        Dispatchers.resetMain()
        main.close()
    }

    @Test fun allEntriesNewestFirstWithTotals() {
        val s = vm.state
        assertEquals(listOf("a", "b", "c"), s.entries.map { it.id })
        assertEquals(200.0, s.sales, 1e-9)
        assertEquals(100.0, s.purchases, 1e-9)
        assertNull(s.filterLabel)
    }

    @Test fun filteringByStockOutKeepsOnlySales() {
        vm.onEvent(EntriesEvent.Filter("OUT"))
        assertEquals(listOf("a", "c"), vm.state.entries.map { it.id })
        assertEquals("Stock Out", vm.state.filterLabel)
        vm.onEvent(EntriesEvent.Filter(""))
        assertEquals(3, vm.state.entries.size)
    }

    @Test fun searchFindsByPartyAndByItem() {
        vm.onEvent(EntriesEvent.Search("ravi"))
        assertEquals(listOf("a"), vm.state.entries.map { it.id })
        vm.onEvent(EntriesEvent.Search("sugar"))
        assertEquals(listOf("b"), vm.state.entries.map { it.id })
    }

    @Test fun thePdfReportListsWhatIsOnScreen() {
        vm.onEvent(EntriesEvent.Filter("PURCHASE"))
        val r = vm.report()
        assertEquals("All Entries", r.title)
        assertEquals(1, r.rows.size)
    }

    @Test fun aShopThatGrowsLargeWhileTheTabIsOpenStillShowsItsEntries() {
        val growing = ShopState()
        val revision = mutableIntStateOf(0)
        val bills = List(BACKGROUND_FROM) { n ->
            Entry(
                id = "e$n", type = EntryType.SALE, number = n + 1, date = now,
                storeId = "s1", lines = listOf(EntryLine("i1", "Tea", 1.0, 100.0, 0.0, "PCS")),
            )
        }
        val records = growing.writer()
        records.apply {
            stores += Store(id = "s1", name = "Main")
            settings = settings.copy(currentStoreId = "s1")
            entries += bills.dropLast(1)
        }
        val open = EntriesViewModel(ShopQueries(growing, revision = { revision.intValue }, wallClock = { now }))
        open.onEvent(EntriesEvent.ChangePeriod(Period.ALL, 0L, 0L))
        assertEquals(BACKGROUND_FROM - 1, open.state.entries.size)
        records.entries += bills.last()
        revision.intValue++
        Snapshot.sendApplyNotifications()
        val deadline = System.currentTimeMillis() + 15_000
        while (open.state.loading && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertFalse("the list doesn't stay on loading", open.state.loading)
        assertEquals(BACKGROUND_FROM, open.state.entries.size)
    }

    @Test fun largeShopSearchPublishesOnlyTheLatestQuery() {
        val large = ShopState()
        large.writer().apply {
            stores += Store(id = "s1", name = "Main")
            settings = settings.copy(currentStoreId = "s1")
            repeat(10_000) { n ->
                entries += Entry(
                    id = "e$n", type = EntryType.SALE, number = n + 1, date = now,
                    storeId = "s1", lines = listOf(EntryLine("i1", "Tea", 1.0, 100.0, 0.0, "PCS")),
                )
            }
        }
        val largeVm = EntriesViewModel(ShopQueries(large, revision = { 0 }, wallClock = { now }))
        largeVm.onEvent(EntriesEvent.ChangePeriod(Period.ALL, 0L, 0L))
        largeVm.onEvent(EntriesEvent.Search("9999"))
        largeVm.onEvent(EntriesEvent.Search("1234"))
        assertEquals("1234", largeVm.state.query)
        val deadline = System.currentTimeMillis() + 15_000
        while (largeVm.state.loading && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertFalse("large query completed", largeVm.state.loading)
        assertEquals(listOf(1234), largeVm.state.entries.map { it.number })
    }
}
