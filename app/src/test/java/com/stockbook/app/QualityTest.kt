package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.Amber
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.EntriesTab
import com.stockbook.app.ui.EntryViewScreen
import com.stockbook.app.ui.InGreen
import com.stockbook.app.ui.ItemDetailScreen
import com.stockbook.app.ui.ItemEditScreen
import com.stockbook.app.ui.ItemsTab
import com.stockbook.app.ui.OutRed
import com.stockbook.app.ui.SettingsTab
import com.stockbook.app.ui.darkLook
import com.stockbook.app.ui.entryWho
import com.stockbook.app.ui.typeColor
import com.stockbook.app.util.Notices
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The quality pass (docs/QUALITY.md): one colour per kind of entry, sentence case on labels, no bare "-" for a
 * party, empty lists that say why and what to do, unpaid bills that offer the payment, prices changed on the item
 * page, and messages with Undo.
 */
@RunWith(RobolectricTestRunner::class)
class QualityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var soap: Item
    private lateinit var ravi: Party

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            val store = testShop.storeId
            soap = Item(storeId = store, name = "Soap", salePrice = 10.0, purchasePrice = 6.0, openingStock = 50.0)
            testShop.saveItem(soap)
            ravi = Party(name = "Ravi", phone = "9876543210")
            testShop.saveParty(ravi)
        }
    }

    private fun sale(party: Party?, qty: Double, paid: Double, date: Long = System.currentTimeMillis()) = Entry(
        type = EntryType.SALE,
        storeId = testShop.storeId,
        partyId = party?.id,
        date = date,
        lines = listOf(EntryLine(soap.id, soap.name, qty, 10.0, 0.0, soap.unit)),
        paid = Paise.of(paid),
    ).also { rule.runOnUiThread { assertTrue(testShop.saveEntry(it).ok) } }

    @Test fun everyKindOfEntryHasOneColour() {
        assertEquals(InGreen, typeColor(EntryType.SALE))
        assertEquals(InGreen, typeColor(EntryType.PAYMENT_IN))
        assertEquals(Amber, typeColor(EntryType.PURCHASE))
        assertEquals(Amber, typeColor(EntryType.PAYMENT_OUT))
        assertEquals(OutRed, typeColor(EntryType.EXPENSE))
        assertEquals(OutRed, typeColor(EntryType.SALES_RETURN))
    }

    /** C17: Settings > Appearance switches the app to the dark look and back. */
    @Test fun appearanceSwitchesTheLook() {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { SettingsTab(nav) } }
            }
        }
        rule.waitForIdle()
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Appearance"))
        rule.onNodeWithText("Appearance").performClick()
        rule.onNodeWithText("Dark").performClick()
        rule.waitForIdle()
        assertEquals(THEME_DARK, testShop.settings.theme)
        assertTrue(darkLook())
        rule.onNodeWithText("Dark").assertExists() // the row now says which look is on
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Appearance"))
        rule.onNodeWithText("Appearance").performClick()
        rule.onNodeWithText("Follow phone").performClick()
        rule.waitForIdle()
        assertEquals("", testShop.settings.theme)
        assertFalse(darkLook())
    }

    @Test fun aBillWithoutAPartyIsNeverADash() {
        val cash = sale(null, 1.0, 10.0)
        assertEquals("Walk-in sale", entryWho(testShop.queries, cash))
        val bought = Entry(type = EntryType.PURCHASE, storeId = testShop.storeId)
        assertEquals("Cash purchase", entryWho(testShop.queries, bought))
        assertEquals("Ravi", entryWho(testShop.queries, sale(ravi, 1.0, 0.0)))
    }

    /** Short labels are in sentence case ("Total to receive"), except names of kinds of bills and documents. */
    @Test fun labelsUseSentenceCase() {
        val allowed = setOf(
            "Payment In", "Payment Out", "Stock In", "Stock Out", "Sales Return", "Purchase Return", "Cash Sale",
            "Proforma Invoice", "Cash & Bank", "Rate Stock Book", "Bill Settings", "Open Bill Settings",
            "Make / Production", "Stock Transfer", "Stock Summary PDF", "Grand Total", "Round Off", "Tax Summary",
            "Ship To", "Terms & Conditions", "Authorised Signatory", "Payment Details", "Wrong PIN", "Save PIN",
            "New PIN", "Use PIN", "Owner PIN", "Confirm PIN", "Make PDF", "Share PDF", "Statement PDF",
            "Reconciliation PDF", "To Receive", "To Pay", "Total Stock In", "Delivery Challan", "Sales Order",
            "Purchase Order", "Stock Book Pro", "Get Pro",
        )
        val titleCase = Regex("""\bt\("([A-Z][a-z]+(?: (?:[A-Z][a-z]+|&|/))+(?: \*)?)"""")
        val found = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .filterNot { it.name in setOf("Pdf.kt", "Reports.kt", "Exports.kt", "ThermalPrinter.kt") }
            .flatMap { f -> titleCase.findAll(f.readText()).map { it.groupValues[1] } }
            .filter { it !in allowed && it.split(' ').drop(1).any { w -> w[0].isUpperCase() } }
            .toSortedSet()
        assertTrue("Title Case labels: $found", found.isEmpty())
    }

    @Test fun anEmptyMonthOffersAllEntries() {
        sale(ravi, 1.0, 10.0, date = System.currentTimeMillis() - 90L * 86_400_000)
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { EntriesTab(nav) } }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("No entries in this period").assertExists()
        rule.onNodeWithText("Show all entries").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Ravi").assertExists()
    }

    @Test fun anItemSearchWithNoMatchOffersToClearIt() {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { ItemsTab(nav) } }
            }
        }
        rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("zzz")
        rule.waitForIdle()
        rule.onNodeWithText("Nothing matches").assertExists()
        rule.onNodeWithText("Clear search and filter").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Soap").assertExists()
    }

    /** A second unit the wrong way round ("1 PCS = 0.08 BOX") is pointed out, and a new item can swap them. */
    @Test fun unitsTheWrongWayRoundAreSwapped() {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { ItemEditScreen(nav, "") } }
            }
        }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("Item name", substring = true)).performTextInput("Pens")
        rule.onNodeWithText("Add a second unit", substring = true).performScrollTo().performClick()
        rule.onNode(hasSetTextAction() and hasText("Rate")).performTextReplacement("0.1")
        rule.onNode(hasSetTextAction() and hasText("Secondary unit")).performTextReplacement("BOX")
        rule.onNodeWithText("The main unit is usually the bigger one", substring = true).assertExists()
        rule.onNodeWithText("Swap units").performScrollTo().performClick()
        rule.onAllNodesWithText("Save").filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        val pens = testShop.items.single { it.name == "Pens" }
        assertEquals("BOX", pens.unit)
        assertEquals(10.0, pens.conversion, 1e-9)
    }

    @Test fun anUnpaidBillOffersThePayment() {
        val bill = sale(ravi, 3.0, 10.0)
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { EntryViewScreen(nav, bill.id) } }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("₹20.00 still due on this bill").assertExists()
        rule.onNodeWithText("Receive payment").assertExists()
        rule.onNodeWithText("Remind").assertExists()
    }

    @Test fun pricesChangeOnTheItemPage() {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { ItemDetailScreen(nav, soap.id) } }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Tap to change prices").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("Sale price")).performTextReplacement("12")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertEquals(12.0, testShop.item(soap.id)!!.salePrice, 0.0)
    }

    @Test fun messagesUseTheAppsBarOnlyWhileTheAppIsInFront() {
        val notices = Notices()
        val shown = mutableListOf<Notices.Notice>()
        notices.post = { shown += it }
        notices.foreground = false
        assertFalse("behind the camera: the phone's pop-up", notices.show("Saved"))
        notices.foreground = true
        assertTrue(notices.show("Sale S-1 deleted", "Undo") {})
        assertEquals("Undo", shown.single().action)
    }
}
