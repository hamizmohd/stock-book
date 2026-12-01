package com.stockbook.app.data.repo

import com.stockbook.app.data.Settings
import com.stockbook.app.data.ShopState

/**
 * The shop's settings: read them, and change them (every change is saved).
 *
 * [save] writes what changed to storage. Working out what changed is ShopData's job (its journal), so repositories get
 * its save as a function.
 */
class SettingsRepository(private val state: ShopState.Writer, private val save: () -> Unit) {
    val current: Settings get() = state.settings

    /** How many times the phone has been switched on (Android's boot count), or -1 where it can't be read (T6). */
    @Volatile var bootCount: () -> Int = { -1 }

    fun update(f: (Settings) -> Settings) {
        state.settings = f(state.settings)
        save()
    }

    fun selectStore(id: String) = update { it.copy(currentStoreId = id) }
}
