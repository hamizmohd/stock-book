package com.stockbook.app

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.ItemPickerDialog
import com.stockbook.app.ui.PickedItem
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The item picker on a bill: every item has its own quantity and price boxes (the usual price shown), the total adds
 * up as you type, and the bill gets the quantities and any price that was changed.
 */
@RunWith(RobolectricTestRunner::class)
class ItemPickerTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private var result: List<PickedItem>? = null
    private var closed = false

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            val rice =
                Item(storeId = testShop.storeId, name = "Rice", openingStock = 5.0, salePrice = 10.0, unit = "KG")
            testShop.saveItem(rice)
            testShop.saveItem(Item(storeId = testShop.storeId, name = "Sugar", openingStock = 0.0, salePrice = 40.0))
            rule.activity.setContent {
                AppTheme {
                    ItemPickerDialog(
                        type = EntryType.SALE,
                        storeId = testShop.storeId,
                        stock = mapOf(rice.id to 5.0),
                        already = setOf(rice.id),
                        party = null,
                        onDismiss = { closed = true },
                        onAddItem = {},
                    ) { result = it }
                }
            }
        }
        rule.waitForIdle()
    }

    /** The search box comes first, followed by the visible item's quantity and price. */
    private fun box(n: Int) = rule.onAllNodes(hasSetTextAction())[n]

    @Test fun quantitiesAndPricesAddUpAndGoOnTheBill() {
        rule.onNodeWithText("Rice").assertExists()
        rule.onNodeWithText("In bill", substring = true).assertExists()
        rule.onNodeWithText("Stock: 5 KG").assertExists()
        rule.onNodeWithText("Total amount").assertExists()
        rule.onNodeWithText("₹0.00").assertExists()
        rule.onNodeWithText("Add 0 items").assertIsNotEnabled()

        box(1).performTextInput("2")
        rule.onNodeWithText("₹20.00").assertExists()
        box(0).performTextInput("Sugar")
        rule.waitForIdle()
        box(1).performTextInput("1")
        box(2).performTextInput("45")
        rule.waitForIdle()
        rule.onNodeWithText("₹65.00").assertExists()

        rule.onNodeWithText("Add 2 items").performClick()
        rule.waitForIdle()
        val picked = result!!.associateBy { it.item.name }
        assertEquals(2.0, picked.getValue("Rice").qty, 0.0)
        assertNull("usual price kept", picked.getValue("Rice").price)
        assertEquals(1.0, picked.getValue("Sugar").qty, 0.0)
        assertEquals(45.0, picked.getValue("Sugar").price!!, 0.0)
        assertEquals(true, closed)
    }

    @Test fun goingBackWithQuantitiesTypedAsksFirst() {
        box(1).performTextInput("3")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Discard selected items?").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertEquals("still open, quantity kept", false, closed)
        rule.onNodeWithText("₹30.00").assertExists()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Discard").performClick()
        rule.waitForIdle()
        assertEquals(true, closed)
        assertNull("nothing added", result)
    }

    @Test fun goingBackWithNothingTypedJustCloses() {
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Discard selected items?").assertCountEquals(0)
        assertEquals(true, closed)
    }

    @Test fun onlyNumbersCanBeTypedAndSearchNarrowsTheList() {
        box(1).performTextInput("1.5.0x")
        rule.waitForIdle()
        rule.onNodeWithText("₹15.00").assertExists()
        box(0).performTextInput("sug")
        rule.waitForIdle()
        rule.onAllNodesWithText("Rice").assertCountEquals(0)
        rule.onNodeWithText("Sugar").assertExists()
    }

    @Test fun archivedItemIsNotOfferedOnANewBill() {
        rule.runOnUiThread {
            val sugar = testShop.items.single { it.name == "Sugar" }
            testShop.saveItem(sugar.copy(archived = true))
        }
        rule.waitForIdle()
        rule.onNodeWithText("Rice").assertExists()
        rule.onAllNodesWithText("Sugar").assertCountEquals(0)
    }
}
