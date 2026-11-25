package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.repo.SampleBill
import com.stockbook.app.util.copyLabels
import com.stockbook.app.util.taxRows
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Bill layout options: the tax summary groups lines by HSN code and GST rate; 2 or 3 copies print Original /
 * Duplicate / Triplicate pages for sales and challans only; transport details and the new settings survive saving.
 * (Robolectric can't make PDFs, so the pages themselves are checked on a phone, like the other bill PDFs.)
 */
@RunWith(RobolectricTestRunner::class)
class BillLayoutTest {
    @Test fun theTaxSummaryAddsUpByHsnAndRate() {
        val (shop, sale) = SampleBill.make(Settings())
        val rows = taxRows(shop, sale)
        assertTrue("one row per HSN and rate", rows.isNotEmpty())
        assertEquals(
            "the summary's tax is the bill's tax",
            sale.tax.rupees(),
            rows.fold(Paise.ZERO) { a, r -> a + r.tax }.rupees(),
            0.001,
        )
        assertEquals(
            sale.lines.filter { it.gst > 0 }.fold(Paise.ZERO) { a, l -> a + l.amount }.rupees(),
            rows.fold(Paise.ZERO) { a, r -> a + r.taxable }.rupees(),
            0.001,
        )
        assertEquals("sorted by rate", rows.map { it.gst }.sorted(), rows.map { it.gst })
    }

    @Test fun copiesAreForSalesAndChallansOnly() {
        val three = Settings(billCopies = 3)
        assertEquals(
            listOf("ORIGINAL FOR RECIPIENT", "DUPLICATE FOR TRANSPORTER", "TRIPLICATE FOR SUPPLIER"),
            copyLabels(three, Entry(type = EntryType.SALE)),
        )
        assertEquals(2, copyLabels(Settings(billCopies = 2), Entry(type = EntryType.DELIVERY_CHALLAN)).size)
        assertEquals(listOf(null), copyLabels(three, Entry(type = EntryType.PURCHASE)))
        assertEquals(listOf(null), copyLabels(three, Entry(type = EntryType.PAYMENT_IN)))
        assertEquals(listOf(null), copyLabels(Settings(), Entry(type = EntryType.SALE)))
    }

    @Test fun newFieldsSurviveSaving() {
        val e = Entry(type = EntryType.SALE, transporter = "Shree Roadways", lrNo = "LR778")
        val back = Entry.from(JSONObject(e.toJson().toString()))
        assertEquals("Shree Roadways", back.transporter)
        assertEquals("LR778", back.lrNo)
        assertTrue("not written when empty", !Entry().toJson().has("transporter"))
        val s = Settings(billTerms = "No returns", showTaxSummary = false, showMrpOnBill = true, billCopies = 3)
        val sb = Settings.from(s.toJson())
        assertEquals("No returns", sb.billTerms)
        assertEquals(false, sb.showTaxSummary)
        assertEquals(true, sb.showMrpOnBill)
        assertEquals(3, sb.billCopies)
        val defaults = Settings().toJson()
        assertTrue(!defaults.has("billTerms") && !defaults.has("showTaxSummary") && !defaults.has("billCopies"))
        val tooMany = Settings.from(JSONObject().put("billCopies", 9))
        assertEquals("out-of-range copies are kept in range", 3, tooMany.billCopies)
    }
}
