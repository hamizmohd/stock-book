package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.TrendsCard
import com.stockbook.app.util.Trends
import com.stockbook.app.util.buildReport
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Calendar

/**
 * Charts (docs/COMPETITORS.md, backlog 14): sales, profit, money received and purchases per month and per day.
 * The profit bars use the Profit & Loss report's own sums, so a bar always equals the report for that month.
 */
@RunWith(RobolectricTestRunner::class)
class ChartsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var soap: Item
    private val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 15, 12, 0, 0) }.timeInMillis
    private fun monthsAgo(n: Int) = Calendar.getInstance().apply {
        timeInMillis = now
        add(Calendar.MONTH, -n)
    }.timeInMillis

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            soap = Item(
                storeId = testShop.storeId,
                name = "Soap",
                salePrice = 10.0,
                purchasePrice = 6.0,
                openingStock = 500.0,
            )
            testShop.saveItem(soap)
        }
    }

    private fun bill(type: EntryType, date: Long, qty: Double, paid: Double, price: Double = 10.0) = Entry(
        type = type,
        storeId = testShop.storeId,
        date = date,
        lines = listOf(EntryLine(soap.id, soap.name, qty, price, 0.0, soap.unit)),
        paid = Paise.of(paid),
    ).also { rule.runOnUiThread { assertTrue(testShop.saveEntry(it).ok) } }

    private fun expense(date: Long, amount: Double) = Entry(
        type = EntryType.EXPENSE,
        storeId = testShop.storeId,
        date = date,
        category = "Rent",
        paid = Paise.of(amount),
    ).also { rule.runOnUiThread { assertTrue(testShop.saveEntry(it).ok) } }

    @Test fun monthByMonth() {
        bill(EntryType.SALE, monthsAgo(2), 10.0, 100.0) // ₹100 sales, ₹40 profit
        bill(EntryType.SALE, monthsAgo(0), 30.0, 50.0) // ₹300 sales, ₹120 profit, ₹50 received
        expense(monthsAgo(0), 200.0)
        bill(EntryType.PURCHASE, monthsAgo(1), 20.0, 0.0, price = 6.0)

        val q = testShop.queries
        val sales = Trends.months(q, Trends.Measure.SALES, now = now)
        assertEquals(6, sales.size)
        assertEquals((5 downTo 0).map { Trends.monthLabel(monthsAgo(it)) }, sales.map { it.label })
        assertEquals("Jul", sales.first().label)
        assertEquals("Dec", sales.last().label)
        assertEquals(listOf(0.0, 0.0, 0.0, 100.0, 0.0, 300.0), sales.map { it.value })
        assertEquals(120.0, Trends.months(q, Trends.Measure.PURCHASES, now = now)[4].value, 0.001)
        assertEquals(50.0, Trends.months(q, Trends.Measure.RECEIVED, now = now).last().value, 0.001)

        val profit = Trends.months(q, Trends.Measure.PROFIT, now = now)
        assertEquals(40.0, profit[3].value, 0.001)
        assertEquals("a month with a loss", -80.0, profit.last().value, 0.001)
        val dec = buildReport(q, "pnl", profit.last().range, "Dec")
        // The report names a loss and prints the amount lost (P6: no "NET LOSS -80"); the bar is the same 80 below 0.
        assertEquals("NET LOSS", dec.footer!![0])
        assertEquals("the bar is the report's net loss", "80.00", dec.footer!![1].replace("₹", ""))
    }

    @Test fun dayByDay() {
        val day = 86_400_000L
        bill(EntryType.SALE, now - 2 * day, 1.0, 10.0)
        bill(EntryType.SALE, now, 2.0, 20.0)
        bill(EntryType.SALES_RETURN, now, 1.0, 0.0)
        val days = Trends.days(testShop.queries, Trends.Measure.SALES, now = now)
        assertEquals(7, days.size)
        assertEquals(listOf("09", "10", "11", "12", "13", "14", "15"), days.map { it.label })
        assertEquals(listOf(0.0, 0.0, 0.0, 0.0, 10.0, 0.0, 10.0), days.map { it.value })
    }

    @Test fun theCardShowsTheChosenFigureAndHidesProfitFromStaff() {
        bill(EntryType.SALE, System.currentTimeMillis(), 3.0, 30.0)
        rule.setContent { AppTheme { TrendsCard(testShop.queries, monthly = true, showProfit = false) } }
        rule.waitForIdle()
        rule.onNodeWithText("Last 6 months").assertExists()
        rule.onNodeWithText("₹30.00").assertExists()
        rule.onNodeWithText("Profit").assertDoesNotExist()
        rule.onNodeWithText("Money received").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("₹30.00").assertExists()
    }
}
