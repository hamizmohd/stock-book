package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.EntryViewModel
import com.stockbook.app.ui.EntryViewScreen
import com.stockbook.app.ui.rowDueAmount
import com.stockbook.app.util.balanceAfter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * B7: items returned from a saved bill start from what is left on it and never exceed it. B6: an unpaid bill's
 * UPI QR, and "Paid" saving the payment into the UPI bank account.
 */
@RunWith(RobolectricTestRunner::class)
class ReturnsAndUpiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var rice: Item
    private lateinit var dal: Item
    private lateinit var ravi: Party

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(language = "en", pin = "", upi = "shop@upi", businessName = "Asha Stores")
            }
            testShop.session.user = null
            testShop.session.unlocked = true
            rice = Item(storeId = testShop.storeId, name = "Rice", openingStock = 100.0, salePrice = 50.0)
            dal = Item(storeId = testShop.storeId, name = "Dal", openingStock = 100.0, salePrice = 80.0)
            testShop.saveItem(rice)
            testShop.saveItem(dal)
            ravi = Party(name = "Ravi")
            testShop.saveParty(ravi)
        }
    }

    private fun save(e: Entry): Entry {
        rule.runOnUiThread { assertTrue("${e.type} saved", testShop.saveEntry(e).ok) }
        return testShop.entry(e.id)!!
    }

    /** A sale of 10 rice with 2 free, and 5 dal. */
    private fun sale(paid: Double = 0.0) = save(
        Entry(
            type = EntryType.SALE, storeId = testShop.storeId, partyId = ravi.id,
            lines = listOf(
                EntryLine(rice.id, "Rice", 10.0, 50.0, 0.0, "PCS", free = 2.0),
                EntryLine(dal.id, "Dal", 5.0, 80.0, 0.0, "PCS"),
            ),
            paid = Paise.of(paid),
        ),
    )

    private fun returnOf(bill: Entry, vararg lines: EntryLine) = Entry(
        type = EntryType.SALES_RETURN, storeId = testShop.storeId, partyId = ravi.id, linkId = bill.id,
        lines = lines.toList(),
    )

    private fun vm(id: String) = EntryViewModel(testShop.queries, testShop.entriesRepo, { testShop.session.policy }, id)

    @Test fun aReturnStartsWithWhatIsLeftOnTheBill() {
        val bill = sale()
        assertEquals(EntryType.SALES_RETURN, Returns.kindFor(EntryType.SALE))
        assertEquals(EntryType.PURCHASE_RETURN, Returns.kindFor(EntryType.PURCHASE))
        assertNull(Returns.kindFor(EntryType.QUOTATION))
        assertEquals(bill.lines, Returns.startLines(testShop.entries, bill))
        save(returnOf(bill, EntryLine(rice.id, "Rice", 4.0, 50.0, 0.0, "PCS")))
        val left = Returns.startLines(testShop.entries, bill)
        val r = left.first { it.itemId == rice.id }
        assertEquals("billed pieces go back first", 6.0, r.qty, 1e-9)
        assertEquals("the free ones are left", 2.0, r.free, 1e-9)
        assertEquals(5.0, left.first { it.itemId == dal.id }.qty, 1e-9)
    }

    /**
     * ECC review #6: a return started with no discount, so a full return of a discounted bill gave back more than
     * was paid. It now takes the bill's discount in proportion to the lines being returned.
     */
    @Test fun aReturnTakesItsShareOfTheBillsDiscount() {
        // 10 rice at 50 (2 free) + 5 dal at 80 = 900, less 90 discount: 810 paid.
        val bill = save(sale().copy(discount = Paise.of(90.0)))
        val all = Returns.startLines(testShop.entries, bill)
        assertEquals("a full return gives back all of it", 90.0, Returns.discountShare(bill, all), 1e-9)
        val dal = all.filter { it.itemId == this.dal.id }
        assertEquals("dal was 400 of 900", 40.0, Returns.discountShare(bill, dal), 1e-9)
        val oneRice = listOf(EntryLine(rice.id, "Rice", 1.0, 50.0, 0.0, "PCS"))
        assertEquals("rounded to the paisa", 5.0, Returns.discountShare(bill, oneRice), 1e-9)
        assertEquals("no discount, none to share", 0.0, Returns.discountShare(sale(), all), 1e-9)

        val full = returnOf(bill, *all.toTypedArray()).copy(discount = Paise.of(Returns.discountShare(bill, all)))
        assertEquals("what was paid comes back", 810.0, full.billTotal.rupees(), 1e-9)
    }

    /** On the return being made, the discount follows the lines kept on it, until one is typed. */
    @Test fun theReturnFormsDiscountFollowsItsLines() {
        val bill = save(sale().copy(discount = Paise.of(90.0)))
        val start = com.stockbook.app.ui.BillStart(
            testShop.queries, EntryType.SALES_RETURN.name, "", bill.id, "", "", "",
        )
        val form = com.stockbook.app.ui.BillForm(testShop.queries, start, "", "", com.stockbook.app.ui.MoneyPreset())
        assertEquals("starts with the whole discount", "90", form.discount)
        form.lines.removeAt(form.lines.indexOfFirst { it.itemId == dal.id })
        form.followReturnDiscount(form.draft("r-1", "", "").lines)
        assertEquals("rice was 500 of 900", "50", form.discount)
        form.discount = "20"
        form.discountTyped = true
        form.followReturnDiscount(emptyList())
        assertEquals("a typed discount is kept", "20", form.discount)
    }

    /** With GST the share is worked out on what the lines came to with their GST, as the discount was. */
    @Test fun theShareCountsGst() {
        val bill = save(
            Entry(
                type = EntryType.SALE, storeId = testShop.storeId, partyId = ravi.id,
                lines = listOf(
                    EntryLine(rice.id, "Rice", 1.0, 100.0, 18.0, "PCS"),
                    EntryLine(dal.id, "Dal", 1.0, 100.0, 0.0, "PCS"),
                ),
                discount = Paise.of(21.8),
            ),
        )
        assertEquals("rice was 118 of 218", 11.8, Returns.discountShare(bill, bill.lines.take(1)), 1e-9)
    }

    @Test fun aReturnNeverTakesBackMoreThanTheBillHad() {
        val bill = sale()
        save(returnOf(bill, EntryLine(rice.id, "Rice", 4.0, 50.0, 0.0, "PCS")))
        val tooMany = returnOf(bill, EntryLine(rice.id, "Rice", 9.0, 50.0, 0.0, "PCS"))
        val problem = Returns.problem(testShop.entries, bill, tooMany)
        assertEquals("Only 8 of Rice is left to return on bill ${bill.numberStr}", problem)
        val r = BillRules.check(testShop.queries, testShop.settings, tooMany, null, bill)
        assertTrue("refused when saving", r is BillRules.Result.Stop)
        val notOnBill = returnOf(bill, EntryLine("sugar", "Sugar", 1.0, 40.0, 0.0, "PCS"))
        assertEquals("Sugar is not on bill ${bill.numberStr}", Returns.problem(testShop.entries, bill, notOnBill))
        val rest = returnOf(bill, EntryLine(rice.id, "Rice", 8.0, 50.0, 0.0, "PCS"))
        assertNull(Returns.problem(testShop.entries, bill, rest))
    }

    @Test fun editingAReturnCountsEverythingButItself() {
        val bill = sale()
        val first = save(returnOf(bill, EntryLine(rice.id, "Rice", 10.0, 50.0, 0.0, "PCS")))
        val edited = first.copy(lines = listOf(EntryLine(rice.id, "Rice", 12.0, 50.0, 0.0, "PCS")))
        assertNull("its own 10 don't count against it", Returns.problem(testShop.entries, bill, edited))
        val r = BillRules.check(
            testShop.queries, testShop.settings,
            edited.copy(
                lines = listOf(
                    EntryLine(rice.id, "Rice", 13.0, 50.0, 0.0, "PCS"),
                ),
            ),
            first, null,
        )
        assertTrue("an edit is checked against the bill it was made from", r is BillRules.Result.Stop)
    }

    /** Found on the phone: a return put on hold and picked up again lost its bill, so it took back more than was left. */
    @Test fun aHeldReturnStaysLinkedToItsBill() {
        val bill = sale()
        save(returnOf(bill, EntryLine(rice.id, "Rice", 10.0, 50.0, 0.0, "PCS")))
        val held = returnOf(bill, EntryLine(rice.id, "Rice", 3.0, 50.0, 0.0, "PCS"))
        rule.runOnUiThread { assertTrue(HeldBills.hold(testShop.settingsRepo, held)) }
        val start = com.stockbook.app.ui.BillStart(
            testShop.queries, EntryType.SALES_RETURN.name, "", "", "", "", held.id,
        )
        assertNull("picked up from hold, not opened from the bill", start.madeFrom)
        assertEquals("still checked against its bill", bill.id, start.source?.id)
        assertTrue(start.returning)
        val form = com.stockbook.app.ui.BillForm(testShop.queries, start, "", "", com.stockbook.app.ui.MoneyPreset())
        assertEquals("typed as held", 3.0, form.lines.single().qty.toDouble(), 1e-9)
        assertEquals("saved against its bill", bill.id, form.draft(held.id, "", "").linkId)
        val r = BillRules.check(testShop.queries, testShop.settings, held, null, start.source)
        assertTrue("3 rice when only 2 are left is refused", r is BillRules.Result.Stop)
    }

    @Test fun theBillOffersReturnOnlyWhileSomethingIsLeft() {
        val bill = sale()
        assertEquals(EntryType.SALES_RETURN, vm(bill.id).state!!.returnAs)
        save(
            returnOf(
                bill,
                EntryLine(rice.id, "Rice", 12.0, 50.0, 0.0, "PCS"),
                EntryLine(dal.id, "Dal", 5.0, 80.0, 0.0, "PCS"),
            ),
        )
        assertNull("all returned", vm(bill.id).state!!.returnAs)
        val another = sale()
        rule.runOnUiThread { testShop.session.user = Staff(name = "Viewer", pin = "1", role = Role.VIEWER) }
        assertNull("a viewer can't make returns", vm(another.id).state!!.returnAs)
    }

    @Test fun anUnpaidBillsUpiQrRecordsThePaymentInTheUpiBank() {
        val bill = sale(paid = 100.0) // 900 billed, 800 still due
        val vm = vm(bill.id)
        val link = vm.upiForDue()!!
        assertTrue(link, link.contains("pa=shop%40upi") && link.contains("am=800.00"))
        assertEquals(SaveResult.Ok, rule.runOnUiThread<SaveResult> { vm.receiveByUpi() })
        val pay = testShop.entries.single { it.type == EntryType.PAYMENT_IN }
        assertEquals(Paise.of(800.0), pay.paid)
        assertEquals("UPI", pay.mode)
        assertEquals(AccountType.BANK, testShop.account(pay.accountId)!!.type)
        assertEquals(0.0, vm.state!!.stillDue, 1e-9)
        assertNull("nothing due, no QR", vm.upiForDue())
        assertTrue(vm.receiveByUpi() is SaveResult.Denied)
        rule.runOnUiThread { testShop.updateSettings { it.copy(upi = "") } }
        assertNull("no UPI ID, no QR", vm(sale().id).upiForDue())
    }

    /** Ravi's unpaid ₹500 rice bill from last week, and today's ₹400 dal bill. */
    private fun twoUnpaidBills(): Pair<Entry, Entry> {
        val week = 7 * 86_400_000L
        val now = System.currentTimeMillis()
        val older = save(
            Entry(
                type = EntryType.SALE, storeId = testShop.storeId, partyId = ravi.id, date = now - week,
                lines = listOf(EntryLine(rice.id, "Rice", 10.0, 50.0, 0.0, "PCS")),
            ),
        )
        val newer = save(
            Entry(
                type = EntryType.SALE, storeId = testShop.storeId, partyId = ravi.id, date = now,
                lines = listOf(EntryLine(dal.id, "Dal", 5.0, 80.0, 0.0, "PCS")),
            ),
        )
        return older to newer
    }

    /** Found on the phone: a receipt from weeks ago printed today's balance as "Balance after this". */
    @Test fun aReceiptShowsTheBalanceJustAfterThatPayment() {
        val (older, newer) = twoUnpaidBills()
        fun payment(amount: Double, at: Long) = save(
            Entry(
                type = EntryType.PAYMENT_IN, storeId = testShop.storeId, partyId = ravi.id, date = at,
                accountId = CASH_ACCOUNT, paid = Paise.of(amount),
            ),
        )
        val first = payment(300.0, older.date + 1)
        val later = payment(100.0, newer.date + 1)
        assertEquals("500 owed, 300 paid", 200.0, balanceAfter(testShop.queries, ravi, first), 1e-9)
        assertEquals("then 400 more, 100 paid", 500.0, balanceAfter(testShop.queries, ravi, later), 1e-9)
        assertEquals(500.0, testShop.queries.partyBalance(ravi), 1e-9)
    }

    /** Found on the phone: the QR's payment cleared an older bill first, so the bill paid by QR still showed due. */
    @Test fun theQrOnABillPaysThatBillNotAnOlderOne() {
        val (older, newer) = twoUnpaidBills()
        val vm = vm(newer.id)
        assertEquals(400.0, vm.state!!.stillDue, 1e-9)
        assertEquals(SaveResult.Ok, rule.runOnUiThread<SaveResult> { vm.receiveByUpi() })
        val pay = testShop.entries.single { it.type == EntryType.PAYMENT_IN }
        assertEquals("against the bill it was paid on", newer.id, pay.linkId)
        assertEquals("the bill paid by QR is paid", 0.0, vm.state!!.stillDue, 1e-9)
        assertEquals("the older bill is still due", 500.0, vm(older.id).state!!.stillDue, 1e-9)
        assertEquals(500.0, testShop.queries.partyBalance(ravi), 1e-9)
        // The entry lists say the same: no "Due" on the paid bill, the older one still due.
        assertEquals(0.0, rowDueAmount(testShop.queries, testShop.entry(newer.id)!!, null), 1e-9)
        assertEquals(500.0, rowDueAmount(testShop.queries, testShop.entry(older.id)!!, null), 1e-9)
    }

    @Test fun receivePaymentOnABillStartsAgainstThatBillForWhatIsDue() {
        val (_, newer) = twoUnpaidBills()
        val start = com.stockbook.app.ui.BillStart(
            testShop.queries, EntryType.PAYMENT_IN.name, "", newer.id, "", "", "",
        )
        val form = com.stockbook.app.ui.BillForm(testShop.queries, start, "", "", com.stockbook.app.ui.MoneyPreset())
        assertEquals(ravi.id, form.party)
        assertEquals("what is due on this bill, not the party's ₹900", 400.0, form.paid.toDouble(), 1e-9)
        val draft = form.draft("pay-1", "", "")
        assertEquals(newer.id, draft.linkId)
        assertTrue("a payment has no items", draft.lines.isEmpty())
        assertEquals("nor the bill's discount or charges", Paise.ZERO, draft.discount)
        assertEquals(Paise.ZERO, draft.charges)
    }

    @Test fun theBillPageShowsTheQrAndPaidSavesIt() {
        val bill = sale()
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { EntryViewScreen(nav, bill.id) } }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Show UPI QR").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Tap Money received only after", substring = true).assertExists()
        rule.onNodeWithText("Money received").performClick()
        rule.waitForIdle()
        assertEquals(Paise.of(900.0), testShop.entries.single { it.type == EntryType.PAYMENT_IN }.paid)
        rule.onNodeWithText("Show UPI QR").assertDoesNotExist()
    }
}
