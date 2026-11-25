package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.repo.SampleBill
import com.stockbook.app.ui.parseHexColor
import com.stockbook.app.util.BillStyle
import com.stockbook.app.util.LOOKS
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

    @Test fun designsAndBrandColour() {
        val blue = android.graphics.Color.rgb(26, 86, 219)
        assertEquals("no colour chosen: the designs' own blue", blue, BillStyle.of(Settings()).accent)
        val teal = BillStyle.of(Settings(billColor = 0x0F766E, billTheme = "bold"))
        assertEquals(android.graphics.Color.rgb(0x0F, 0x76, 0x6E), teal.accent)
        assertTrue("Bold has a colour band", teal.band)
        val unknown = BillStyle.of(Settings(billTheme = "x"))
        assertEquals("an unknown design falls back to Classic", "classic", unknown.design)
        assertEquals(9, BillStyle.DESIGNS.size)
        assertTrue("Retail is centred", BillStyle.of(Settings(billTheme = "retail")).centred)
        assertEquals(
            "Wholesale keeps the name black",
            android.graphics.Color.BLACK,
            BillStyle.of(Settings(billTheme = "wholesale", billColor = 0x0F766E)).nameColor,
        )
        val elegant = BillStyle.of(Settings(billTheme = "elegant", billColor = 0x9F1239))
        assertEquals("Elegant writes the name in the brand colour", elegant.accent, elegant.nameColor)
        val pale = BillStyle.tint(android.graphics.Color.WHITE, blue, 0.88f)
        assertTrue("table headers are a pale tint", android.graphics.Color.red(pale) > 200)
        assertEquals(0x1A56DB, parseHexColor("#1a56db"))
        assertEquals(0x1A56DB, parseHexColor("1A56DB"))
        assertEquals(null, parseHexColor("#1A56D"))
        assertEquals(null, parseHexColor("#GGGGGG"))
        assertEquals(0x0F766E, Settings.from(Settings(billColor = 0x0F766E).toJson()).billColor)
        assertTrue(!Settings().toJson().has("billColor"))
    }

    @Test fun everyDesignLooksClearlyDifferent() {
        assertEquals(BillStyle.DESIGNS.toSet(), LOOKS.keys)
        fun traits(n: String) = LOOKS.getValue(n).let {
            listOf(it.headerFill, it.headerText, it.lines, it.title, it.total, it.extras)
        }
        for (a in BillStyle.DESIGNS) {
            for (b in BillStyle.DESIGNS) {
                if (a >= b) continue
                val differences = traits(a).zip(traits(b)).count { (x, y) -> x != y }
                assertTrue("$a and $b differ in only $differences ways", differences >= 2)
            }
        }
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
