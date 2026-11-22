package com.stockbook.app

import com.stockbook.app.data.Item
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.ui.ReportEvent
import com.stockbook.app.ui.ReportViewModel
import com.stockbook.app.ui.ReportsViewModel
import com.stockbook.app.util.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ReportViewModel / ReportsViewModel with a plain ShopState: no Db, no Robolectric. */
class ReportViewModelTest {
    private val shop = ShopState()
    private var rev = 0
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main Store")
        settings = settings.copy(currentStoreId = "s1")
        items += Item(id = "i1", storeId = "s1", name = "Soap", openingStock = 5.0, purchasePrice = 30.0)
    }
    private val queries = ShopQueries(shop, revision = { rev }, wallClock = { 1_700_000_000_000L })

    @Test fun theListShowsTheStoreName() {
        assertEquals("Main Store", ReportsViewModel(queries).state.storeName)
    }

    @Test fun theStockSummaryListsTheItemsAndFollowsChanges() {
        val vm = ReportViewModel(queries, "stock")
        assertEquals("stock", vm.state.kind.key)
        assertTrue(vm.state.report.rows.any { "Soap" in it })
        w.items += Item(id = "i2", storeId = "s1", name = "Oil", openingStock = 2.0)
        rev++
        assertTrue("a new item shows up", vm.state.report.rows.any { "Oil" in it })
    }

    @Test fun choosingAPeriodChangesTheReportsRange() {
        val key = com.stockbook.app.util.REPORT_KINDS.first { it.usesPeriod }.key
        val vm = ReportViewModel(queries, key)
        assertEquals(Period.MONTH, vm.state.period)
        vm.onEvent(ReportEvent.ChangePeriod(Period.ALL, 0L, 0L))
        assertEquals(Period.ALL, vm.state.period)
        assertEquals(key, vm.state.kind.key)
    }

    @Test fun anUnknownKeyFallsBackToTheFirstReport() {
        assertEquals(com.stockbook.app.util.REPORT_KINDS.first().key, ReportViewModel(queries, "nope").state.kind.key)
    }
}
