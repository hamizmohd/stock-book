package com.stockbook.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.*
import com.stockbook.app.util.REPORT_KINDS
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Taps through the real app screens like a user would, on a simulated phone. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class UiFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val now = System.currentTimeMillis()
    private lateinit var rice: Item
    private lateinit var med: Item
    private lateinit var ravi: Party

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(businessName = "Test Shop", state = "Madhya Pradesh", upi = "shop@upi", pin = "")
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
                    gst = 5.0,
                    wholesalePrice = 140.0,
                )
            med =
                Item(
                    storeId = testShop.storeId,
                    name = "Paracetamol",
                    openingStock = 10.0,
                    purchasePrice = 1.0,
                    salePrice = 2.0,
                    trackBatch = true,
                    openingBatch = "A1",
                    openingExpiry = now + 10 * 86_400_000L,
                )
            testShop.saveItem(rice)
            testShop.saveItem(med)
            ravi =
                Party(
                    name = "Ravi Kirana",
                    type = PartyType.CUSTOMER,
                    state = "Madhya Pradesh",
                    creditDays = 15,
                    wholesale = true,
                )
            testShop.saveParty(ravi)
            testShop.saveEntry(
                Entry(
                    type = EntryType.SALE,
                    storeId = testShop.storeId,
                    partyId = ravi.id,
                    lines = listOf(EntryLine(rice.id, rice.name, 2.0, 140.0, 5.0, "PCS")),
                    paid = Paise.of(100.0),
                    dueDate = now + 15 * 86_400_000L,
                ),
            )
            testShop.saveStore(Store(name = "Godown 2"))
        }
        rule.waitForIdle()
    }

    private fun node(text: String, substring: Boolean = false) =
        rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).onFirst()
    private fun exists(text: String, substring: Boolean = false) =
        rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Runs the click action of the nearest clickable parent of the text (works inside sheets and dialogs too). */
    private fun click(text: String, substring: Boolean = false, last: Boolean = false) {
        if (!exists(text, substring)) scrollTo(text, substring)
        step("click $text")
        // first match that sits inside something clickable (skips plain headings with the same words)
        val found = rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes()
        val target = (if (last) found.reversed() else found).firstNotNullOfOrNull { start ->
            var n: SemanticsNode? = start
            while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
            n
        } ?: error("'$text' is not clickable")
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action!!.invoke() }
        rule.waitForIdle()
    }

    /** The round button on the Entries tab that opens every kind of entry (labelled "New entry" for TalkBack). */
    private fun newEntry() {
        step("click New Entry")
        rule.onAllNodesWithContentDescription("New entry").onFirst().performClick()
        rule.waitForIdle()
    }

    private fun scrollTo(text: String, substring: Boolean = false) {
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text, substring = substring))
        rule.waitForIdle()
    }
    private fun step(s: String) {
        File("build/ui-steps.txt").appendText(s + System.lineSeparator())
    }
    private fun see(text: String, substring: Boolean = false) {
        step("see $text")
        if (!exists(text, substring)) runCatching { scrollTo(text, substring) }
        assertTrue("expected to see '$text'", exists(text, substring))
    }

    /** Types [pin] on the lock screen: it is checked off the screen's thread, so this waits (up to 10 s) to get in. */
    private fun unlockWith(pin: String) {
        pin.forEach { click(it.toString()) }
        rule.waitUntil(10_000) { !exists("enter your PIN", substring = true) }
    }

    private fun type(label: String, value: String) {
        rule.onAllNodes(hasSetTextAction() and hasText(label, substring = true)).onFirst().performTextInput(value)
        rule.waitForIdle()
    }
    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }
    private fun tab(name: String) {
        rule.onAllNodesWithText(name).filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    @Test fun homeTabsAndCards() {
        see("Test Shop")
        see("Sales today")
        see("Sale")
        see("Purchase")
        see("Cash in hand")
        see("1 batch expires within 30 days")
        tab("Items")
        see("Rice Bag")
        see("Paracetamol")
        tab("Parties")
        see("Ravi Kirana")
        see("Total to receive")
        tab("Entries")
        see("Sale")
        see("S-1 · ", substring = true)
        tab("Settings")
        see("Cash & Bank")
        see("Staff & roles")
        see("Thermal printer", false)
    }

    @Test fun homeActivityIsOneShortCardWithTheRestBehindMoreDetails() {
        see("Total sales")
        see("Profit")
        assertFalse("stock in and out wait behind More details", exists("Total stock in"))
        click("More details")
        see("Total stock in")
        see("Total stock out")
        click("Fewer details")
        assertFalse(exists("Total stock in"))
    }

    @Test fun addItemThenSellItWithBatchAndViewBill() {
        tab("Items")
        click("Add item")
        type("Item name *", "Sugar")
        click("Save")
        see("Sugar")
        click("Paracetamol")
        click("Stock Out")
        click("Sale")
        see("New Sale")
        see("Batch (earliest expiry first)")
        see("A1", substring = true)
        click("Save & View Bill")
        see("BILL OF SUPPLY")
        see("Batch A1", substring = true)
        assertEquals(9.0, testShop.stockOf(med.id), 1e-9)
    }

    @Test fun quickSaleAndBackAsksBeforeLosingTheBill() {
        val salesBefore = testShop.entries.count { it.type == EntryType.SALE }
        tab("Entries")
        newEntry()
        click("Sale", last = true)
        // A new bill offers its items right away: one tap adds one.
        click("Rice Bag")
        assertTrue("the item is on the bill", exists("Total (1 item", substring = true))
        back()
        assertTrue("Back asks first", exists("Discard changes?"))
        click("Cancel")
        assertTrue("still on the bill", exists("Save"))
        click("Save")
        assertEquals("one new sale", salesBefore + 1, testShop.entries.count { it.type == EntryType.SALE })
    }

    @Test fun fiveItemCashSaleTakesAtMostTwelveTaps() {
        val extra = listOf("Sugar", "Lentils", "Oil").map { name ->
            Item(storeId = testShop.storeId, name = name, openingStock = 10.0, salePrice = 10.0)
        }
        rule.runOnUiThread { extra.forEach(testShop::saveItem) }
        rule.waitForIdle()
        val before = testShop.entries.map { it.id }.toSet()
        var taps = 0
        fun tap(action: () -> Unit) {
            action()
            taps++
        }

        tap { tab("Entries") }
        tap { newEntry() }
        tap { click("Sale", last = true) }
        tap { click("Add items") }
        val pickerOrder = (listOf(rice, med) + extra).sortedWith(
            compareByDescending<Item> { it.id == rice.id }.thenBy { it.name.lowercase() },
        )
        pickerOrder.forEachIndexed { index, item ->
            val tag = "add-${item.id}"
            rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToIndex(index)
            rule.waitForIdle()
            tap { rule.onNodeWithTag(tag).performClick() }
        }
        tap { click("Add 5 items", substring = true) }
        tap { click("Save") }

        assertTrue("five-item sale took $taps taps", taps <= 12)
        val saved = testShop.entries.single { it.type == EntryType.SALE && it.id !in before }
        assertEquals(5, saved.lines.size)
        assertEquals(Paise.of(190.0), saved.billTotal)
    }

    @Test fun newItemFormIsShortAndAsksBeforeLosingTypedText() {
        tab("Items")
        click("Add item")
        assertFalse("extra fields wait behind More details", exists("Low stock alert qty"))
        click("More details", substring = true)
        assertTrue(exists("Low stock alert qty"))
        type("Item name", "Sugar")
        back()
        assertTrue("Back asks first", exists("Discard changes?"))
        click("Discard")
        assertFalse(testShop.items.any { it.name == "Sugar" })
    }

    @Test fun settingsSearchShowsOnlyMatchingRows() {
        tab("Settings")
        see("Cash & Bank")
        type("Search settings", "staff")
        assertTrue("matching row stays", exists("Staff & roles"))
        assertFalse("other rows hide", exists("Cash & Bank"))
    }

    @Test fun everyEntryTypeEditorOpens() {
        val types =
            listOf(
                "Purchase", "Sales Return", "Stock In", "Sale", "Delivery Challan", "Purchase Return", "Stock Out",
                "Transfer to store", "Sales Order", "Purchase Order", "Quotation", "Payment In", "Payment Out",
                "Expense", "Other Income",
                "Cash / Bank Transfer",
            )
        for (t in types) {
            tab("Entries")
            newEntry()
            click(t, last = true) // the option in the sheet, not an entry in the list behind it
            assertTrue("editor for $t", exists("Save"))
            back()
            rule.waitForIdle()
        }
    }

    @Test fun expenseUpdatesCash() {
        click("Expense") // quick action on the home screen opens the expense form directly
        click("Rent")
        type("Amount paid *", "250")
        click("Save")
        assertEquals(
            1,
            testShop.entries.count {
                it.type == EntryType.EXPENSE && it.category == "Rent" &&
                    it.paid == Paise.of(250.0)
            },
        )
        see("-₹150.00", substring = true) // cash: +100 from the seeded sale, -250 rent
    }

    @Test fun billViewForExistingSaleAndConvertChallan() {
        val sale = testShop.entries.first()
        rule.runOnUiThread {
            testShop.saveEntry(
                Entry(
                    type = EntryType.DELIVERY_CHALLAN,
                    storeId = testShop.storeId,
                    partyId = ravi.id,
                    lines = listOf(EntryLine(rice.id, rice.name, 3.0, 140.0, 5.0, "PCS")),
                ),
            )
        }
        tab("Entries")
        click(sale.numberStr + " · ", substring = true)
        see("TAX INVOICE")
        see("Payment due by", substring = true)
        see("Scan with any UPI app", substring = true)
        back()
        click("DC-1 · ", substring = true)
        click("Make a sale bill from the challan")
        click("Save")
        assertEquals(
            EntryType.CHALLAN_BILLED,
            testShop.entries.first {
                it.number == 1 && it.type.prefix == "DC-"
            }.type,
        )
        assertEquals(20.0 - 2 - 3, testShop.stockOf(rice.id), 1e-9)
    }

    @Test fun settingsScreensAndReportsOpen() {
        tab("Settings")
        click("Cash & Bank")
        see("Cash in Hand")
        see("Match with bank statement")
        click("Match Bank Account statement")
        see("Bank reconciliation")
        see("Import statement")
        back()
        back()
        click("Staff & roles")
        see("Staff share this phone")
        back()
        click("Manage stores / godowns")
        see("Godown 2")
        back()
        click("Bill Settings")
        see("Business information")
        back()
        click("Manage categories")
        back()
        tab("Settings")
        click("Reports")
        val titles = REPORT_KINDS.filter { it.shownFor(testShop.queries) }.map { it.title }
        for (t in titles) {
            click(t)
            see(t.substringBefore(" /").substringBefore(" (").take(14), substring = true)
            back()
        }
    }

    @Test fun overdueReminderAsksForMissingPhoneWithoutClaimingItWasSent() {
        rule.runOnUiThread {
            testShop.saveEntry(
                Entry(
                    type = EntryType.SALE, storeId = testShop.storeId, partyId = ravi.id,
                    date = now - 10 * 86_400_000L, dueDate = now - 5 * 86_400_000L,
                    lines = listOf(EntryLine(rice.id, rice.name, 1.0, 150.0, 0.0, rice.unit)),
                ),
            )
        }
        rule.waitForIdle()
        tab("Settings")
        click("Reports")
        click("Overdue Bills")
        click("Remind overdue parties")
        see("Ravi Kirana")
        see("Opening WhatsApp does not confirm the message was sent.")
        click("WhatsApp reminder")
        see("Phone")
        type("Phone", "9876543210")
        click("Save")
        assertEquals("9876543210", testShop.party(ravi.id)?.phone)
    }

    @Test fun partyAndItemDetails() {
        tab("Parties")
        click("Ravi Kirana")
        see("You will receive")
        see("Payment In")
        back()
        tab("Items")
        click("Paracetamol")
        see("Batches")
        see("Remaining stock")
    }

    @Test fun staffLoginRestrictsScreens() {
        rule.runOnUiThread {
            testShop.updateSettings { it.copy(pin = "1234") }
            testShop.saveStaff(Staff(name = "Ramesh", pin = "1111", role = Role.SALES))
            testShop.session.lock()
        }
        rule.waitForIdle()
        see("Owner or staff: enter your PIN")
        unlockWith("1111")
        see("Sale")
        assertTrue("no money figures", !exists("Cash in hand") && !exists("Money in"))
        assertTrue("no purchase shortcut", !exists("Purchase"))
        click("More")
        assertTrue("sales operator may only add sales returns", exists("Sales Return") && !exists("Purchase"))
        back()
        tab("Settings")
        see("Logged in as")
        see("Ramesh")
        click("Lock app / switch user")
        unlockWith("1234")
        see("Cash in hand")
    }
}
