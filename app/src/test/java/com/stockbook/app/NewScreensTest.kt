package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Opens every new screen on a simulated phone with real data and checks it shows and works. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class NewScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var rice: Item
    private lateinit var phone: Item

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(
                    businessName = "Test Shop",
                    state = "Madhya Pradesh",
                    pincode = "452001",
                    gstin = "23AAAPG1234K1Z9",
                    composition = true,
                )
            }
            testShop.session.user = null
            testShop.session.unlocked = true
            rice =
                Item(
                    storeId = testShop.storeId,
                    name = "Rice Bag",
                    openingStock = 20.0,
                    purchasePrice = 100.0,
                    salePrice = 150.0,
                    hsn = "1006",
                ).also {
                    testShop.saveItem(it)
                }
            val flour = Item(
                storeId = testShop.storeId,
                name = "Flour",
                openingStock = 10.0,
                purchasePrice = 30.0,
            ).also {
                testShop.saveItem(it)
            }
            testShop.saveItem(rice.copy(bom = listOf(BomLine(flour.id, 2.0))))
            phone = Item(storeId = testShop.storeId, name = "Phone", trackSerial = true).also { testShop.saveItem(it) }
            testShop.saveEntry(
                Entry(
                    type = EntryType.PURCHASE,
                    storeId = testShop.storeId,
                    lines = listOf(EntryLine(phone.id, "Phone", 2.0, 50.0, 0.0, "PCS", serials = "IMEI-A, IMEI-B")),
                ),
            )
            val e =
                Entry(
                    type = EntryType.SALE,
                    storeId = testShop.storeId,
                    lines = listOf(EntryLine(rice.id, "Rice Bag", 2.0, 150.0, 0.0, "PCS")),
                    paid = Paise.of(300.0),
                )
            testShop.saveEntry(e)
            testShop.deleteEntry(e.id)
            testShop.savePriceList(PriceList(name = "Hotels", prices = mapOf(rice.id to 140.0)))
        }
    }

    private var screen by mutableStateOf<(@Composable (NavController) -> Unit)?>(null)
    private var started = false

    /** Shows a screen (the activity content is set once; later calls swap the screen). */
    private fun show(content: @Composable (NavController) -> Unit) {
        rule.runOnUiThread { screen = content }
        if (!started) {
            started = true
            rule.setContent {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { screen?.invoke(nav) } }
            }
        }
        rule.waitForIdle()
    }

    private fun tap(text: String) {
        rule.onAllNodesWithText(text, substring = true).filter(hasClickAction()).onFirst().performClick()
        rule.waitForIdle()
    }

    private fun see(text: String) {
        // A screen that adds its figures up in the background shows grey rows until they are ready.
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("skeleton").fetchSemanticsNodes().isEmpty() }
        // A long list only builds the rows on screen: scroll to the text first when there is a list.
        val lists = rule.onAllNodes(hasScrollToNodeAction())
        if (lists.fetchSemanticsNodes().isNotEmpty()) {
            runCatching { lists.onFirst().performScrollToNode(hasText(text, substring = true)) }
        }
        rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).onFirst().assertExists()
    }

    /** ECC review: a report reached by any link was worked out for any role; one that may not see it gets nothing. */
    @Test fun aReportIsOnlyWorkedOutForARoleThatMaySeeIt() {
        // The staff are saved in the shop: one the shop doesn't know is only a viewer.
        val ramesh = Staff(name = "Ramesh", pin = "1111", role = Role.SALES)
        val sunita = Staff(name = "Sunita", pin = "2222", role = Role.SALES_PURCHASE)
        rule.runOnUiThread {
            testShop.saveStaff(ramesh)
            testShop.saveStaff(sunita)
            testShop.session.user = ramesh
        }
        show { ReportScreen(it, "pnl") }
        see("Your role can't see this report")
        rule.onAllNodesWithText("Net Profit", substring = true).assertCountEquals(0)
        show { ReportScreen(it, "stock") }
        see("Your role can't see this report")
        show { ReportScreen(it, "low") }
        see("Low Stock")
        rule.runOnUiThread { testShop.session.user = sunita }
        show { ReportScreen(it, "partywise") }
        see("Party-wise")
        rule.onAllNodesWithText("Your role can't see this report").assertCountEquals(0)
    }

    @Test fun accountsScreenShowsATalliedBalanceSheet() {
        show { AccountsScreen(it) }
        see("Balance Sheet")
        see("Closing Stock")
        see("Balance sheet tallies")
        tap("Trial Balance")
        see("Capital Account")
    }

    @Test fun activityLogAndRestoreFromRecycleBin() {
        show { ActivityScreen(it) }
        see("S-1 deleted")
        tap("Recycle bin")
        tap("Restore")
        assertEquals(1, testShop.entries.count { it.type == EntryType.SALE })
        assertEquals(18.0, testShop.stockOf(rice.id), 1e-9)
    }

    @Test fun labelsPriceListsSyncAndCaScreensOpen() {
        show { LabelsScreen(it) }
        see("Rice Bag")
        see("Make PDF")
        show { PriceListsScreen(it) }
        see("Hotels")
        see("1 items")
        tap("Hotels")
        tap("Customers")
        see("Search customers")
        see("Add new customer")
        rule.onAllNodesWithContentDescription("Back").onLast().performClick() // the editor, over the list
        rule.waitForIdle()
        show { SyncScreen(it) }
        see("Make this the main phone")
        show { CaExportScreen(it) }
        see("Reports for a computer")
        see("e-Way Bill JSON")
        see("CMP-08")
    }

    @Test fun itemPageShowsSerialsAndProduction() {
        show { ItemDetailScreen(it, phone.id) }
        see("IMEI-A, IMEI-B")
        show { ItemDetailScreen(it, rice.id) }
        see("Make / Production")
        see("Flour")
    }

    @Test fun billEditorNeedsImeiAndRoundsTheTotal() {
        show { EntryEditScreen(it, "SALE", "", "", phone.id, "") }
        see("1 of 1 entered".replace("1 of", "0 of"))
        tap("Save")
        assertEquals(0, testShop.entries.count { it.type == EntryType.SALE }) // blocked: no IMEI yet
        rule.onAllNodes(
            hasSetTextAction() and hasText("Price/PCS", substring = true),
        ).onFirst().performTextReplacement("99.6")
        rule.onAllNodes(
            hasSetTextAction() and hasText("Serial no. / IMEI", substring = true),
        ).onFirst().performTextReplacement("IMEI-A")
        rule.waitForIdle()
        tap("Save")
        val sale = testShop.entries.single { it.type == EntryType.SALE }
        assertEquals("IMEI-A", sale.lines.single().serials)
        assertEquals(100.0, sale.billTotal.rupees(), 1e-9) // 99.60 rounded to 100
        assertEquals(0.4, sale.roundOff.rupees(), 1e-9)
        assertEquals(0.0, sale.tax.rupees(), 1e-9) // composition dealer: no GST on sales
        assertEquals(setOf("IMEI-B"), testShop.serialsInStock(phone.id))
    }

    @Test fun businessSettingsShowBillDesignAndSchemes() {
        show { BusinessScreen(it) }
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Give loyalty points to customers"))
        see("Bill design")
        see("Composition scheme")
        see("Give loyalty points to customers")
        assertTrue(testShop.settings.composition)
    }
}
