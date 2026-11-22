package com.stockbook.app

import android.app.Application
import android.content.Context
import com.stockbook.app.data.AppContainer

/** The app process: builds the [AppContainer] once; screens get their dependencies from it. */
class StockBookApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** The app's container, from any context of this app. */
val Context.container: AppContainer get() = (applicationContext as StockBookApp).container
