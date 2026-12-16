package com.stockbook.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import com.stockbook.app.data.*
import com.stockbook.app.util.GUJARATI
import com.stockbook.app.util.HINDI
import com.stockbook.app.util.KANNADA
import com.stockbook.app.util.MALAYALAM
import com.stockbook.app.util.MARATHI
import com.stockbook.app.util.TAMIL
import com.stockbook.app.util.TELUGU
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * No text is cut off on the main screens: on a small phone (360 dp wide) with the phone's text size at 130%, in
 * English and in every Indian language of the app (A2: titles never cut). A text that doesn't fit must wrap
 * or end in "…"; one that is simply clipped fails, with the screen, the language and the words that were cut.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi", fontScale = 1.3f)
// Real text measuring (the default simulation gives every text a made-up width).
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextFitTest(private val language: String) {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val book: Map<String, String> = when (language) {
        "hi" -> HINDI
        "mr" -> MARATHI
        "gu" -> GUJARATI
        "ta" -> TAMIL
        "te" -> TELUGU
        "kn" -> KANNADA
        "ml" -> MALAYALAM
        else -> emptyMap()
    }

    private fun tr(en: String) = book[en] ?: en

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(businessName = "Shri Ganesh General Stores", pin = "", language = language)
            }
            testShop.session.user = null
            testShop.session.unlocked = true
            val rice = Item(
                storeId = testShop.storeId, name = "Basmati Rice Premium 5 kg Bag", openingStock = 120.0,
                purchasePrice = 1_234.5, salePrice = 1_499.0,
            )
            testShop.saveItem(rice)
            val party = Party(name = "Ravi Kirana and General Stores", openingBalance = Paise.of(125_000.0))
            testShop.saveParty(party)
            testShop.saveEntry(
                Entry(
                    type = EntryType.SALE,
                    storeId = testShop.storeId,
                    partyId = party.id,
                    lines = listOf(EntryLine(rice.id, rice.name, 12.0, 1_499.0, 5.0, "PCS")),
                    paid = Paise.of(10_000.0),
                ),
            )
        }
        rule.waitForIdle()
    }

    @Test fun noTextIsCutOffOnTheMainScreens() {
        val problems = mutableListOf<String>()
        fun check(screen: String) {
            rule.mainClock.advanceTimeBy(2_000)
            rule.waitForIdle()
            clipped().forEach { problems += "$language / $screen: \"$it\"" }
        }
        listOf("Home", "Items", "Parties", "Entries", "Settings").forEach { name ->
            rule.onAllNodesWithText(tr(name)).filter(hasClickAction()).onLast().performClick()
            check(name)
        }
        rule.onAllNodesWithText(tr("Entries")).filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        tap(tr("New entry"))
        check("New entry")
        tap(tr("Sale"), last = true) // the option in the sheet, not a bill in the list behind it
        check("New Sale")
        assertTrue("Text cut off without \"…\":\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    /** Runs the click of the nearest clickable parent of a text or label (works for the floating button too). */
    private fun tap(label: String, last: Boolean = false) {
        val found = rule.onAllNodes(hasText(label) or hasContentDescription(label), useUnmergedTree = true)
            .fetchSemanticsNodes()
        val target = (if (last) found.reversed() else found).firstNotNullOfOrNull { start ->
            var n: androidx.compose.ui.semantics.SemanticsNode? = start
            while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
            n
        } ?: error("'$label' is not on screen")
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action!!.invoke() }
        rule.waitForIdle()
    }

    /** Texts drawn larger than their space and cut, rather than wrapped or ended with "…". */
    private fun clipped(): List<String> =
        rule.onAllNodes(hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { n ->
            val layouts = mutableListOf<TextLayoutResult>()
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val r = layouts.firstOrNull() ?: return@mapNotNull null
            // Cut: a line drawn wider than the text's own box, or more lines than allowed, without "…" at the end.
            val tooWide = (0 until r.lineCount).any { r.getLineRight(it) - r.getLineLeft(it) > r.size.width + 1 }
            if ((tooWide || r.didOverflowHeight) && r.layoutInput.overflow == TextOverflow.Clip) {
                n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
            } else {
                null
            }
        }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun languages() = listOf("en", "hi", "mr", "gu", "ta", "te", "kn", "ml")
    }
}
