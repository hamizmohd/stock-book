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
 * B4: a half-made bill put on hold waits, unsaved, until it is picked up again and saved, while another bill is
 * made in between; nothing on it is lost.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class HeldBillsTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private lateinit var rice: Item
    private lateinit var dal: Item

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(businessName = "Test Shop", language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            rice = Item(storeId = testShop.storeId, name = "Rice", openingStock = 50.0, salePrice = 60.0)
            dal = Item(storeId = testShop.storeId, name = "Dal", openingStock = 50.0, salePrice = 90.0)
            testShop.saveItem(rice)
            testShop.saveItem(dal)
        }
        rule.waitForIdle()
    }

    private fun draft(item: Item, qty: Double) = Entry(
        type = EntryType.SALE, storeId = testShop.storeId,
        lines = listOf(EntryLine(item.id, item.name, qty, item.salePrice, 0.0, item.unit)),
    )

    @Test fun heldBillsAreKeptOnThisPhoneAndReleased() {
        val repo = testShop.settingsRepo
        rule.runOnUiThread {
            assertTrue(HeldBills.hold(repo, draft(rice, 2.0), now = 1_000))
            assertTrue(HeldBills.hold(repo, draft(dal, 1.0), now = 2_000))
        }
        assertEquals("newest first", listOf("Dal", "Rice"), HeldBills.list(testShop.settings).map { it.lines[0].name })
        assertTrue(
            "nothing saved, no number",
            testShop.entries.isEmpty() && testShop.settings.held.all {
                it.number == 0
            },
        )
        val back = Settings.from(testShop.settings.toJson())
        assertEquals("kept in the data file", testShop.settings.held, back.held)
        assertFalse("a bill with no items isn't held", HeldBills.hold(repo, draft(rice, 1.0).copy(lines = emptyList())))
        rule.runOnUiThread {
            repeat(HeldBills.MAX) { HeldBills.hold(repo, draft(rice, 1.0)) }
        }
        assertEquals(HeldBills.MAX, testShop.settings.held.size)
        assertFalse("at most ${HeldBills.MAX}", HeldBills.hold(repo, draft(rice, 1.0)))
        val first = testShop.settings.held.first()
        rule.runOnUiThread { HeldBills.release(repo, first.id) }
        assertNull(HeldBills.get(testShop.settings, first.id))
        assertFalse("old files have no held bills", Settings().toJson().has("held"))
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

    @Test fun aBillOnHoldIsPickedUpAndSavedAfterAnotherOne() {
        newSale()
        click("Rice")
        assertTrue(exists("Total (1 item", sub = true))
        click("Hold")
        assertEquals("one bill on hold", 1, testShop.settings.held.size)
        assertTrue("nothing saved yet", testShop.entries.none { it.type == EntryType.SALE })

        // Another customer: a sale of Dal, saved.
        newSale()
        click("Dal")
        click("Save")
        assertEquals(listOf("Dal"), testShop.entries.filter { it.type == EntryType.SALE }.map { it.lines[0].name })

        // Back to the first customer: picked up from Entries, still with its Rice.
        assertTrue(exists("1 bill on hold"))
        click("1 bill on hold")
        // The saved Dal sale is also a "Walk-in sale" in the list behind the dialog: tap the one in the dialog.
        rule.onAllNodes(hasText("Walk-in sale") and hasAnyAncestor(isDialog())).onFirst().performClick()
        rule.waitForIdle()
        assertTrue("the held bill is back", exists("Total (1 item", sub = true))
        click("Save")
        val sales = testShop.entries.filter { it.type == EntryType.SALE }
        assertEquals(setOf("Dal", "Rice"), sales.map { it.lines[0].name }.toSet())
        assertEquals("numbered when saved", setOf(1, 2), sales.map { it.number }.toSet())
        assertTrue("no longer on hold", testShop.settings.held.isEmpty())
        assertFalse(exists("bill on hold", sub = true))
    }
}
