package com.stockbook.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F5 on the screens: an item whose sale price includes GST is billed at that price (₹10 at 18% is ₹10.00, not the
 * ₹9.99 that working back a rate before tax gave), and the item form says how its prices are read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class PriceInclGstScreenTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(businessName = "Test Shop", language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            val soap =
                Item(storeId = testShop.storeId, name = "Soap", salePrice = 10.0, gst = 18.0, openingStock = 50.0)
            testShop.saveItem(soap.copy(priceInclGst = true))
            testShop.saveItem(soap.copy(id = newId(), name = "Rice"))
        }
        rule.waitForIdle()
    }

    // ---- the screens

    private fun exists(text: String, sub: Boolean = false) =
        rule.onAllNodesWithText(text, substring = sub, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun click(text: String, sub: Boolean = false, last: Boolean = false) {
        val found = rule.onAllNodesWithText(text, substring = sub, useUnmergedTree = true).fetchSemanticsNodes()
        val target = (if (last) found.reversed() else found).firstNotNullOfOrNull { start ->
            var n: SemanticsNode? = start
            while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
            n
        } ?: error("'$text' is not clickable")
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action!!.invoke() }
        rule.waitForIdle()
    }

    private fun newSale() {
        rule.onAllNodesWithText("Entries").filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("New entry").onFirst().performClick()
        rule.waitForIdle()
        click("Sale", last = true)
    }

    private fun sale(item: String): Entry {
        newSale()
        click(item)
        click("Save")
        val texts = rule.onAllNodes(hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { n ->
                val key = androidx.compose.ui.semantics.SemanticsProperties.Text
                if (n.config.contains(key)) n.config[key].joinToString() else null
            }
        return testShop.entries.filter { it.type == EntryType.SALE }.maxByOrNull { it.number }
            ?: error("not saved; screen: ${texts.joinToString(" | ")}")
    }

    @Test fun aSaleChargesThePriceWithGstAsItIs() {
        val soap = sale("Soap")
        assertEquals("the price includes GST", Paise.of(10.0), soap.billTotal)
        assertEquals(10.0, soap.lines[0].incl, 0.0)
        assertEquals(Paise.of(8.47), soap.subtotal)
        assertEquals(Paise.of(1.53), soap.tax)

        val rice = sale("Rice")
        assertEquals("GST added to a price before tax, as always", Paise.of(11.8), rice.subtotal + rice.tax)
        assertEquals(0.0, rice.lines[0].incl, 0.0)
    }

    @Test fun theItemFormExplainsIt() {
        val soap = testShop.items.first { it.name == "Soap" }
        rule.onAllNodesWithText("Items").filter(hasClickAction()).onLast().performClick()
        click("Soap")
        rule.onAllNodesWithContentDescription("Edit").onFirst().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Sale price includes GST").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("the GST in it is worked out", substring = true).assertExists()
        assertTrue(soap.priceInclGst)
    }
}
