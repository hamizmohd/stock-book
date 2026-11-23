package com.stockbook.app

import com.stockbook.app.data.ShopState
import com.stockbook.app.data.repo.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Test

/** SettingsRepository on its own: a plain ShopState and a counter for saves, no testShop and no files. */
class SettingsRepositoryTest {
    private val shop = ShopState()
    private val state = shop.writer()
    private var saves = 0
    private val repo = SettingsRepository(state) { saves++ }

    @Test fun anUpdateChangesTheStateAndIsSaved() {
        repo.update { it.copy(businessName = "Asha Stores", roundOff = true) }
        assertEquals("Asha Stores", state.settings.businessName)
        assertEquals(true, repo.current.roundOff)
        assertEquals(1, saves)
    }

    @Test fun selectingAStoreIsASavedUpdate() {
        repo.selectStore("godown")
        assertEquals("godown", repo.current.currentStoreId)
        assertEquals(1, saves)
    }
}
