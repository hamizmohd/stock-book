package com.stockbook.app.util

import com.stockbook.app.data.Settings

/**
 * The shop settings that formatting and translations follow (currency symbol, language). The data layer points
 * [settings] at the shop's settings when it starts, so money and words follow a change at once; until then the
 * defaults apply.
 */
object Display {
    @Volatile var settings: () -> Settings = { Settings() }
}
