package com.stockbook.app

import kotlinx.coroutines.Dispatchers

/**
 * The app as screen tests run it (robolectric.properties): heavy reads run on the main thread, so each tap's result
 * (a report, a file) is there when the test looks. ReportViewModelTest checks the real background path.
 */
class TestStockBookApp : StockBookApp() {
    override fun onCreate() {
        super.onCreate()
        container.worker = Dispatchers.Main.immediate
    }
}
