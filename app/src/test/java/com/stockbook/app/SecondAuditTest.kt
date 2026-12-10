package com.stockbook.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.*
import com.stockbook.app.util.buildReport
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * P6, the second honest audit (docs/AUDIT_2.md): each test holds one thing the audit found wrong, so it stays fixed.
 */
@RunWith(RobolectricTestRunner::class)
class SecondAuditTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private lateinit var supplier: Party

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "", simpleMode = false) }
            testShop.session.user = null
            testShop.session.unlocked = true
            val rice = Item(name = "Rice Bag", unit = "BAG", purchasePrice = 900.0, salePrice = 1000.0)
            testShop.saveItem(rice)
            val ghee = Item(name = "Ghee Tin", unit = "TIN", purchasePrice = 2_000.0, gst = 12.0)
            testShop.saveItem(ghee)
            supplier = Party(name = "Gupta Wholesale", type = PartyType.SUPPLIER)
            testShop.saveParty(supplier)
            testShop.saveEntry(
                Entry(
                    type = EntryType.PURCHASE,
                    storeId = testShop.storeId,
                    partyId = supplier.id,
                    lines = listOf(
                        EntryLine(rice.id, rice.name, 10.0, 900.0, 0.0, "BAG"),
                        EntryLine(ghee.id, ghee.name, 2.0, 2_000.0, 12.0, "TIN"),
                    ),
                ),
            )
            testShop.saveEntry(
                Entry(
                    type = EntryType.EXPENSE,
                    storeId = testShop.storeId,
                    category = "Rent",
                    paid = Paise.of(15_000.0),
                ),
            )
        }
        rule.waitForIdle()
    }

    private fun exists(text: String, substring: Boolean = false) =
        rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Runs the click action of the nearest clickable parent of [text], scrolling a list to it first. */
    private fun click(text: String, substring: Boolean = false) {
        if (!exists(text, substring)) {
            runCatching {
                rule.onAllNodes(hasScrollToNodeAction()).onFirst()
                    .performScrollToNode(hasText(text, substring = substring))
            }
            rule.waitForIdle()
        }
        val target = rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true)
            .fetchSemanticsNodes().firstNotNullOfOrNull { start ->
                var n: SemanticsNode? = start
                while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
                n
            } ?: error("nothing to tap for $text")
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action!!.invoke() }
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
    }

    private fun tab(name: String) {
        rule.onAllNodesWithText(name).filter(hasClickAction()).onLast().performClick()
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
    }

    private fun onHome() = rule.onAllNodes(hasText("Home") and isSelected()).fetchSemanticsNodes().isNotEmpty()

    private fun screen() = rule.onRoot(useUnmergedTree = true).printToString()

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
    }

    private fun salesOperator() {
        rule.runOnUiThread {
            testShop.updateSettings { it.copy(pin = "1234") }
            testShop.saveStaff(Staff(name = "Ramesh", pin = "1111", role = Role.SALES))
            testShop.session.user = testShop.staff.first()
        }
        rule.waitForIdle()
    }

    /** Finding 1: a role that can't see cost is told the amounts are hidden; it never sees them, nor a false 0.00. */
    @Test fun aSalesOperatorSeesPurchaseAmountsAsHidden() {
        salesOperator()
        tab("Entries")
        assertTrue("purchase row says hidden", exists("Amount hidden"))
        assertFalse("no purchase amount on the list", exists("13,480.00", substring = true))
        click("Gupta Wholesale")
        assertTrue(screen(), exists("Amounts on this entry are hidden for your role."))
        assertTrue("quantities stay", exists("10 BAG", substring = true))
        assertFalse("no cost price", exists("900.00", substring = true))
        assertTrue("the GST rate stays", exists("GST 12%", substring = true))
        assertFalse("no GST amount, which would give the cost away", exists("480.00", substring = true))
        assertFalse("no supplier balance", exists("Party balance now", substring = true))
        assertFalse("nothing still due", exists("still due", substring = true))
        back()
        // An expense reaches a staff phone at 0 as well: its page says so too, and still says what it was for.
        click("Rent")
        assertTrue(screen(), exists("Amounts on this entry are hidden for your role."))
        assertTrue(exists("Cash in Hand"))
        assertFalse(exists("15,000.00", substring = true))
        back()
        tab("Parties")
        assertTrue("supplier balance hidden", exists("Hidden"))
        assertFalse(exists("9,000.00", substring = true))
    }

    @Test fun theOwnerStillSeesEveryAmount() {
        tab("Entries")
        assertFalse(exists("Amount hidden"))
        assertTrue("rice 9,000 + ghee 4,000 + 480 GST", exists("13,480.00", substring = true))
    }

    /** Finding 2: "Less:" lines carry the amount without a minus as well, and a loss is the amount lost. */
    @Test fun profitAndLossHasNoDoubleMinus() {
        val r = buildReport(testShop.queries, "pnl", 0L..Long.MAX_VALUE, "All")
        val less = r.rows.filter { it[0].startsWith("Less:") }
        assertTrue("there are Less lines", less.isNotEmpty())
        less.forEach { assertFalse("${it[0]} ${it[1]}", it[1].startsWith("-")) }
        assertEquals("NET LOSS", r.footer!![0])
        assertFalse("loss shown as the amount lost", r.footer!![1].startsWith("-"))
    }

    /** Finding 7: Back on another tab goes to Home, and first clears a Settings search. */
    @Test fun backOnATabGoesHome() {
        tab("Items")
        assertFalse("left Home", onHome())
        back()
        assertTrue("on Home", onHome())
        tab("Settings")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("backup")
        rule.waitForIdle()
        back()
        assertEquals(
            "search cleared", "",
            rule.onAllNodes(hasSetTextAction()).onFirst().fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text,
        )
        assertFalse("still on Settings", onHome())
        back()
        assertTrue("on Home", onHome())
    }

    /** Findings 6 and 11: a tool hidden by simple mode is found by its name; a search with no match says so. */
    @Test fun settingsSearchFindsHiddenToolsAndSaysWhenNothingMatches() {
        rule.runOnUiThread { testShop.updateSettings { it.copy(simpleMode = true) } }
        tab("Settings")
        val box = rule.onAllNodes(hasSetTextAction()).onFirst()
        box.performTextInput("Price lists")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        val found = rule.onAllNodesWithContentDescription("Price lists").fetchSemanticsNodes()
        assertTrue("the switch is found", found.isNotEmpty())
        box.performTextClearance()
        box.performTextInput("zzqq")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertTrue(exists("No setting matches", substring = true))
    }
}
