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
import com.stockbook.app.util.EWayBill
import com.stockbook.app.util.Period
import com.stockbook.app.util.TallyExport
import com.stockbook.app.util.billTitle
import com.stockbook.app.util.buildReport
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * GST extras (docs/COMPETITORS.md, backlog 5): a party's shipping address, proforma invoices (quotations numbered
 * PI-) and reverse-charge purchases (the GST is the shop's to pay, not the supplier's to charge).
 */
@RunWith(RobolectricTestRunner::class)
class GstExtrasTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var cement: Item
    private lateinit var supplier: Party

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(language = "en", pin = "", roundOff = false, state = "Madhya Pradesh", deviceId = "")
            }
            testShop.session.user = null
            testShop.session.unlocked = true
            cement = Item(
                storeId = testShop.storeId, name = "Cement", gst = 18.0, openingStock = 50.0, purchasePrice = 100.0,
            )
            testShop.saveItem(cement)
            supplier = Party(
                name = "Lorry Transport", type = PartyType.SUPPLIER, state = "Madhya Pradesh", address = "Indore",
                shipAddress = "Site 4, Dewas Road",
            )
            testShop.saveParty(supplier)
        }
    }

    private fun purchase(reverseCharge: Boolean): Entry = Entry(
        type = EntryType.PURCHASE, storeId = testShop.storeId, partyId = supplier.id, reverseCharge = reverseCharge,
        lines = listOf(EntryLine(cement.id, cement.name, 10.0, 100.0, 18.0, cement.unit)),
    ).also { rule.runOnUiThread { assertEquals(SaveResult.Ok, testShop.saveEntry(it)) } }

    @Test fun keptInTheFilesOnlyWhenUsed() {
        assertEquals("Site 4, Dewas Road", Party.from(supplier.toJson()).shipAddress)
        assertFalse(Party(name = "A").toJson().has("shipAddress"))
        val e = Entry(proforma = true, reverseCharge = true)
        val back = Entry.from(e.toJson())
        assertTrue(back.proforma && back.reverseCharge)
        assertFalse(Entry().toJson().has("proforma"))
        assertFalse(Entry().toJson().has("reverseCharge"))
    }

    @Test fun aReverseChargePurchaseOwesTheSupplierNoGst() {
        val bill = purchase(reverseCharge = true)
        assertEquals("the supplier is owed the goods only", 1000.0, bill.billTotal.rupees(), 0.0)
        assertEquals(180.0, bill.tax.rupees(), 0.0)
        assertEquals(-1000.0, testShop.queries.partyBalance(supplier), 0.0)
        assertEquals(1180.0, purchase(reverseCharge = false).billTotal.rupees(), 0.0)

        val r = buildReport(testShop.queries, "gstr3b", Period.ALL.range(), "")
        val rcm = r.rows.single { it[0].startsWith("3.1(d)") }
        assertEquals("180.00", rcm.last())
        // Payable: 0 on sales + 180 on reverse charge - 360 input credit (both purchases).
        assertEquals("-180.00", r.footer!!.last())

        val v = TallyExport.vouchers(testShop.queries, listOf(bill)).single { it.type == "Purchase" }
        assertEquals("debits equal credits", 0.0, v.lines.sumOf { it.amount }, 0.001)
        assertEquals(-180.0, v.lines.single { it.ledger == TallyExport.RCM_PAYABLE }.amount, 0.0)
        assertTrue("no round-off fudge", v.lines.none { it.ledger == TallyExport.ROUND })
    }

    @Test fun gstr3bKeepsNilRatedSalesAndPurchasesOutOfTheTaxableRows() {
        val dal = Item(storeId = testShop.storeId, name = "Toor Dal (loose)", gst = 0.0, openingStock = 50.0)
        rule.runOnUiThread { testShop.saveItem(dal) }
        fun line(i: Item, qty: Double, price: Double) = EntryLine(i.id, i.name, qty, price, i.gst, i.unit)
        fun save(e: Entry) = rule.runOnUiThread { assertEquals(SaveResult.Ok, testShop.saveEntry(e)) }
        save(
            Entry(
                type = EntryType.PURCHASE, storeId = testShop.storeId, partyId = supplier.id,
                lines = listOf(line(cement, 10.0, 100.0), line(dal, 25.0, 120.0)),
            ),
        )
        save(
            Entry(
                type = EntryType.SALE, storeId = testShop.storeId,
                lines = listOf(line(cement, 2.0, 150.0), line(dal, 5.0, 140.0)),
            ),
        )
        save(Entry(type = EntryType.SALES_RETURN, storeId = testShop.storeId, lines = listOf(line(dal, 1.0, 140.0))))

        val r = buildReport(testShop.queries, "gstr3b", Period.ALL.range(), "")
        fun row(prefix: String) = r.rows.single { it[0].startsWith(prefix) }
        assertEquals(listOf("300.00", "0.00", "27.00", "27.00", "54.00"), row("3.1(a)").drop(1))
        val nilSales = row("3.1(c)").drop(1)
        assertEquals("loose dal sold less the dal returned", listOf("560.00", "0.00", "0.00", "0.00", "0.00"), nilSales)
        assertEquals("1,000.00", row("4.")[1])
        assertEquals("180.00", row("4.").last())
        assertEquals("3,000.00", row("5.")[1])
        assertEquals("54 out less 180 in", "-126.00", r.footer!!.last())
    }

    /** The return takes no minus figures: more dal returned than sold shows 0, and a line under it gives the rest. */
    @Test fun moreNilRatedReturnsThanSalesShowZeroAndSaySo() {
        val dal = Item(storeId = testShop.storeId, name = "Toor Dal (loose)", gst = 0.0, openingStock = 50.0)
        rule.runOnUiThread { testShop.saveItem(dal) }
        fun line(qty: Double) = EntryLine(dal.id, dal.name, qty, 100.0, 0.0, dal.unit)
        rule.runOnUiThread {
            testShop.saveEntry(Entry(type = EntryType.SALE, storeId = testShop.storeId, lines = listOf(line(2.0))))
            testShop.saveEntry(
                Entry(type = EntryType.SALES_RETURN, storeId = testShop.storeId, lines = listOf(line(5.0))),
            )
        }
        val r = buildReport(testShop.queries, "gstr3b", Period.ALL.range(), "")
        val i = r.rows.indexOfFirst { it[0].startsWith("3.1(c)") }
        assertEquals("0.00", r.rows[i][1])
        assertEquals(listOf("More returns than sales in this period", "-300.00"), r.rows[i + 1].take(2))
        assertTrue("purchases had none", r.rows.none { it[0] == "More returns than purchases in this period" })
    }

    @Test fun shopsWithoutReverseChargeSeeTheReportAsBefore() {
        purchase(reverseCharge = false)
        val r = buildReport(testShop.queries, "gstr3b", Period.ALL.range(), "")
        assertTrue(r.rows.none { it[0].startsWith("3.1(d)") })
    }

    @Test fun proformaInvoicesAreQuotationsNumberedOnTheirOwn() {
        val pi = Entry(type = EntryType.QUOTATION, storeId = testShop.storeId, partyId = supplier.id, proforma = true)
        val qt = Entry(type = EntryType.QUOTATION, storeId = testShop.storeId, partyId = supplier.id)
        rule.runOnUiThread {
            testShop.saveEntry(pi)
            testShop.saveEntry(qt)
        }
        val saved = testShop.entries.single { it.id == pi.id }
        assertEquals("PI-1", saved.numberStr)
        assertEquals("QT-1", testShop.entries.single { it.id == qt.id }.numberStr)
        assertEquals("PROFORMA INVOICE", billTitle(testShop.queries, saved))
        assertEquals("Proforma Invoice", saved.kindLabel)
    }

    @Test fun theEWayBillGoesToTheShippingAddress() {
        val sale = Entry(
            type = EntryType.SALE, storeId = testShop.storeId, partyId = supplier.id, number = 1,
            lines = listOf(EntryLine(cement.id, cement.name, 10.0, 100.0, 18.0, cement.unit)),
        )
        assertEquals("Site 4, Dewas Road", EWayBill.bill(testShop.queries, sale).getString("toAddr1"))
    }

    private fun open(type: String) {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { EntryEditScreen(nav, type, "", supplier.id, cement.id, "") } }
            }
        }
        rule.waitForIdle()
    }

    @Test fun theProformaEditorShowsItsNameAndNumber() {
        open("PROFORMA")
        rule.onNodeWithText("Proforma Invoice", substring = true).assertExists()
        rule.onNodeWithText("PI-1", substring = true).assertExists()
    }

    @Test fun aPurchaseWithGstCanBeMarkedReverseCharge() {
        open("PURCHASE")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Reverse charge"))
        rule.onNodeWithText("Reverse charge").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Save").filter(hasClickAction()).onFirst().performClick()
        rule.waitForIdle()
        assertTrue(testShop.entries.single { it.type == EntryType.PURCHASE }.reverseCharge)
    }
}
