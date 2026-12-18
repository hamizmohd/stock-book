package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.CountFilter
import com.stockbook.app.ui.StockCountScreen
import com.stockbook.app.ui.StockCountViewModel
import com.stockbook.app.ui.countTyped
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Stock-taking (docs/COMPETITORS.md, backlog 2): what was counted is compared with the app's stock, and applying it
 * saves one Stock In (found over) and one Stock Out (missing) at average cost, so the stock matches the count.
 */
@RunWith(RobolectricTestRunner::class)
class StockCountTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var rice: Item
    private lateinit var dal: Item
    private lateinit var sugar: Item
    private lateinit var medicine: Item

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            val s = testShop.storeId
            rice = Item(storeId = s, name = "Rice", openingStock = 10.0, purchasePrice = 40.0, barcode = "111")
            dal = Item(storeId = s, name = "Dal", openingStock = 5.0, purchasePrice = 90.0)
            sugar = Item(storeId = s, name = "Sugar", openingStock = 3.0, purchasePrice = 38.0)
            medicine = Item(storeId = s, name = "Syrup", trackBatch = true, openingBatch = "B1", openingStock = 4.0)
            listOf(rice, dal, sugar, medicine).forEach { testShop.saveItem(it) }
        }
    }

    private fun stock(i: Item) = testShop.queries.stockOf(i.id)

    @Test fun applyingMakesTheStockMatchTheCount() {
        val before = testShop.entries.size
        val made = testShop.applyCount(mapOf(rice.id to 12.0, dal.id to 4.0, medicine.id to 1.0), note = "1 Dec")!!
        assertEquals(2, made.size)
        val stockIn = made.single { it.type == EntryType.STOCK_IN }
        val stockOut = made.single { it.type == EntryType.STOCK_OUT }
        assertEquals(listOf("Rice" to 2.0), stockIn.lines.map { it.name to it.qty })
        assertEquals("valued at average cost", 40.0, stockIn.lines.single().price, 0.0)
        assertEquals(listOf("Dal" to 1.0), stockOut.lines.map { it.name to it.qty })
        assertEquals("Stock count · 1 Dec", stockIn.remark)
        assertEquals(12.0, stock(rice), 0.0)
        assertEquals(4.0, stock(dal), 0.0)
        assertEquals("not counted: left alone", 3.0, stock(sugar), 0.0)
        assertEquals("batch item: adjusted on its own page", 4.0, stock(medicine), 0.0)
        assertEquals(before + 2, testShop.entries.size)
        assertEquals("the activity log has both", 2, testShop.audits.count { it.summary.startsWith("Stock count") })

        assertEquals("counted as it is: nothing saved", emptyList<Entry>(), testShop.applyCount(mapOf(rice.id to 12.0)))
    }

    /** ECC review: a count over two stores made two Stock Ins with the same number, as neither was saved yet. */
    @Test fun countsInTwoStoresGetTheirOwnNumbers() {
        val godown = Store(id = "store-godown", name = "Godown")
        val oil = Item(storeId = godown.id, name = "Oil", openingStock = 2.0, purchasePrice = 100.0)
        rule.runOnUiThread {
            testShop.saveStore(godown)
            testShop.saveItem(oil)
        }
        val made = testShop.applyCount(mapOf(rice.id to 11.0, oil.id to 3.0))!!
        assertEquals(listOf(EntryType.STOCK_IN, EntryType.STOCK_IN), made.map { it.type })
        assertEquals("two numbers, not one twice", 2, made.map { it.numberStr }.distinct().size)
    }

    /** ECC review: "1,200" was read as 1.2 and a count below zero was accepted. */
    @Test fun countsAreReadAsNumbersAreEverywhere() {
        assertEquals(1200.0, countTyped("1,200")!!, 1e-9)
        assertEquals(1.5, countTyped(" 1.5 ")!!, 1e-9)
        assertEquals("an empty shelf is a count", 0.0, countTyped("0")!!, 1e-9)
        assertNull("below zero isn't counted", countTyped("-5"))
        assertNull("not a number isn't counted as empty", countTyped("12kg"))
        assertNull(countTyped(""))
        assertEquals("regional digits", 99.0, countTyped("९९")!!, 1e-9)
    }

    @Test fun onlyThoseWhoMayAdjustStockCanApply() {
        rule.runOnUiThread { testShop.session.user = Staff(name = "Ramesh", role = Role.SALES) }
        assertNull(testShop.applyCount(mapOf(rice.id to 1.0)))
        assertEquals(10.0, stock(rice), 0.0)
    }

    @Test fun scanningCountsAPieceAndTheCountSurvivesTheAppClosing() {
        val saved = SavedStateHandle()
        val vm = StockCountViewModel(testShop.queries, testShop.entriesRepo, { testShop.session.policy }, saved)
        assertEquals(rice.id, vm.scanned("111")?.id)
        vm.scanned("111")
        assertNull("unknown code", vm.scanned("999"))
        vm.setCount(dal.id, "5")
        val ui = vm.state
        assertEquals("2", ui.rows.single { it.item.id == rice.id }.counted)
        assertEquals(2, ui.counted)
        assertEquals("batch items are left out", 3, ui.total)
        assertEquals(1, ui.leftOut)
        assertEquals(1, ui.less)
        assertEquals(8 * 40.0, ui.lessValue, 0.0)
        vm.show(CountFilter.NOT_COUNTED)
        assertEquals(listOf("Sugar"), vm.state.rows.map { it.item.name })

        // The phone closed the app in the background: a new screen gets the counts back.
        val again = StockCountViewModel(testShop.queries, testShop.entriesRepo, { testShop.session.policy }, saved)
        assertEquals(2, again.state.counted)
    }

    @Test fun theScreenAppliesTheCount() {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { StockCountScreen(nav) } }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("0 of 3 items counted").assertExists()
        // The first time, "How this works" is open above the list; folded, the items are in view.
        rule.onNodeWithText("Got it").performClick()
        rule.onAllNodes(hasSetTextAction() and hasText("Counted"))[0].performTextInput("7") // Dal: 5 in the app
        rule.waitForIdle()
        rule.onNodeWithText("+2 PCS").assertExists()
        rule.onNodeWithText("Apply count").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Apply count").filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        assertEquals(7.0, stock(dal), 0.0)
    }
}
