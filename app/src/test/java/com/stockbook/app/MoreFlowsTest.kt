package com.stockbook.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Second round: bank reconciliation, payments, transfers, settings that save, and every PDF / CSV the app makes. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class MoreFlowsTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val now = System.currentTimeMillis()
    private val day = 86_400_000L
    private lateinit var rice: Item
    private lateinit var ravi: Party

    @Before fun seed() {
        rule.runOnUiThread {
            Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            Db.updateSettings {
                it.copy(businessName = "Test Shop", state = "Madhya Pradesh", upi = "shop@upi", pin = "")
            }
            Session.user = null
            Session.unlocked = true
            rice =
                Item(
                    storeId = Db.storeId,
                    name = "Rice Bag",
                    openingStock = 20.0,
                    purchasePrice = 100.0,
                    salePrice = 150.0,
                    gst = 5.0,
                    hsn = "1006",
                )
            Db.saveItem(rice)
            ravi =
                Party(
                    name = "Ravi Kirana",
                    type = PartyType.CUSTOMER,
                    state = "Gujarat",
                    gstin = "24ABCDE1234F1Z5",
                    creditDays = 10,
                )
            Db.saveParty(ravi)
            Db.saveStore(Store(name = "Godown 2"))
        }
        rule.waitForIdle()
    }

    private fun exists(t: String, sub: Boolean = false) =
        rule.onAllNodesWithText(t, substring = sub, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun scrollTo(t: String, sub: Boolean = false) {
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(t, substring = sub))
        rule.waitForIdle()
    }
    private fun see(t: String, sub: Boolean = false) {
        if (!exists(t, sub)) runCatching { scrollTo(t, sub) }
        assertTrue("expected to see '$t'", exists(t, sub))
    }
    private fun click(t: String, sub: Boolean = false, last: Boolean = false) {
        if (!exists(t, sub)) scrollTo(t, sub)
        val found = rule.onAllNodesWithText(t, substring = sub, useUnmergedTree = true).fetchSemanticsNodes()
        val target = (if (last) found.reversed() else found).firstNotNullOfOrNull { s ->
            var n: SemanticsNode? = s
            while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
            n
        } ?: error("'$t' is not clickable")
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action!!.invoke() }
        rule.waitForIdle()
    }
    private fun type(label: String, v: String) {
        rule.onAllNodes(hasSetTextAction() and hasText(label, substring = true)).onFirst().performTextReplacement(v)
        rule.waitForIdle()
    }
    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }
    private fun tab(n: String) {
        rule.onAllNodesWithText(n).filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }
    private fun clickDesc(d: String) {
        rule.onAllNodesWithContentDescription(d).onFirst().performClick()
        rule.waitForIdle()
    }

    @Test fun paymentInFromPartyPageReducesBalance() {
        rule.runOnUiThread {
            Db.saveEntry(
                Entry(
                    type = EntryType.SALE,
                    storeId = Db.storeId,
                    partyId = ravi.id,
                    lines = listOf(EntryLine(rice.id, rice.name, 2.0, 150.0, 5.0, "PCS")),
                    igst = true,
                ),
            )
        }
        tab("Parties")
        click("Ravi Kirana")
        see("You will receive")
        click("Payment In", last = true)
        type("Amount received *", "100")
        click("Save")
        assertEquals(315.0 - 100.0, Db.partyBalance(Db.party(ravi.id)!!), 1e-9)
    }

    @Test fun doubleTapOnSaveMakesOneEntry() {
        tab("Entries")
        click("New Entry")
        click("Expense", last = true)
        type("Amount paid *", "99")
        val save = rule.onAllNodesWithText("Save", useUnmergedTree = true).fetchSemanticsNodes().firstNotNullOf { st ->
            var n: SemanticsNode? = st
            while (n != null && !n.config.contains(SemanticsActions.OnClick)) {
                n = n.parent
            }
            n
        }
        rule.runOnUiThread {
            save.config[SemanticsActions.OnClick].action!!.invoke()
            save.config[SemanticsActions.OnClick].action!!.invoke()
        }
        rule.waitForIdle()
        assertEquals(1, Db.entries.count { it.type == EntryType.EXPENSE })
    }

    @Test fun cashToBankTransfer() {
        tab("Entries")
        click("New Entry")
        click("Cash / Bank Transfer", last = true)
        type("Amount to move *", "500")
        click("Save")
        assertEquals(-500.0, Db.accountBalance(Db.account(CASH_ACCOUNT)!!), 1e-9)
        assertEquals(500.0, Db.accountBalance(Db.account(BANK_ACCOUNT)!!), 1e-9)
    }

    @Test fun stockTransferToGodown() {
        tab("Items")
        click("Rice Bag")
        click("Stock Out")
        click("Transfer to Store", last = true)
        type("Qty", "4")
        click("Save")
        assertEquals(16.0, Db.stockOf(rice.id), 1e-9)
        val g = Db.stores.first { it.name == "Godown 2" }
        assertEquals(4.0, Db.stockOf(Db.items.first { it.storeId == g.id }.id), 1e-9)
    }

    @Test fun bankReconciliationEndToEnd() {
        rule.runOnUiThread {
            Db.saveEntry(
                Entry(
                    type = EntryType.PAYMENT_IN,
                    storeId = Db.storeId,
                    partyId = ravi.id,
                    paid = Paise.of(5000.0),
                    accountId = BANK_ACCOUNT,
                    date =
                    now - day,
                ),
            )
            Db.addBankLines(
                listOf(
                    BankLine(
                        accountId = BANK_ACCOUNT,
                        date = now,
                        desc = "UPI-RAVI KIRANA-123",
                        amount = Paise.of(5000.0),
                    ),
                    BankLine(
                        accountId = BANK_ACCOUNT,
                        date = now,
                        desc = "SMS ALERT CHARGES",
                        amount = Paise.of(-17.70),
                    ),
                ),
            )
            BankImport.autoMatch(Db.queries, Db.bankRepo, BANK_ACCOUNT)
        }
        tab("Settings")
        click("Cash & Bank")
        click("Reconcile Bank Account", sub = true)
        see("Bank Reconciliation")
        see("To check (1)")
        see("SMS ALERT CHARGES")
        click("Add to books")
        click("Expense", last = true)
        see("New Expense")
        click("Bank Charges")
        click("Save")
        assertEquals(2, Db.bankLines.count { it.matched })
        assertEquals(17.70, Db.entries.first { it.type == EntryType.EXPENSE }.paid.rupees(), 1e-9)
        assertEquals(BANK_ACCOUNT, Db.entries.first { it.type == EntryType.EXPENSE }.accountId)
        see("Everything is matched ✓")
    }

    @Test fun addPartyWithAllFieldsAndEditItem() {
        tab("Parties")
        click("Add Party")
        type("Party name *", "Meena Stores")
        type("Mobile number", "9876500033")
        click("More details", sub = true) // address, GST and credit wait behind More details on a new party
        type("Credit days", "7")
        click("Wholesale party")
        click("Save")
        val m = Db.parties.first { it.name == "Meena Stores" }
        assertEquals(7, m.creditDays)
        assertTrue(m.wholesale)
        assertEquals("9876500033", m.phone)
        tab("Items")
        click("Rice Bag")
        clickDesc("Edit")
        type("Wholesale price", "140")
        click("Track batch & expiry")
        click("Save")
        val r = Db.item(rice.id)!!
        assertEquals(140.0, r.wholesalePrice, 1e-9)
        assertTrue(r.trackBatch)
    }

    @Test fun businessSettingsSave() {
        tab("Settings")
        click("Bill Settings")
        type("Business name", "Gupta Mart")
        type("UPI ID", "gupta@upi")
        click("Save")
        assertEquals("Gupta Mart", Db.settings.businessName)
        assertEquals("gupta@upi", Db.settings.upi)
    }

    @org.junit.Ignore("Robolectric has no PdfDocument; bill PDFs are checked on a phone")
    @Test
    fun billPdfForEveryEntryType() {
        val ctx = rule.activity
        val lines = listOf(EntryLine(rice.id, rice.name, 2.0, 150.0, 5.0, "PCS", 10.0, "B1", now + 30 * day))
        for (t in EntryType.entries) {
            val e =
                Entry(
                    type = t, storeId = Db.storeId, partyId = if (t.usesParty) ravi.id else null,
                    lines = if (t.noItems) emptyList() else lines,
                    paid = Paise.of(100.0), accountId = BANK_ACCOUNT,
                    toAccountId = if (t == EntryType.CONTRA) CASH_ACCOUNT else null,
                    category = if (t.usesCategory) "Rent" else "",
                    igst = true, dueDate = now + day, remark = "Test remark", number = 1,
                )
            val f = billPdf(Db.queries, ctx, e)
            assertTrue("$t pdf", f.exists() && f.length() > 500)
        }
    }

    @Test fun everyReportCsvAndThermalReceipt() {
        val ctx = rule.activity
        rule.runOnUiThread {
            Db.saveEntry(
                Entry(
                    type = EntryType.SALE,
                    storeId = Db.storeId,
                    partyId = ravi.id,
                    lines = listOf(EntryLine(rice.id, rice.name, 2.0, 150.0, 5.0, "PCS")),
                ),
            )
        }
        for (k in REPORT_KINDS) {
            val r = buildReport(Db.queries, k.key, Period.ALL.range(), "All time")
            assertTrue("${k.key} csv", reportCsv(ctx, r).readText().lines().first().isNotBlank())
        }
        // thermal receipt bytes for a sale with QR
        val e = Db.entries.first()
        assertTrue(ThermalPrinter.receipt(Db.queries, e).size > 100)
    }

    @Test fun fullZipBackupRestoresDataAndPhotos() {
        val photo = File(
            Db.imagesDir.apply {
                mkdirs()
            },
            "${rice.id}.jpg",
        ).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val zip = AutoBackup.fullZip(Db)
        rule.runOnUiThread { Db.deleteItem(rice.id) }
        assertTrue(!photo.exists() && Db.items.isEmpty())
        rule.runOnUiThread { AutoBackup.restoreAny(Db, zip) }
        assertEquals("Rice Bag", Db.items.single().name)
        assertTrue(photo.exists())
        assertEquals(4, photo.readBytes().size)
        // a plain .json backup still restores
        rule.runOnUiThread { AutoBackup.restoreAny(Db, Db.toJson().toString().toByteArray()) }
        assertEquals(1, Db.items.size)
    }

    @Test fun autoBackupWritesAFile() {
        val ctx = rule.activity
        rule.runOnUiThread { assertNull(AutoBackup.runNow(Db, ctx)) }
        assertTrue(AutoBackup.list(ctx).isNotEmpty())
        Db.restore(AutoBackup.list(ctx).first().readText())
        assertEquals("Rice Bag", Db.items.first().name)
    }
}
