package com.stockbook.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import java.io.File

/**
 * In every language the app offers, the screens show no English: it opens the tabs, a bill, the New Entry sheet,
 * every kind of bill editor, the item and party forms and pages, the reports, and every Settings screen, and fails
 * with each English text still shown. Names the owner typed (items, parties, the shop), brand and tax words (GST,
 * UPI, PDF, WhatsApp…) and numbers are fine. The leftovers are also written to build/language-leftovers-<code>.txt.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class LanguageScanTest(private val code: String) {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val found = sortedSetOf<String>()

    private val book: Map<String, String> = when (code) {
        "hi" -> HINDI
        "mr" -> MARATHI
        "gu" -> GUJARATI
        "kn" -> KANNADA
        "ml" -> MALAYALAM
        "ta" -> TAMIL
        else -> TELUGU
    }

    private fun tr(en: String) = book[en] ?: en

    // Words that stay as they are in every language: tax and brand names, units, short codes.
    private val allowed = Regex(
        "^(GST|GSTIN|Downloads|IGST|CGST|SGST|HSN|MRP|PDF|UPI|SMS|PIN|ID|QR|CSV|Excel|Google|Android|Drive|WhatsApp|" +
            "Gmail|Tally|" +
            "TallyPrime|XML|JSON|Play|GSTR-3B|.*\\.zip|.*\\.json|Download/StockBook|PCS|KG|BAG|IFSC|PAN|" +
            "IMEI|IRN|" +
            "CMP-08|GSTR-1|B2B|Wi-Fi|Bluetooth|Stock|Book|Store|mm|am|pm|[A-Z]{2,5}-[^A-Za-z]+|" +
            "OK|DDMMYYYY|e-Invoice|e-invoice|e-way|ewaybillgst\\.gov\\.in|v\\d.*|[A-Z]{1,4}-?\\d*|₹.*|" +
            // A voucher number in Accounts: a bill's number and the voucher's letter (S-1-R, bill S-1's receipt).
            "[A-Z]{1,4}-\\d+-[A-Z]{1,2}|" +
            // Bill Settings: colour codes (#1A56DB), a bill-number prefix example (GM/), the GST split (CGST+SGST).
            "#[0-9A-F]{6}|[A-Z]{1,5}/|CGST\\+SGST|" +
            // The language row names each language in English too ("हिन्दी (Hindi)"), so anyone can find their own.
            "English|Hindi|Marathi|Gujarati|Tamil|Telugu|Kannada|Malayalam|" +
            // Words on other programs' screens that the owner or CA must find as they are: Tally's menu path and
            // the browsers the reports file opens in.
            "Gateway|Import|Masters|Transactions|Chrome|Edge|Generate|Bulk|" +
            // GST and food-licence terms written the same in every language.
            "B2C|FSSAI|" +
            "[\\d.,:%/ ()+\\-×·•₹*#@]+)$",
    )
    private val languageEnding = Regex("""-?[^\x00-\x7F]+$""")

    /** A GSTR-3B section number, printed as on the return in every language: 3.1(a), 3.1(c). */
    private val gstr3bSection = Regex("""\d\.\d\([a-e]\)""")
    private val ownNames = setOf("Rice", "Ravi", "Test", "Shop", "Asha", "Godown", "2")

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(businessName = "Test Shop", language = code, pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            val rice = Item(
                storeId = testShop.storeId,
                name = "Rice",
                openingStock = 2.0,
                lowStock = 5.0,
                salePrice = 10.0,
                gst = 5.0,
            )
            testShop.saveItem(rice)
            val p = Party(name = "Ravi", creditDays = 5, openingBalance = Paise.of(100.0))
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
            // An expense and an income, so Accounts' P&L shows its "Less: Rent" and "Add: Interest" lines too.
            testShop.saveEntry(
                Entry(type = EntryType.EXPENSE, storeId = testShop.storeId, category = "Rent", paid = Paise.of(5.0)),
            )
            testShop.saveEntry(
                Entry(type = EntryType.INCOME, storeId = testShop.storeId, category = "Interest", paid = Paise.of(1.0)),
            )
            testShop.saveStaff(Staff(name = "Asha", pin = "1111", role = Role.SALES))
            testShop.saveStore(Store(name = "Godown 2"))
        }
        rule.waitForIdle()
    }

    private fun collect(where: String) {
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
        // Text on screen, and icon labels that TalkBack reads out.
        val everything = SemanticsMatcher("any node") { true }
        rule.onAllNodes(everything, useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
            val texts = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            texts.forEach { text ->
                val s = text.trim()
                // Material's own labels for the sheet follow the phone's language, not the app's.
                if (s == "Drag handle" || s == "Close sheet") return@forEach
                val words = s.replace(gstr3bSection, "").split(Regex("""[\s•·|,;:()"'“”‘’!?]+""")).map { w ->
                    // "Drive…", "Drive-இல்", "e-Invoice-ലേക്ക്", "PMന്": a brand name or code with the language's own
                    // ending is still the brand.
                    w.trimEnd('…', '.').replace(languageEnding, "")
                }.filter { w ->
                    w.any { it in 'A'..'Z' || it in 'a'..'z' } && !allowed.matches(w) && w !in ownNames
                }
                if (words.isNotEmpty()) found += "$where: $s"
            }
        }
    }

    private fun nodesFor(label: String, substring: Boolean): List<SemanticsNode> =
        rule.onAllNodesWithText(label, substring = substring, useUnmergedTree = true).fetchSemanticsNodes()
            .ifEmpty { rule.onAllNodesWithContentDescription(label, useUnmergedTree = true).fetchSemanticsNodes() }

    private fun click(en: String, last: Boolean = false, substring: Boolean = false): Boolean {
        val label = tr(en)
        // By its text, or by its label for buttons that only show an icon (the Entries tab's round "New entry").
        val tappable = { found: List<SemanticsNode> ->
            (if (last) found.reversed() else found).firstNotNullOfOrNull { s ->
                var n: SemanticsNode? = s
                while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
                n
            }
        }
        var target = tappable(nodesFor(label, substring))
        // A long list only builds the rows on screen: scroll each list until a row with the text is there. Text that
        // can't be tapped doesn't count (in Marathi the "Business" heading reads like the "Businesses" row).
        val lists = rule.onAllNodes(hasScrollToNodeAction())
        for (i in lists.fetchSemanticsNodes().indices) {
            if (target != null) break
            runCatching { lists[i].performScrollToNode(hasText(label, substring = substring) and hasClickAction()) }
            rule.waitForIdle()
            target = tappable(nodesFor(label, substring))
        }
        if (target == null) return false
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action!!.invoke() }
        rule.waitForIdle()
        return true
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun scrollAll(where: String) {
        // Long screens: collect, then scroll down and collect again until the end.
        repeat(8) {
            collect(where)
            val scrollers = rule.onAllNodes(hasScrollAction()).fetchSemanticsNodes()
            if (scrollers.isEmpty()) return
            runCatching { rule.onAllNodes(hasScrollAction()).onLast().performTouchInput { swipeUp() } }
            rule.waitForIdle()
        }
    }

    /** Screens the scan was meant to open but could not find: a screen it never saw is not checked. */
    private val missed = sortedSetOf<String>()

    /** Like [click], but the scan fails at the end if [en] could not be found. */
    private fun reach(en: String): Boolean = click(en).also { if (!it) missed += en }

    /** Opens a screen from the Settings tab, scans it and goes back. */
    private fun settingsScreen(en: String) {
        click("Settings")
        if (reach(en)) {
            scrollAll(en)
            back()
        }
    }

    @Test fun noEnglishOnTheScreens() {
        scrollAll("Home")
        for (tab in listOf("Items", "Parties", "Entries", "Settings")) {
            click(tab)
            scrollAll(tab)
        }
        click("Entries")
        click("S-1 · ", substring = true)
        scrollAll("Bill")
        back()
        click("New entry")
        scrollAll("New Entry sheet")
        back()
        for (type in EntryType.entries.filter { it.en != "Challan Billed" && it.en != "Transfer In" }) {
            click("Entries")
            click("New entry")
            if (click(type.en, last = true)) {
                scrollAll("Editor ${type.en}")
                back()
                click("Discard")
            } else {
                back()
            }
        }
        click("Items")
        click("Rice")
        scrollAll("Item page")
        back()
        click("Add item")
        click("More details", substring = true)
        scrollAll("Item form")
        back()
        click("Discard")
        click("Parties")
        click("Ravi")
        scrollAll("Party page")
        back()
        click("Add party")
        click("More details", substring = true)
        scrollAll("Party form")
        back()
        click("Discard")
        for (s in listOf(
            "Bill Settings", "Cash & Bank", "Staff & roles", "Manage stores / godowns", "Manage categories",
            "Sync shop phones", "Price lists", "Activity log & recycle bin", "Accounts",
            // P1: the rest of the features the review lists.
            "Custom fields", "Businesses", "Attendance & salary",
        )) {
            settingsScreen(s)
        }
        // P6: every Accounts tab and one ledger (before, only the first tab was scanned).
        click("Settings")
        if (reach("Accounts")) {
            for (tab in listOf("Profit & Loss", "Trial Balance", "Ledgers")) {
                if (reach(tab)) scrollAll("Accounts: $tab")
            }
            if (reach("Cash")) {
                collect("Accounts: Cash ledger")
                back()
            }
            back()
        }
        // The Items tab's menu: labels, stock count and copying items between stores.
        for (tool in listOf("Labels & price tags", "Stock count", "Copy items from another store")) {
            click("Items")
            if (reach("More") && reach(tool)) {
                scrollAll(tool)
                back()
            }
        }
        click("Settings")
        if (reach("Reports")) {
            scrollAll("Reports")
            // Every report this shop shows (P1), then the CA export screen from the same list.
            for (k in com.stockbook.app.util.REPORT_KINDS.filter { it.shownFor(testShop.queries) }) {
                if (reach(k.title)) {
                    scrollAll("Report ${k.title}")
                    back()
                }
            }
            if (reach("Send to CA / Tally / e-Invoice")) {
                scrollAll("CA export")
                back()
            }
            back()
        }
        File("build/language-leftovers-$code.txt").writeText(found.joinToString("\n"))
        assertTrue("English still on screen in $code:\n" + found.joinToString("\n"), found.isEmpty())
        assertTrue("Screens the scan could not open in $code: $missed", missed.isEmpty())
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun languages() = listOf("hi", "mr", "gu", "kn", "ml", "ta", "te")
    }
}
