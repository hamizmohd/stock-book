package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.EntryEditScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Items added from the item picker already have their quantity and price, so the bill shows each as one short row
 * (qty × price and amount) instead of the full editor. The pencil opens the editor, Done folds it back, and a line
 * that still needs something (here: no price) opens in the editor straight away.
 */
@RunWith(RobolectricTestRunner::class)
class PickedLinesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "", roundOff = false) }
            testShop.session.user = null
            testShop.session.unlocked = true
            testShop.saveItem(
                Item(storeId = testShop.storeId, name = "Soap", openingStock = 20.0, salePrice = 45.5),
            )
            testShop.saveItem(Item(storeId = testShop.storeId, name = "Pili", openingStock = 10.0, salePrice = 0.0))
        }
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { EntryEditScreen(nav, "SALE", "", "", "", "") } }
            }
        }
        rule.waitForIdle()
    }

    /** The bill list only draws what fits on screen: scroll down to the line. */
    private fun showLine(name: String) {
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(name))
        rule.waitForIdle()
    }

    private fun tap(text: String) {
        rule.onAllNodesWithText(text, substring = true).filter(hasClickAction()).onFirst().performClick()
        rule.waitForIdle()
    }

    /** Qty boxes on the bill (the picker is closed, so these are the line editors). */
    private fun qtyBoxes() = rule.onAllNodes(hasSetTextAction() and hasText("Qty", substring = true))

    private fun pick(qty: String) {
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Add items"))
        tap("Add items")
        // Filter first: the picker only composes rows visible on the phone screen.
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("Soap")
        rule.waitForIdle()
        // + adds one, then the same button adds one more.
        repeat(qty.toInt()) { i ->
            rule.onNodeWithContentDescription(if (i == 0) "Add one" else "More", substring = true).performClick()
            rule.waitForIdle()
        }
        tap("Add 1 item")
        showLine("Soap")
    }

    @Test fun pickedItemIsAddedAsAShortRow() {
        pick("2")
        rule.onNodeWithText("2 PCS × ₹45.50", substring = true).assertExists()
        qtyBoxes().assertCountEquals(0)

        rule.onNodeWithContentDescription("Edit").performClick()
        rule.waitForIdle()
        qtyBoxes().assertCountEquals(1)
        rule.onNodeWithContentDescription("Done").performClick()
        rule.waitForIdle()
        qtyBoxes().assertCountEquals(0)

        tap("Save")
        val sale = testShop.entries.single { it.type == EntryType.SALE }
        assertEquals(2.0, sale.lines.single().qty, 0.0)
        assertEquals(91.0, sale.billTotal.rupees(), 1e-9)
    }

    @Test fun aLineWithoutAPriceOpensInTheEditor() {
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Add items"))
        tap("Add items")
        rule.onAllNodesWithContentDescription("Add one", substring = true)[0].performClick() // Pili: no price yet
        rule.waitForIdle()
        tap("Add 1 item")
        showLine("Pili")
        qtyBoxes().assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Done").assertCountEquals(0)

        // Typing the price digit by digit keeps the editor open (it folded after the "1" of "10" on a phone).
        val price = rule.onNode(hasSetTextAction() and hasText("Price/", substring = true))
        price.performTextInput("1")
        rule.waitForIdle()
        price.performTextInput("0")
        rule.waitForIdle()
        qtyBoxes().assertCountEquals(1)
        rule.onNodeWithContentDescription("Done").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("1 PCS × ₹10.00", substring = true).assertExists()
        qtyBoxes().assertCountEquals(0)
    }
}
