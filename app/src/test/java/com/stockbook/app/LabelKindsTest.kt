package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.ui.LabelsEvent
import com.stockbook.app.ui.LabelsViewModel
import com.stockbook.app.util.Labels
import com.stockbook.app.util.ThermalPrinter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * More label kinds (docs/COMPETITORS.md, backlog 11): A4 sticker sheets of three sizes, roll labels for label
 * printers, shelf price tags, the shop name and MRP on labels, and labels on the Bluetooth receipt printer.
 * The PDF drawing itself is checked on a phone (Robolectric has no PDF writer).
 */
@RunWith(RobolectricTestRunner::class)
class LabelKindsTest {
    private lateinit var soap: Item
    private lateinit var rice: Item

    @Before fun seed() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings { it.copy(language = "en", pin = "", businessName = "Asha Stores", printerChars = 32) }
        testShop.session.user = null
        testShop.session.unlocked = true
        soap = Item(storeId = testShop.storeId, name = "Soap", barcode = "8901", salePrice = 36.0, mrp = 40.0)
        rice = Item(storeId = testShop.storeId, name = "Rice 1kg", salePrice = 60.0, unit = "KG")
        testShop.saveItem(soap)
        testShop.saveItem(rice)
    }

    private fun vm() = LabelsViewModel(testShop.queries, app().container.items, app().container.settings)

    @Test fun everyPaperHasItsSize() {
        assertEquals(24, Labels.Layout.A4_24.perPage)
        assertEquals(40, Labels.Layout.A4_40.perPage)
        assertEquals(65, Labels.Layout.A4_65.perPage)
        assertTrue(Labels.Layout.ROLL_50X25.isRoll && Labels.Layout.ROLL_50X25.perPage == 1)
        assertFalse(Labels.Layout.A4_24.isRoll)
        assertEquals(3, Labels.pages(50, Labels.Layout.A4_24))
        assertEquals("a roll prints one label per page", 7, Labels.pages(7, Labels.Layout.ROLL_38X25))
        assertEquals(1, Labels.pages(0, Labels.Layout.A4_65))
    }

    @Test fun thePriceLineShowsMrpOnlyWhenItSaysSomething() {
        val o = Labels.Options()
        assertEquals("MRP ₹40.00  Our price ₹36.00", Labels.priceText(soap, o))
        assertEquals("₹36.00", Labels.priceText(soap, o.copy(showMrp = false)))
        assertEquals("₹60.00", Labels.priceText(rice, o))
        assertEquals("MRP ₹40.00", Labels.priceText(soap.copy(salePrice = 40.0), o))
        assertEquals("", Labels.priceText(Item(name = "Free sample"), o))
    }

    @Test fun thePaperIsRememberedAndTagsNeedNoBarcode() {
        val vm = vm()
        vm.onEvent(LabelsEvent.SetCopies(rice.id, 2))
        vm.onEvent(LabelsEvent.Paper(Labels.Layout.TAGS))
        assertEquals("TAGS", testShop.settings.labelLayout)
        assertEquals(Labels.Layout.TAGS, vm().state.options.layout)
        val tags = vm.labelsToPrint()
        assertEquals(listOf("Rice 1kg" to 2), tags.map { it.first.name to it.second })
        assertEquals("a price tag doesn't give the item a barcode", "", testShop.item(rice.id)!!.barcode)

        vm.onEvent(LabelsEvent.Paper(Labels.Layout.A4_40))
        assertTrue("a barcode label does", vm.labelsToPrint().single().first.barcode.isNotBlank())
        vm.onEvent(LabelsEvent.SetCopies(soap.id, 45))
        assertEquals(2, vm.state.pages)
    }

    @Test fun theShopNameIsOptional() {
        val vm = vm()
        assertEquals("", vm.printOptions.shopName)
        vm.onEvent(LabelsEvent.ShowShop(true))
        assertEquals("Asha Stores", vm.printOptions.shopName)
    }

    @Test fun labelsPrintOnTheReceiptPrinter() {
        val o = Labels.Options(Labels.Layout.A4_24, shopName = "Asha Stores")
        val bytes = ThermalPrinter.labels(testShop.queries, listOf(soap to 2), o)
        val text = String(bytes, Charsets.US_ASCII)
        assertEquals("two labels", 2, Regex("Soap").findAll(text).count())
        assertEquals("a Code 128 barcode on each", 2, Regex("\u001DkI").findAll(text).count())
        assertTrue(text.contains("{B8901"))
        assertTrue(text.contains("MRP Rs.40.00  Our price Rs.36.00"))
        assertTrue(text.contains("Asha Stores"))

        val tags = String(
            ThermalPrinter.labels(testShop.queries, listOf(rice to 1), o.copy(layout = Labels.Layout.TAGS)),
            Charsets.US_ASCII,
        )
        assertFalse("no barcode on a price tag", tags.contains("\u001Dk"))
        assertTrue(tags.contains("Rs.60.00"))
    }

    private fun app() = androidx.test.core.app.ApplicationProvider.getApplicationContext<StockBookApp>()
}
