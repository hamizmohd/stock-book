package com.stockbook.app

import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Settings
import com.stockbook.app.data.ShopFeature
import com.stockbook.app.data.showsEntryType
import com.stockbook.app.data.showsFeature
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleModeTest {
    @Test fun existingShopKeepsAllTools() {
        val old = Settings.from(JSONObject())
        assertFalse(old.simpleMode)
        assertTrue(old.showsEntryType(EntryType.QUOTATION))
        assertTrue(old.showsFeature(ShopFeature.STAFF))
    }

    @Test fun groceryModeCanRestoreOptionalToolsWithoutChangingSavedSettings() {
        val simple = Settings(shopKind = "grocery", simpleMode = true)
        assertTrue(simple.showsEntryType(EntryType.SALE))
        assertTrue(simple.showsEntryType(EntryType.PAYMENT_IN))
        assertFalse(simple.showsEntryType(EntryType.QUOTATION))
        assertFalse(simple.showsFeature(ShopFeature.STAFF))

        val enabled = Settings.from(
            simple.copy(enabledFeatures = setOf(ShopFeature.ORDERS, ShopFeature.STAFF)).toJson(),
        )
        assertTrue(enabled.showsEntryType(EntryType.QUOTATION))
        assertTrue(enabled.showsFeature(ShopFeature.STAFF))
        assertTrue(enabled.copy(simpleMode = false).showsEntryType(EntryType.TRANSFER_OUT))
        assertFalse(enabled.copy(simpleMode = true, enabledFeatures = emptySet()).showsEntryType(EntryType.QUOTATION))
    }

    @Test fun firstSaleHintsStopAfterSavingOrSkippingAndDoNotAppearOnExistingSales() {
        val settings = Settings(shopKind = "grocery", simpleMode = true)
        assertFalse(Settings(shopKind = "grocery").showsFirstSaleGuide(EntryType.SALE, false, false))
        assertTrue(settings.showsFirstSaleGuide(EntryType.SALE, editing = false, hasSale = false))
        assertFalse(settings.showsFirstSaleGuide(EntryType.SALE, editing = true, hasSale = false))
        assertFalse(settings.showsFirstSaleGuide(EntryType.PURCHASE, editing = false, hasSale = false))
        assertFalse(settings.showsFirstSaleGuide(EntryType.SALE, editing = false, hasSale = true))
        val finished = Settings.from(settings.copy(firstSaleGuideDone = true).toJson())
        assertFalse(finished.showsFirstSaleGuide(EntryType.SALE, editing = false, hasSale = false))
    }
}
