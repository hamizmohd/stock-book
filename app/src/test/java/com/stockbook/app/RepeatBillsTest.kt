package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.EntryViewScreen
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
 * Bills repeated every week or month (docs/COMPETITORS.md, backlog 7): copies are made when the app opens, dated
 * their day, catching up missed ones; schedules are this phone's, so another phone never makes the same copy.
 */
@RunWith(RobolectricTestRunner::class)
class RepeatBillsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var tenant: Party
    private val owner = "" to ""

    private fun day(y: Int, m: Int, d: Int): Long = Calendar.getInstance().apply {
        clear()
        set(y, m - 1, d, 10, 0)
    }.timeInMillis

    private fun dayOf(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let {
        Triple(it.get(Calendar.YEAR), it.get(Calendar.MONTH) + 1, it.get(Calendar.DAY_OF_MONTH))
    }

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "", repeats = emptyList()) }
            testShop.session.user = null
            testShop.session.unlocked = true
            tenant = Party(name = "Tenant")
            testShop.saveParty(tenant)
        }
    }

    private fun rent(date: Long): Entry = Entry(
        type = EntryType.EXPENSE, storeId = testShop.storeId, date = date, paid = Paise.of(8000.0), category = "Rent",
    ).also { rule.runOnUiThread { assertEquals(SaveResult.Ok, testShop.saveEntry(it)) } }

    @Test fun monthlyRepeatsKeepTheirDayEvenAfterAShortMonth() {
        val jan31 = day(2026, 1, 31)
        assertEquals(Triple(2026, 2, 28), dayOf(RepeatBills.occurrence(jan31, true, 1)))
        assertEquals("back on the 31st, no drift", Triple(2026, 3, 31), dayOf(RepeatBills.occurrence(jan31, true, 2)))
        assertEquals(Triple(2026, 2, 7), dayOf(RepeatBills.occurrence(jan31, false, 1)))
        assertEquals(Triple(2026, 3, 31), dayOf(RepeatBills.firstAfter(jan31, true, day(2026, 3, 1))))
    }

    @Test fun dueCopiesAreMadeOnceEachCatchingUp() {
        val first = rent(day(2026, 1, 5))
        RepeatBills.set(testShop.settingsRepo, first, monthly = true, now = day(2026, 1, 6))
        assertEquals(day(2026, 2, 5), RepeatBills.of(testShop.settings, first.id)!!.next)

        // The app wasn't opened in February and March: both copies are made on 10 April, plus April's.
        val made = RepeatBills.makeDue(testShop.settingsRepo, testShop.entriesRepo, day(2026, 4, 10), owner)
        assertEquals(listOf(Triple(2026, 2, 5), Triple(2026, 3, 5), Triple(2026, 4, 5)), made.map { dayOf(it.date) })
        assertTrue("an expense keeps its amount", made.all { it.paid == Paise.of(8000.0) && it.category == "Rent" })
        assertEquals(made.size, made.map { it.numberStr }.toSet().size)
        assertEquals(day(2026, 5, 5), RepeatBills.of(testShop.settings, first.id)!!.next)
        val again = RepeatBills.makeDue(testShop.settingsRepo, testShop.entriesRepo, day(2026, 4, 10), owner)
        assertTrue("nothing more the same day", again.isEmpty())
    }

    @Test fun aRepeatedSaleStartsUnpaidAndADeletedBillStops() {
        val sale = Entry(
            type = EntryType.SALE, storeId = testShop.storeId, partyId = tenant.id, date = day(2026, 1, 1),
            charges = Paise.of(500.0), paid = Paise.of(500.0), lines = emptyList(),
        )
        rule.runOnUiThread { testShop.saveEntry(sale) }
        RepeatBills.set(testShop.settingsRepo, sale, monthly = false, now = day(2026, 1, 1))
        val made = RepeatBills.makeDue(testShop.settingsRepo, testShop.entriesRepo, day(2026, 1, 9), owner)
        assertEquals(Paise.ZERO, made.single().paid)

        rule.runOnUiThread { testShop.deleteEntry(sale.id) }
        assertTrue(RepeatBills.makeDue(testShop.settingsRepo, testShop.entriesRepo, day(2026, 3, 1), owner).isEmpty())
        assertNull("the repeat of a deleted bill is dropped", RepeatBills.of(testShop.settings, sale.id))
    }

    /**
     * ECC review: a repeated sale spent the customer's loyalty points again without taking them off, dropped TCS and
     * the round-off, and copied the IMEI numbers of pieces already sold.
     */
    @Test fun aRepeatedSaleSpendsNoPointsAndKeepsItsTaxAndRounding() {
        rule.runOnUiThread { testShop.updateSettings { it.copy(roundOff = true, pointValue = 1.0) } }
        val phone = Item(storeId = testShop.storeId, name = "Phone", openingStock = 5.0, salePrice = 999.5)
        rule.runOnUiThread { testShop.saveItem(phone) }
        val sale = Entry(
            type = EntryType.SALE, storeId = testShop.storeId, partyId = tenant.id, date = day(2026, 1, 9),
            lines = listOf(EntryLine(phone.id, "Phone", 1.0, 999.5, 0.0, "PCS", serials = "IMEI111")),
            discount = Paise.of(20.0), pointsUsed = 20.0, tcs = Paise.of(1.0),
        )
        rule.runOnUiThread { assertEquals(SaveResult.Ok, testShop.saveEntry(sale)) }
        rule.runOnUiThread { RepeatBills.set(testShop.settingsRepo, sale, true, day(2026, 1, 9)) }

        val copy = RepeatBills.makeDue(testShop.settingsRepo, testShop.entriesRepo, day(2026, 2, 9), owner).single()
        assertEquals("the points' worth is not given again", Paise.ZERO, copy.discount)
        assertEquals(0.0, copy.pointsUsed, 0.0)
        assertEquals(Paise.of(1.0), copy.tcs)
        assertEquals("999.50 + 1 TCS = 1000.50, rounded up", 1001.0, copy.billTotal.rupees(), 1e-9)
        assertEquals("each piece is sold once", "", copy.lines.single().serials)
    }

    @Test fun staffWhoMayNotMakeTheBillLeaveItForLater() {
        val first = rent(day(2026, 1, 5))
        RepeatBills.set(testShop.settingsRepo, first, monthly = true, now = day(2026, 1, 6))
        val ravi = Staff(name = "Ravi", role = Role.SALES)
        rule.runOnUiThread { testShop.session.user = ravi }
        val made = RepeatBills.makeDue(testShop.settingsRepo, testShop.entriesRepo, day(2026, 2, 6), "Ravi" to ravi.id)
        assertTrue(made.isEmpty())
        assertEquals("still due", day(2026, 2, 5), RepeatBills.of(testShop.settings, first.id)!!.next)
    }

    @Test fun theBillPageSetsTheRepeat() {
        val first = rent(System.currentTimeMillis())
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { EntryViewScreen(nav, first.id) } }
            }
        }
        rule.waitForIdle()
        // In the bill page's menu (quality pass: one labelled menu instead of a row of icons).
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Repeat every week or month").performClick()
        rule.onNodeWithText("Every month").performClick()
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertTrue(RepeatBills.of(testShop.settings, first.id)!!.monthly)
        rule.onNodeWithText("Repeats every month", substring = true).assertExists()
    }
}
