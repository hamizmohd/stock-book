package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.EntryEditScreen
import com.stockbook.app.util.ThermalPrinter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Free quantity (docs/COMPETITORS.md, backlog 4): scheme pieces ("10 + 1 free") move stock but not money. Stock,
 * batches, average cost and profit count them; amounts and GST don't; bills print them.
 */
@RunWith(RobolectricTestRunner::class)
class FreeQuantityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var soap: Item
    private lateinit var ravi: Party

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "", roundOff = false) }
            testShop.session.user = null
            testShop.session.unlocked = true
            soap = Item(
                storeId = testShop.storeId, name = "Soap", openingStock = 10.0,
                purchasePrice = 50.0, salePrice = 80.0,
            )
            testShop.saveItem(soap)
            ravi = Party(name = "Ravi")
            testShop.saveParty(ravi)
        }
    }

    private fun save(type: EntryType, qty: Double, free: Double, price: Double): Entry = Entry(
        type = type, storeId = testShop.storeId, partyId = ravi.id,
        lines = listOf(EntryLine(soap.id, soap.name, qty, price, 0.0, soap.unit, free = free)),
    ).also { rule.runOnUiThread { assertEquals(SaveResult.Ok, testShop.saveEntry(it)) } }

    @Test fun keptInTheFileOnlyWhenThereIsSome() {
        val l = EntryLine(soap.id, "Soap", 10.0, 50.0, 18.0, "PCS", free = 1.0)
        assertEquals(l, EntryLine.from(l.toJson()))
        assertEquals(11.0, l.moved, 0.0)
        assertFalse(l.copy(free = 0.0).toJson().has("free"))
        assertEquals("no tax or money on the free piece", 500.0, l.amount.rupees(), 0.0)
    }

    @Test fun freePiecesMoveStockAndCostButNotMoney() {
        val buy = save(EntryType.PURCHASE, 10.0, 2.0, 60.0)
        assertEquals(22.0, testShop.queries.stockOf(soap.id), 0.0)
        // (10 × 50 opening + 10 × 60 paid) over 22 pieces.
        assertEquals(1100.0 / 22, testShop.queries.avgCostMap()[soap.id]!!, 1e-9)
        assertEquals(600.0, buy.billTotal.rupees(), 0.0)

        val sale = save(EntryType.SALE, 5.0, 1.0, 80.0)
        assertEquals(16.0, testShop.queries.stockOf(soap.id), 0.0)
        assertEquals(400.0, sale.billTotal.rupees(), 0.0)
        val avg = 1100.0 / 22
        assertEquals("the free piece's cost comes off the profit", 400.0 - 6 * avg, testShop.profit(listOf(sale)), 0.01)
        assertEquals(
            testShop.profit(listOf(sale)),
            testShop.queries.billProfit(sale.lines, 0.0).amount,
            0.0,
        )
        val text = String(ThermalPrinter.receipt(testShop.queries, sale), Charsets.US_ASCII)
        assertTrue(text, text.contains("5 PCS +1 free"))
    }

    /** ECC review: a receipt line left its cess out, so the lines did not add up to the total below them. */
    @Test fun aReceiptLineCountsItsCess() {
        val tobacco = Item(storeId = testShop.storeId, name = "Pan masala", openingStock = 10.0, salePrice = 100.0)
        rule.runOnUiThread { testShop.saveItem(tobacco) }
        val sale = Entry(
            type = EntryType.SALE, storeId = testShop.storeId, partyId = ravi.id,
            lines = listOf(EntryLine(tobacco.id, tobacco.name, 1.0, 100.0, 28.0, "PCS", cess = 12.0)),
        )
        val text = String(ThermalPrinter.receipt(testShop.queries, sale), Charsets.US_ASCII)
        val line = text.lines().single { it.startsWith("  1 PCS") }
        assertTrue("100 + 28 GST + 12 cess: $line", line.endsWith("140.00"))
    }

    @Test fun batchesCountTheFreePieces() {
        val med =
            Item(
                storeId = testShop.storeId, name = "Syrup", trackBatch = true, openingBatch = "B1", openingStock = 10.0,
            )
        rule.runOnUiThread { testShop.saveItem(med) }
        val e = Entry(
            type = EntryType.SALE, storeId = testShop.storeId, partyId = ravi.id,
            lines = listOf(EntryLine(med.id, med.name, 3.0, 40.0, 0.0, med.unit, batch = "B1", free = 1.0)),
        )
        rule.runOnUiThread { assertEquals(SaveResult.Ok, testShop.saveEntry(e)) }
        assertEquals(6.0, testShop.batches(med).single { it.name == "B1" }.qty, 0.0)
    }

    @Test fun theBillLineHasAFreeQuantityBox() {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") {
                    composable("x") { EntryEditScreen(nav, "SALE", "", ravi.id, soap.id, "") }
                }
            }
        }
        rule.waitForIdle()
        // Discount and free pieces wait behind one link on the line (A5).
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Discount and more"))
        rule.onNodeWithText("Discount and more").performClick()
        rule.waitForIdle()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Free qty"))
        rule.onNode(hasSetTextAction() and hasText("Free qty")).performTextInput("2")
        rule.onAllNodesWithText("Save").filter(hasClickAction()).onFirst().performClick()
        rule.waitForIdle()
        val saved = testShop.entries.single { it.type == EntryType.SALE }
        assertEquals(2.0, saved.lines.single().free, 0.0)
        assertEquals(7.0, testShop.queries.stockOf(soap.id), 0.0)
    }
}
