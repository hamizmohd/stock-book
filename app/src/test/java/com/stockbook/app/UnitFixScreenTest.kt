package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.ItemEditScreen
import com.stockbook.app.ui.UnitFixScreen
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
 * F8 on the phone: an item set up as "1 PCS = 12 BOX" is corrected from its form to 1 BOX = 12 PCS, with its stock
 * and its bills' totals unchanged; staff who may not do it don't get the button; bills made on a phone that didn't
 * know yet are caught up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class UnitFixScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var soap: Item
    private lateinit var sale: Entry

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(businessName = "Test Shop", language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            soap = Item(
                storeId = testShop.storeId, name = "Soap carton", unit = "PCS", secUnit = "BOX", conversion = 12.0,
                salePrice = 40.0, gst = 18.0, openingStock = 120.0,
            )
            testShop.saveItem(soap)
            sale = Entry(
                type = EntryType.SALE,
                storeId = testShop.storeId,
                lines = listOf(EntryLine(soap.id, soap.name, 24.0, 40.0, 18.0, "PCS")),
            )
            assertTrue(testShop.saveEntry(sale).ok)
            sale = testShop.entries.single()
        }
    }

    private fun show() = rule.setContent {
        AppTheme {
            val nav = rememberNavController()
            NavHost(nav, "edit") {
                composable("edit") { ItemEditScreen(nav, soap.id) }
                composable("unitFix/{id}") { UnitFixScreen(nav, it.arguments?.getString("id").orEmpty()) }
            }
        }
    }

    @Test fun onePcsEquals12BoxIsCorrectedFromTheItemForm() {
        show()
        rule.onNodeWithText("Main unit wrong? Fix units").performScrollTo().performClick()
        // The likeliest mistake is offered at once: the units the wrong way round.
        rule.onNodeWithText("Stock: 96 PCS").assertIsDisplayed()
        rule.onNodeWithText("On 1 saved bill").assertIsDisplayed()
        rule.onNodeWithText("Stock: 8 BOX (96 PCS)").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("1 BOX = 12 PCS").assertExists()
        rule.onNodeWithText("Sale price: ₹480.00 per BOX").assertExists()
        rule.onAllNodesWithText("Fix units").filter(hasClickAction()).onLast().performClick()
        rule.onNodeWithText("Change Soap carton to BOX?").assertIsDisplayed()
        rule.onAllNodesWithText("Fix units").filter(hasAnyAncestor(isDialog())).onFirst().performClick()
        rule.waitForIdle()

        val fixed = testShop.items.single()
        assertEquals("BOX", fixed.unit)
        assertEquals("PCS", fixed.secUnit)
        assertEquals(12.0, fixed.conversion, 0.0)
        assertEquals("stock is the same goods", 8.0, testShop.stockOf(fixed.id), 1e-9)
        val after = testShop.entries.single()
        assertEquals(2.0, after.lines.single().qty, 1e-12)
        assertEquals("BOX", after.lines.single().unit)
        assertEquals(sale.billTotal, after.billTotal)
        assertEquals(sale.tax, after.tax)
        assertTrue(testShop.audits.first().summary.startsWith("Soap carton: main unit PCS → BOX (1 BOX = 12 PCS)"))
    }

    @Test fun onlyTheNameWasWrongKeepsTheNumbers() {
        show()
        rule.onNodeWithText("Main unit wrong? Fix units").performScrollTo().performClick()
        rule.onNodeWithText("Only the name was wrong").performClick()
        rule.onNode(hasText("BOX") and hasSetTextAction()).performTextReplacement("NOS")
        rule.onNodeWithText("Stock: 96 NOS (1152 BOX)").performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("Fix units").filter(hasClickAction()).onLast().performClick()
        rule.onAllNodesWithText("Fix units").filter(hasAnyAncestor(isDialog())).onFirst().performClick()
        rule.waitForIdle()
        assertEquals("NOS", testShop.items.single().unit)
        assertEquals(24.0, testShop.entries.single().lines.single().qty, 0.0)
        assertEquals("NOS", testShop.entries.single().lines.single().unit)
    }

    @Test fun staffWhoMayNotFixUnitsDontGetTheButton() {
        rule.runOnUiThread { testShop.session.user = Staff(name = "Sunita", role = Role.SALES_PURCHASE) }
        show()
        rule.onNodeWithText("Main unit wrong? Fix units").assertDoesNotExist()
        assertTrue(testShop.fixUnits(soap.id, "BOX", 12.0) is SaveResult.Denied)
        assertEquals("PCS", testShop.items.single().unit)
    }

    @Test fun aBillFromAPhoneThatDidntKnowYetIsCaughtUp() {
        rule.runOnUiThread {
            assertTrue(testShop.fixUnits(soap.id, "BOX", 12.0).ok)
            // Saved on a phone that still had the item in PCS: 36 PCS at ₹40.
            val late = Entry(
                type = EntryType.SALE,
                storeId = testShop.storeId,
                lines = listOf(EntryLine(soap.id, soap.name, 36.0, 40.0, 18.0, "PCS")),
            )
            assertTrue(testShop.saveEntry(late).ok)
            val saved = testShop.entries.single { it.id == late.id }
            assertEquals(3.0, saved.lines.single().qty, 1e-12)
            assertEquals("BOX", saved.lines.single().unit)
            assertEquals(late.billTotal, saved.billTotal)
            assertEquals("120 PCS less 24 and 36", 5.0, testShop.stockOf(soap.id), 1e-9)
        }
    }
}
