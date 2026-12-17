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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The item picker on a bill (A5): every item shows its stock and price with a + that adds one and becomes − n +; a
 * tap on the row types the quantity and a price for this bill. The button at the bottom says how many items and what
 * they come to, and the bill gets the quantities and any price that was changed.
 */
@RunWith(RobolectricTestRunner::class)
class ItemPickerTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private var result: List<PickedItem>? = null
    private var closed = false
    private var addNew = false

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
                        onAddItem = { addNew = true },
                    ) { result = it }
                }
            }
        }
        rule.waitForIdle()
    }

    private val rice get() = testShop.items.single { it.name == "Rice" }

    /** The search box; inside a row's dialog, [1] is its quantity and [2] its price. */
    private fun box(n: Int) = rule.onAllNodes(hasSetTextAction())[n]

    private fun plus(item: Item) {
        rule.onNodeWithTag("add-${item.id}").performClick()
        rule.waitForIdle()
    }

    /** Taps [name]'s row and types its quantity (and a price for this bill), then Done. */
    private fun type(name: String, qty: String, price: String = "") {
        // The row, not the search box that may hold the same word.
        rule.onAllNodesWithText(name).filter(!hasSetTextAction()).onFirst().performClick()
        rule.waitForIdle()
        box(1).performTextClearance()
        box(1).performTextInput(qty)
        if (price.isNotEmpty()) box(2).performTextInput(price)
        rule.onNodeWithText("Done").performClick()
        rule.waitForIdle()
    }

    /** Batch 2 review: "Add new item" used to close the picker and drop the items already picked. */
    @Test fun addingANewItemKeepsWhatWasPicked() {
        plus(rice)
        plus(rice)
        rule.onNodeWithText("Add new item").performClick()
        rule.waitForIdle()
        assertTrue(addNew)
        assertEquals(listOf("Rice" to 2.0), result.orEmpty().map { it.item.name to it.qty })
    }

    @Test fun quantitiesAndPricesAddUpAndGoOnTheBill() {
        rule.onNodeWithText("Rice").assertExists()
        rule.onNodeWithText("In bill", substring = true).assertExists()
        rule.onNodeWithText("Stock: 5 KG").assertExists()
        rule.onNodeWithText("Add 0 items").assertIsNotEnabled()

        plus(rice)
        rule.onNodeWithText("Add 1 item · ₹10.00").assertExists()
        plus(rice)
        rule.onNodeWithText("Add 1 item · ₹20.00").assertExists()
        rule.onNodeWithContentDescription("Less: Rice").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Add 1 item · ₹10.00").assertExists()
        plus(rice)
        box(0).performTextInput("Sugar")
        rule.waitForIdle()
        type("Sugar", "1", "45")
        rule.onNodeWithText("Add 2 items · ₹65.00").assertExists()

        rule.onNodeWithText("Add 2 items · ₹65.00").performClick()
        rule.waitForIdle()
        val picked = result!!.associateBy { it.item.name }
        assertEquals(2.0, picked.getValue("Rice").qty, 0.0)
        assertNull("usual price kept", picked.getValue("Rice").price)
        assertEquals(1.0, picked.getValue("Sugar").qty, 0.0)
        assertEquals(45.0, picked.getValue("Sugar").price!!, 0.0)
        assertEquals(true, closed)
    }

    @Test fun goingBackWithQuantitiesTypedAsksFirst() {
        type("Rice", "3")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Discard selected items?").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertEquals("still open, quantity kept", false, closed)
        rule.onNodeWithText("Add 1 item · ₹30.00").assertExists()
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
        type("Rice", "1.5.0x")
        rule.onNodeWithText("Add 1 item · ₹15.00").assertExists()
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
