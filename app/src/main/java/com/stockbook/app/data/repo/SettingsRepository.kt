package com.stockbook.app.data.repo

import com.stockbook.app.data.Settings
import com.stockbook.app.data.ShopState

/**
 * The shop's settings: read them, and change them (every change is saved).
 *
 * [save] writes what changed to storage. Working out what changed is still Db's job, so for now repositories get
 * Db's save as a function; it becomes a ShopStorage when that code moves out of Db (later A5 steps).
 */
class SettingsRepository(private val state: ShopState.Writer, private val save: () -> Unit) {
    val current: Settings get() = state.settings

    fun update(f: (Settings) -> Settings) {
        state.settings = f(state.settings)
        save()
    }

    fun selectStore(id: String) = update { it.copy(currentStoreId = id) }
}
