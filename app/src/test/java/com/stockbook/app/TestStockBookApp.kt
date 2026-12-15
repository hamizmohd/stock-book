package com.stockbook.app

import com.stockbook.app.data.ShopData
import kotlinx.coroutines.Dispatchers

/**
 * The app as screen tests run it (robolectric.properties): the shop is the one the tests share ([testShop]); heavy
 * reads run on the main thread, so each tap's result (a report, a file) is there when the test looks.
 * ReportViewModelTest checks the real background path.
 */
class TestStockBookApp : StockBookApp() {
    override fun newShop(): ShopData = testShop

    // Every screen opens in tests; ProGateTest turns Pro off and on again.
    override fun newEntitlement(): com.stockbook.app.data.billing.Entitlement = testPro
    override val showFirstRunSetup: Boolean = false

    override fun onCreate() {
        super.onCreate()
        container.worker = Dispatchers.Main.immediate
    }
}
