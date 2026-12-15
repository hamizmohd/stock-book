package com.stockbook.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.printToString
import com.stockbook.app.data.Item
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Stock Book Pro on screen (docs/FREE_PRO.md): without Pro, a Pro screen says what it does and offers Pro, and opens
 * once bought; the shop's own records (backups, free reports, saved bills) never ask for Pro.
 */
@RunWith(RobolectricTestRunner::class)
class ProGateTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "", backupKey = "", simpleMode = false) }
            testShop.session.user = null
            testShop.session.unlocked = true
            testShop.saveItem(Item(name = "Rice Bag", unit = "BAG", salePrice = 1000.0))
            testPro.set(false)
        }
        rule.waitForIdle()
    }

    @After fun proBackOn() = rule.runOnUiThread { testPro.set(true) }

    private val offer = "Part of Stock Book Pro"

    @Test fun aProScreenOffersProAndOpensOnceBought() {
        tab("Settings")
        click("Staff & roles")
        assertTrue(screen(), exists(offer))
        assertTrue(exists("Each helper gets their own PIN and only the screens you allow"))
        assertTrue(exists("₹471 once (₹399 + GST). No yearly fee."))
        val asked = testPro.buyRequests
        click("Get Pro")
        assertEquals(asked + 1, testPro.buyRequests)
        assertTrue(testPro.isPro.value)
        assertFalse("the staff screen itself shows once Pro is bought\n${screen()}", exists(offer))
    }

    @Test fun settingsShowsWhatProAddsAndRestorePurchase() {
        tab("Settings")
        click("Stock Book Pro")
        assertTrue(screen(), exists("Free plan"))
        assertTrue(exists("Restore purchase"))
        assertTrue(screen(), shown("Activity log"))
        assertTrue(shown("Your data is always yours. Backup, restore and export are free forever.", substring = true))
        rule.runOnUiThread { testPro.set(true) }
        rule.waitForIdle()
        assertTrue(screen(), shown("Pro is on"))
        assertFalse(exists("Get Pro"))
    }

    @Test fun backupsNeverAskForPro() {
        tab("Settings")
        click("Google Drive backup")
        assertTrue(screen(), exists("Turn on"))
        assertFalse(exists(offer))
    }

    @Test fun onlyTheAdvancedReportsAskForPro() {
        tab("Settings")
        click("Reports")
        click("Stock Summary")
        assertFalse(screen(), exists(offer))
        back()
        click("Item-wise Sales & Purchase")
        assertTrue(screen(), exists(offer))
        assertTrue(exists("Advanced reports"))
    }

    /** No screen is added to the app without the Pro check in front of it ([screen] in MainActivity). */
    @Test fun everyScreenGoesThroughTheProCheck() {
        val main = File("src/main/java/com/stockbook/app/MainActivity.kt").readText()
        assertEquals("only screen() itself may call composable()", 1, Regex("""\bcomposable\(""").findAll(main).count())
    }

    private fun exists(text: String, substring: Boolean = false) =
        rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Whether [text] is on screen, after scrolling any list on it to [text]. */
    private fun shown(text: String, substring: Boolean = false): Boolean {
        val lists = rule.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().size
        for (i in 0 until lists) {
            if (exists(text, substring)) break
            runCatching {
                rule.onAllNodes(hasScrollToNodeAction())[i].performScrollToNode(hasText(text, substring = substring))
            }
            rule.waitForIdle()
        }
        return exists(text, substring)
    }

    private fun click(text: String) {
        shown(text)
        val target = rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes()
            .firstNotNullOfOrNull { start ->
                var n: SemanticsNode? = start
                while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
                n
            } ?: error("nothing to tap for $text\n${screen()}")
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action?.invoke() }
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
    }

    private fun tab(name: String) {
        rule.onAllNodesWithText(name).filter(hasClickAction()).onLast().performClick()
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
    }

    private fun screen() = rule.onAllNodes(isRoot(), useUnmergedTree = true).printToString()
}
