package com.stockbook.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Opens the main screens in Hindi and writes any English text still on screen to build/hindi-leftovers.txt. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class HindiScanTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val found = sortedSetOf<String>()
    private val allowed =
        Regex(
            """^(GST|GSTIN|IGST|CGST|SGST|HSN|MRP|PDF|UPI|SMS|PIN|ID|QR|CSV|Excel|Google|Drive|WhatsApp|Gmail|Tally|TallyPrime|XML|JSON|PCS|KG|BAG|IFSC|PAN|Stock|Book|mm|v\d.*|[A-Z]{1,4}-?\d*|₹.*|[\d.,:%/ ()+\-×·•₹]+)$""",
        )

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(businessName = "Test Shop", language = "hi") }
            testShop.session.user = null
            testShop.session.unlocked = true
            val rice =
                Item(
                    storeId = testShop.storeId,
                    name = "Rice",
                    openingStock = 2.0,
                    lowStock = 5.0,
                    salePrice = 10.0,
                    gst = 5.0,
                )
            testShop.saveItem(rice)
            val p = Party(name = "Ravi", creditDays = 5)
            testShop.saveParty(p)
            testShop.saveEntry(
                Entry(
                    type = EntryType.SALE,
                    storeId = testShop.storeId,
                    partyId = p.id,
                    lines = listOf(EntryLine(rice.id, "Rice", 1.0, 10.0, 5.0, "PCS")),
                    paid = Paise.of(2.0),
                    dueDate = 1,
                ),
            )
        }
        rule.waitForIdle()
    }

    private fun collect(where: String) {
        rule.onAllNodes(hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.forEach { t ->
                val s = t.text.trim()
                val words = s.split(Regex("""[\s•·|]+""")).filter { w ->
                    w.any { it in 'A'..'z' } && !allowed.matches(w) &&
                        w !in setOf("Rice", "Ravi", "Test", "Shop", "Main", "Store")
                }
                if (words.isNotEmpty()) found += "$where: $s"
            }
        }
    }
    private fun click(text: String, last: Boolean = false, substring: Boolean = false) {
        val nodes = rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes()
        val target = (if (last) nodes.reversed() else nodes).firstNotNullOfOrNull { s ->
            var n: SemanticsNode? = s
            while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
            n
        } ?: return
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action!!.invoke() }
        rule.waitForIdle()
    }
    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test fun scan() {
        collect("Stock tab")
        for (tab in listOf("आइटम", "पार्टियाँ", "एंट्री", "सेटिंग")) {
            click(tab)
            collect(tab)
        }
        click("एंट्री")
        click("S-1 · ", substring = true)
        collect("Bill")
        back()
        click("स्टॉक")
        click("स्टॉक गया")
        collect("Type sheet")
        click("बिक्री", last = true)
        collect("Sale editor")
        back()
        click("सेटिंग")
        click("नकद और बैंक")
        collect("Cash & Bank")
        back()
        click("रिपोर्ट")
        collect("Reports")
        click("स्टॉक सारांश")
        collect("Stock report")
        back()
        back()
        click("आइटम")
        click("Rice")
        collect("Item page")
        back()
        click("पार्टियाँ")
        click("Ravi")
        collect("Party page")
        File("build/hindi-leftovers.txt").writeText(found.joinToString("\n"))
    }
}
