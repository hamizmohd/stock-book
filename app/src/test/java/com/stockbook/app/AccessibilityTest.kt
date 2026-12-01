package com.stockbook.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.*
import com.stockbook.app.ui.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TalkBack and large fonts: every button on the main screens has something to read out, the screens still work at
 * 200% font size, and the colours used for text are dark enough to read (WCAG 4.5:1).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AccessibilityTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(businessName = "Test Shop", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            testShop.saveItem(
                Item(storeId = testShop.storeId, name = "Rice Bag", openingStock = 20.0, salePrice = 150.0),
            )
            testShop.saveParty(Party(name = "Ravi Kirana", openingBalance = Paise.of(500.0)))
        }
        rule.waitForIdle()
    }

    private val tabs = listOf("Home", "Items", "Parties", "Entries", "Settings")

    private fun tab(name: String) {
        rule.onAllNodesWithText(name).filter(hasClickAction()).onLast().performClick()
        // Let the floating button finish growing in: halfway through, its text isn't shown yet.
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
    }

    /** Buttons TalkBack would read as just "button": no text and no content description, even counting their children. */
    private fun unlabelledButtons(): List<String> =
        rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { n ->
            val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
            val desc = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("").orEmpty()
            val edit = n.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
            val label = n.config.getOrNull(SemanticsProperties.StateDescription).orEmpty()
            (text + desc + edit + label).isBlank()
        }.map { n ->
            val inside = rule.onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
                .firstOrNull { it.id == n.id }?.children?.flatMap { c -> c.config.map { "${it.key.name}=${it.value}" } }
            "node ${n.id} at ${n.boundsInRoot} role=${n.config.getOrNull(SemanticsProperties.Role)} inside=$inside"
        }

    @Test fun everyButtonOnTheMainScreensHasALabel() {
        tabs.forEach { name ->
            tab(name)
            val missing = unlabelledButtons()
            assertTrue("$name screen: buttons without a label for TalkBack: $missing", missing.isEmpty())
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi", fontScale = 2.0f)
    fun theMainScreensWorkAt200PercentFont() {
        tabs.forEach { name ->
            tab(name)
            val missing = unlabelledButtons()
            assertTrue("$name screen at 200%: buttons without a label: $missing", missing.isEmpty())
        }
        tab("Items")
        rule.onNodeWithText("Rice Bag").assertExists()
        tab("Parties")
        rule.onNodeWithText("Ravi Kirana").assertExists()
    }

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test fun textColoursAreDarkEnoughToRead() {
        val text = mapOf(
            "Ink" to Ink,
            "Brand" to Brand,
            "TextMuted" to TextMuted,
            "InGreen" to InGreen,
            "OutRed" to OutRed,
            "Amber" to Amber,
        )
        text.forEach { (name, c) ->
            listOf("white" to Color.White, "CardGray" to CardGray).forEach { (bgName, bg) ->
                val r = contrast(c, bg)
                assertTrue("$name on $bgName is %.2f:1, needs 4.5:1".format(r), r >= 4.5)
            }
        }
        assertTrue("white on Brand", contrast(Color.White, Brand) >= 4.5)
        assertTrue("Marigold on the dark card", contrast(Marigold, BrandDark) >= 4.5)
    }

    /** C17: the dark look keeps the same 4.5:1 for text on its page, cards and brand buttons. */
    @Test fun theDarkLookIsAsEasyToRead() {
        rule.runOnUiThread { testShop.updateSettings { it.copy(theme = THEME_DARK) } }
        try {
            assertTrue("the dark look is on", darkLook())
            val text = mapOf(
                "Ink" to Ink, "Brand" to Brand, "TextMuted" to TextMuted, "InGreen" to InGreen, "OutRed" to OutRed,
                "Amber" to Amber, "Teal" to Teal,
            )
            text.forEach { (name, c) ->
                listOf("the page" to Surface2, "CardGray" to CardGray).forEach { (bgName, bg) ->
                    val r = contrast(c, bg)
                    assertTrue("dark: $name on $bgName is %.2f:1, needs 4.5:1".format(r), r >= 4.5)
                }
            }
            assertTrue("OnBrand on Brand", contrast(OnBrand, Brand) >= 4.5)
            assertTrue("text on BrandSoft", contrast(BrandDark, BrandSoft) >= 4.5)
            assertTrue("white on the blue cards", contrast(Color.White, HeroBlue) >= 4.5)
            assertTrue("the page is dark", Surface2.luminance() < 0.05f)
        } finally {
            rule.runOnUiThread { testShop.updateSettings { it.copy(theme = "") } }
        }
        assertTrue("back to the light look", !darkLook() && Surface2 == Color.White)
    }
}
