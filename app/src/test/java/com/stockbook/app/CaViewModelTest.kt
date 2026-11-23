package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.ui.CaEvent
import com.stockbook.app.ui.CaViewModel
import com.stockbook.app.util.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** CaViewModel with a plain ShopState: the accountant's files, without a phone. */
class CaViewModelTest {
    private val now = 1_700_000_000_000L
    private val shop = ShopState()
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1", businessName = "Chai Corner")
        items += Item(id = "i1", storeId = "s1", name = "Tea", salePrice = 100.0)
        parties += Party(id = "p1", name = "Ravi")
    }
    private var rev = 0
    private val vm = CaViewModel(ShopQueries(shop, revision = { rev }, wallClock = { now }))

    private fun sale() = Entry(
        id = "e1",
        type = EntryType.SALE,
        number = 1,
        date = now,
        storeId = "s1",
        partyId = "p1",
        paid = Paise.of(200.0),
        lines = listOf(EntryLine("i1", "Tea", 2.0, 100.0, 0.0, "PCS")),
    )

    @Test fun noBillsMeansNoTallyFiles() {
        assertNull(vm.tally())
        assertEquals("Chai Corner", vm.state.businessName)
    }

    @Test fun aSaleGivesTallyMastersAndVouchers() {
        w.entries += sale()
        rev++
        // "This month" follows the real date; the test sale is dated 2023.
        vm.onEvent(CaEvent.ChangePeriod(Period.ALL, 0L, 0L))
        val files = vm.tally()
        assertNotNull("a sale makes Tally files", files)
        val (masters, vouchers) = files!!
        assertTrue(masters.contains("Ravi"))
        assertTrue(vouchers.contains("Sales"))
    }

    @Test fun theExcelSetHasSixReports() {
        assertEquals(6, vm.excelReports().size)
    }

    @Test fun choosingAPeriodChangesTheLabelAndTheFileName() {
        vm.onEvent(CaEvent.ChangePeriod(Period.ALL, 0L, 0L))
        assertEquals(Period.ALL, vm.state.period)
        assertTrue(vm.stamp.none { !it.isLetterOrDigit() && it != '_' })
    }

    @Test fun compositionFiguresShowOnlyForACompositionShop() {
        assertNull(vm.state.composition)
        w.settings = w.settings.copy(composition = true)
        assertNotNull(vm.state.composition)
    }
}
