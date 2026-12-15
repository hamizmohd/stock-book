package com.stockbook.app

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.StrictMode
import com.stockbook.app.data.AppContainer
import com.stockbook.app.data.ShopData

/** The app process: builds the [AppContainer] once; screens get their dependencies from it. */
open class StockBookApp : Application() {
    lateinit var container: AppContainer
        private set

    /** The shop's data; screen tests hand in the one their plain tests share. */
    protected open fun newShop(): ShopData = ShopData()

    /** Tests that open established-shop screens may bypass the first-run route. */
    open val showFirstRunSetup: Boolean = true

    override fun onCreate() {
        super.onCreate()
        // Debug builds log disk and network use on the main thread, so slow work there is noticed early.
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build(),
            )
            StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectLeakedClosableObjects().penaltyLog().build())
        }
        container = AppContainer(this, newShop())
        container.pro = newEntitlement()
    }

    /** Google Play in the real app; the QA, speed and debug copies only pretend (a switch in Settings). */
    protected open fun newEntitlement(): com.stockbook.app.data.billing.Entitlement =
        if (resources.getBoolean(R.bool.play_billing)) {
            com.stockbook.app.data.billing.PlayEntitlement(
                this,
                com.stockbook.app.data.billing.ProCache.on(this) { container.deviceKey },
                getString(R.string.play_licence_key),
            )
        } else {
            com.stockbook.app.data.billing.FakeEntitlement.kept(this)
        }
}

/** The app's container, from any context of this app. */
val Context.container: AppContainer get() = (applicationContext as StockBookApp).container
