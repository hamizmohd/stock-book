package com.stockbook.app

import com.stockbook.app.data.Settings
import com.stockbook.app.ui.BusinessForm
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SetupSettingsTest {
    @Test fun freshShopStartsSetupAndExistingShopDoesNot() {
        assertFalse(Settings().setupComplete)
        assertTrue(Settings.from(JSONObject().put("businessName", "Existing Shop")).setupComplete)
    }

    @Test fun completedSetupAndShopKindSurviveSave() {
        val saved = Settings(businessName = "Kirana", shopKind = "grocery", setupComplete = true)
        val restored = Settings.from(saved.toJson())
        assertEquals("Kirana", restored.businessName)
        assertEquals("grocery", restored.shopKind)
        assertTrue(restored.setupComplete)
        assertEquals("hardware", BusinessForm.from(restored).copy(shopKind = "hardware").applyTo(restored).shopKind)
    }
}
