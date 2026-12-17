package com.stockbook.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.*
import com.stockbook.app.ui.pickerMatches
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
 * B3 counter mode: items as big tiles, a tap adds one, a big minus takes one away, short codes find an item at once,
 * and the choice stays on this phone. Ten items go on a bill with one tap each.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class CounterModeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private lateinit var items: List<Item>

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(businessName = "Test Shop", language = "en", pin = "", counterMode = true)
            }
            testShop.session.user = null
            testShop.session.unlocked = true
            items = (1..12).map { n ->
                Item(
                    storeId = testShop.storeId,
                    name = "Item %02d".format(n),
                    salePrice = 10.0 * n,
                    openingStock = 50.0,
                    code = if (n == 7) "R1" else "",
                ).also { testShop.saveItem(it) }
            }
        }
        rule.waitForIdle()
    }

    private fun click(text: String, last: Boolean = false, substring: Boolean = false) {
        val found = rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes()
        val target = (if (last) found.reversed() else found).firstNotNullOfOrNull { start ->
            var n: SemanticsNode? = start
            while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
            n
        } ?: error("'$text' is not clickable")
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action!!.invoke() }
        rule.waitForIdle()
    }

    private fun openPicker() {
        rule.onAllNodesWithText("Entries").filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("New entry").onFirst().performClick()
        rule.waitForIdle()
        click("Sale", last = true)
        click("Add items")
    }

    private fun tile(i: Item): SemanticsNodeInteraction {
        rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasTestTag("tile-${i.id}"))
        rule.waitForIdle()
        return rule.onNodeWithTag("tile-${i.id}")
    }

    @Test fun tenItemsOnABillWithOneTapEach() {
        var taps = 4
        openPicker()
        items.take(10).forEach {
            tile(it).performClick()
            taps++
        }
        // The button says how many items and what they come to.
        rule.onNodeWithText("Add 10 items · ₹550.00").assertIsDisplayed()
        click("Add 10 items", substring = true)
        click("Save")
        taps += 2
        assertTrue("ten-item counter sale took $taps taps", taps <= 16)
        val sale = testShop.entries.single { it.type == EntryType.SALE }
        assertEquals(10, sale.lines.size)
        assertEquals(Paise.of((1..10).sumOf { 10.0 * it }), sale.billTotal)
    }

    @Test fun aTileCountsUpAndTheMinusTakesOneAway() {
        openPicker()
        val first = items[0]
        tile(first).performClick()
        tile(first).performClick()
        rule.onNode(hasText("2") and hasAnyAncestor(hasTestTag("tile-${first.id}")), useUnmergedTree = true)
            .assertExists()
        val less = hasContentDescription("Less: ", substring = true) and hasAnyAncestor(hasTestTag("tile-${first.id}"))
        rule.onNode(less, true)
            .performClick()
        rule.waitForIdle()
        click("Add 1 item", substring = true)
        click("Save")
        assertEquals(1.0, testShop.entries.single { it.type == EntryType.SALE }.lines.single().qty, 0.0)
    }

    @Test fun theListOrTheGridStaysOnThisPhone() {
        rule.runOnUiThread { testShop.updateSettings { it.copy(counterMode = false) } }
        openPicker()
        rule.onNodeWithTag("tile-${items[0].id}").assertDoesNotExist()
        rule.onNodeWithContentDescription("Counter mode").performClick()
        rule.waitForIdle()
        assertTrue(testShop.settings.counterMode)
        rule.onNodeWithTag("tile-${items[0].id}").assertExists()
        rule.onNodeWithContentDescription("Show as a list").performClick()
        rule.waitForIdle()
        assertFalse(testShop.settings.counterMode)
        assertTrue("kept in the data file", Settings.from(Settings(counterMode = true).toJson()).counterMode)
    }

    @Test fun aShortCodeFindsTheItemFirst() {
        val coded = items[6]
        assertEquals("R1", coded.code)
        assertEquals(coded.id, pickerMatches(items, "r1").first().id)
        assertEquals("names still match", items[0].id, pickerMatches(items, "item 01").single().id)
        assertEquals(items, pickerMatches(items, " "))
        assertEquals("R1", Item.from(JSONObject(coded.toJson().toString())).code)
        assertFalse(items[0].toJson().has("code"))
    }
}
