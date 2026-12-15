package com.stockbook.app

import com.stockbook.app.data.ShopData

/**
 * The one shop the tests share (the app's own is made by the app container). Plain tests use it directly; screen
 * tests get it through [TestStockBookApp], so a test and the screens it drives see the same data.
 */
val testShop: ShopData by lazy { ShopData() }

/** Stock Book Pro in the tests: on, so every screen opens, unless a test turns it off (and back on after). */
val testPro: com.stockbook.app.data.billing.FakeEntitlement by lazy {
    com.stockbook.app.data.billing.FakeEntitlement(true)
}
