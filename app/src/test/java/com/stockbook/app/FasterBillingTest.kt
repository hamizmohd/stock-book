package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.EntryEditScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Faster billing (docs/COMPETITORS.md, backlog 1): while adding an item the bill shows the party's last price and
 * the item's latest prices, the profit on the bill (only to those who may see costs), and a bill can be copied.
 */
@RunWith(RobolectricTestRunner::class)
class FasterBillingTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val day = 86_400_000L
    private val start = System.currentTimeMillis() - 30 * day
    private lateinit var rice: Item
    private lateinit var ramesh: Party
    private lateinit var suresh: Party

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "", roundOff = false, allowBackDate = true) }
            testShop.session.user = null
            testShop.session.unlocked = true
            rice = Item(storeId = testShop.storeId, name = "Rice", salePrice = 100.0, openingStock = 100.0)
            testShop.saveItem(rice)
            ramesh = Party(name = "Ramesh")
            suresh = Party(name = "Suresh")
            testShop.saveParty(ramesh)
            testShop.saveParty(suresh)
        }
    }

    private fun bill(
        type: EntryType,
        party: Party,
        price: Double,
        daysIn: Int,
        qty: Double = 1.0,
        discount: Double = 0.0,
    ) = Entry(
        type = type, storeId = testShop.storeId, partyId = party.id, date = start + daysIn * day,
        lines = listOf(EntryLine(rice.id, rice.name, qty, price, 0.0, rice.unit)), discount = Paise.of(discount),
    ).also { rule.runOnUiThread { assertEquals(SaveResult.Ok, testShop.saveEntry(it)) } }

    @Test fun earlierPricesAreTheNewestFirstAndThePartysOwn() {
        bill(EntryType.SALE, ramesh, 90.0, 1)
        bill(EntryType.SALE, suresh, 95.0, 2)
        bill(EntryType.SALE, ramesh, 92.0, 3)
        val newest = bill(EntryType.SALE, suresh, 95.0, 4)
        bill(EntryType.PURCHASE, suresh, 70.0, 2)
        val q = testShop.queries

        val forRamesh = q.pastPrices(rice.id, sale = true, partyId = ramesh.id)
        assertEquals("Ramesh's own last price", 92.0, forRamesh.forParty!!.price, 0.0)
        assertEquals("different prices, newest first", listOf(95.0, 92.0, 90.0), forRamesh.recent.map { it.price })
        assertEquals(start + 4 * day, forRamesh.recent.first().date)
        assertNull("no bills for a new party", q.pastPrices(rice.id, true, "someone-else").forParty)
        assertEquals(
            "purchases apart from sales", listOf(70.0),
            q.pastPrices(rice.id, false, null).recent.map {
                it.price
            },
        )
        // Editing a bill: its own price isn't offered as an earlier one.
        val editing = q.pastPrices(rice.id, true, suresh.id, except = newest.id)
        assertEquals(start + 2 * day, editing.forParty!!.date)
        assertEquals(
            "day 3, then Suresh's day-2 bill, then day 1", listOf(92.0, 95.0, 90.0),
            editing.recent.map {
                it.price
            },
        )
    }

    @Test fun theProfitWhileBillingIsWhatTheProfitReportCounts() {
        bill(EntryType.PURCHASE, suresh, 40.0, 1, qty = 10.0)
        val sale = bill(EntryType.SALE, ramesh, 50.0, 2, qty = 2.0, discount = 5.0)
        val p = testShop.queries.billProfit(sale.lines, sale.discount.rupees())
        assertEquals(testShop.profit(listOf(sale)), p.amount, 0.0)
        assertTrue(p.costKnown)
        assertEquals(p.amount * 100 / 95.0, p.percent, 1e-9)

        val noCost = Item(storeId = testShop.storeId, name = "Gift box", salePrice = 20.0)
        rule.runOnUiThread { testShop.saveItem(noCost) }
        val lines = listOf(EntryLine(noCost.id, noCost.name, 1.0, 20.0, 0.0, noCost.unit))
        assertFalse("an item without a purchase price is flagged", testShop.queries.billProfit(lines, 0.0).costKnown)
    }

    /**
     * Batch 2 review (the bill starts with rice; one more is added): the bill being made was kept only on the screen, so going to another screen (adding a new item
     * or party) or turning the phone emptied it. It is now kept with the screen's ViewModel, and Back still asks.
     */
    @Test fun theBillIsKeptThroughAVisitToAnotherScreen() {
        lateinit var nav: androidx.navigation.NavHostController
        rule.setContent {
            AppTheme {
                nav = rememberNavController()
                NavHost(nav, "bill") {
                    composable("bill") { EntryEditScreen(nav, EntryType.SALE.name, "", "", rice.id, "") }
                    composable("other") { androidx.compose.material3.Text("Another screen") }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("More").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Total (1 item, qty 2)").assertExists()

        rule.runOnUiThread { nav.navigate("other") }
        rule.waitForIdle()
        rule.onNodeWithText("Another screen").assertExists()
        rule.runOnUiThread { nav.popBackStack() }
        rule.waitForIdle()
        rule.onNodeWithText("Total (1 item, qty 2)").assertExists()

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithText("Discard changes?").assertExists()
    }

    /** The same when the phone turns: the screen is made again and the bill comes back as it was. */
    @Test fun theBillIsKeptWhenThePhoneTurns() {
        val turn = StateRestorationTester(rule)
        turn.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "bill") {
                    composable("bill") { EntryEditScreen(nav, EntryType.SALE.name, "", "", rice.id, "") }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("More").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Total (1 item, qty 2)").assertExists()

        turn.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText("Total (1 item, qty 2)").assertExists()
    }

    /** ECC review: half a rupee rounded to even (10.50 to 10, 11.50 to 12); shops round it up. */
    @Test fun halfARupeeRoundsUp() {
        fun total(price: Double) = roundedToRupee(
            Entry(type = EntryType.SALE, lines = listOf(EntryLine(rice.id, "Rice", 1.0, price, 0.0, "PCS"))),
            on = true,
        ).billTotal.rupees()
        assertEquals(11.0, total(10.5), 1e-9)
        assertEquals(12.0, total(11.5), 1e-9)
        assertEquals(10.0, total(10.49), 1e-9)
        assertEquals(11.0, total(10.51), 1e-9)
        val stockIn =
            Entry(type = EntryType.STOCK_IN, lines = listOf(EntryLine(rice.id, "Rice", 1.0, 10.5, 0.0, "PCS")))
        assertEquals("stock vouchers are not rounded", Paise.ZERO, roundedToRupee(stockIn, on = true).roundOff)
    }

    /** ECC review: "Full" filled in the whole bill, though the customer keeps the TDS back. */
    @Test fun fullIsTheBillLessTheTdsKeptBack() {
        rule.runOnUiThread { testShop.updateSettings { it.copy(taxAtSource = true) } }
        open(EntryType.SALE.name, ramesh.id, item = rice.id)
        val tds = hasSetTextAction() and hasText("TDS kept back by the customer")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(tds)
        rule.onNode(tds).performTextInput("10")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Full"))
        rule.onNodeWithText("Full").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("90.00")).assertExists()
    }

    private fun open(type: String, party: String = "", copy: String = "", item: String = "") {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") {
                    composable("x") { EntryEditScreen(nav, type, "", party, item, "", copyId = copy) }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun showText(text: String) {
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))
        rule.waitForIdle()
    }

    @Test fun oneUpiTapShowsTheConfiguredReceivingBank() {
        rule.runOnUiThread {
            testShop.saveAccount(Account("upi-bank", "UPI Bank", AccountType.BANK))
            testShop.updateSettings { it.copy(upiAccountId = "upi-bank") }
        }
        open("SALE")
        // Payment, party and date wait behind the one line at the top (A5).
        rule.onNodeWithText("Walk-in sale · Today · Cash").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("UPI").performClick()
        rule.onNodeWithText("Received in UPI Bank").assertExists()
        rule.onNodeWithText("Done").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Walk-in sale · Today · UPI (UPI Bank)").assertExists()
        showText("Add items")
        rule.onNodeWithText("Add items").performClick()
        rule.onAllNodesWithContentDescription("Add one", substring = true)[0].performClick()
        rule.onAllNodesWithText("Add 1 item", substring = true).filter(hasClickAction()).onFirst().performClick()
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        val sale = testShop.entries.single { it.type == EntryType.SALE }
        assertEquals("upi-bank", sale.accountId)
        assertEquals("UPI", sale.mode)
        assertEquals(sale.billTotal, sale.paid)
    }

    @Test fun aCopyIsANewBillFilledInLikeTheOld() {
        val old = bill(EntryType.SALE, ramesh, 88.0, 3, qty = 3.0, discount = 4.0)
        open("SALE", copy = old.id)
        // On the summary line at the top (and in the party's notes below it).
        rule.onAllNodesWithText("Ramesh · Today", substring = true).onFirst().assertExists()
        showText("Rice")
        rule.onAllNodes(hasSetTextAction() and hasText("3")).assertCountEquals(1)
        rule.onAllNodes(hasSetTextAction() and hasText("88")).assertCountEquals(1)
        // The bill's discount box sits beside Extra charges ("Discount and more" on the line is another thing).
        showText("Extra charges")
        rule.onAllNodes(hasSetTextAction() and hasText("4")).assertCountEquals(1)
        // A new bill: the next number, today, and not linked to the old one.
        rule.onNodeWithText("S-2", substring = true).assertExists()
    }

    @Test fun theLineShowsEarlierPricesAndATapUsesOne() {
        bill(EntryType.SALE, ramesh, 92.0, 3)
        bill(EntryType.SALE, suresh, 97.0, 4)
        rule.runOnUiThread { testShop.updateSettings { it.copy(showRemark = false) } }
        open("SALE", party = ramesh.id)
        showText("Add items")
        rule.onNodeWithText("Add items").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("Add one", substring = true)[0].performClick()
        rule.onAllNodesWithText("Add 1 item", substring = true).filter(hasClickAction()).onFirst().performClick()
        rule.waitForIdle()
        showText("Rice")
        rule.onNodeWithContentDescription("Edit").performClick()
        rule.waitForIdle()
        showText("Earlier sale prices")
        rule.onNodeWithText("Ramesh last: ₹92.00", substring = true).assertExists()
        rule.onNodeWithText("₹97.00 ·", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        showText("Rice")
        rule.onAllNodes(hasSetTextAction() and hasText("97")).assertCountEquals(1)
        // The owner sees the profit on the bill (no purchase price yet, so it says the profit shows too high).
        showText("Profit on this bill")
        rule.onNodeWithText("no purchase price yet", substring = true).assertExists()
    }
}
