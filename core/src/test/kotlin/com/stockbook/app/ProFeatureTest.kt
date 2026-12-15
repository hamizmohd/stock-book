package com.stockbook.app

import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Pro
import com.stockbook.app.data.ProFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Free / Pro split of docs/FREE_PRO.md: what asks for Pro, and what never may. */
class ProFeatureTest {
    @Test fun proScreensAskForTheirOwnFeature() {
        assertEquals(ProFeature.SYNC, Pro.ofRoute("sync"))
        assertEquals(ProFeature.BANK_RECO, Pro.ofRoute("bankReco/abc"))
        assertEquals(ProFeature.PAYROLL, Pro.ofRoute("staffPay/s1?ym=202612"))
        assertEquals(ProFeature.ACCOUNTING, Pro.ofRoute("accounts"))
    }

    @Test fun aShopsOwnRecordsNeverAskForPro() {
        for (route in Pro.NEVER_PAID_ROUTES) assertNull(route, Pro.ofRoute(route))
        // Backups, restore and the recycle bin, by name: the promise on the store page.
        assertTrue(Pro.NEVER_PAID_ROUTES.containsAll(listOf("cloudBackup", "cloudRestore", "activity", "entryView")))
    }

    @Test fun onlyTheAdvancedReportsAskForPro() {
        val free =
            listOf("stock", "low", "daybook", "partywise", "balances", "overdue", "expenses", "cashbook", "profit")
        val gst = listOf("gstr1", "gstpurchase", "hsn", "gstr3b")
        for (key in free + gst) assertNull(key, Pro.ofReport(key))
        for (key in listOf("itemwise", "pnl", "flow", "reorder", "serials", "expiry", "groups", "tdstcs")) {
            assertEquals(key, ProFeature.ADV_REPORTS, Pro.ofReport(key))
        }
    }

    @Test fun everydayBillsAreFree() {
        val free = listOf(
            EntryType.SALE, EntryType.PURCHASE, EntryType.SALES_RETURN, EntryType.PURCHASE_RETURN,
            EntryType.PAYMENT_IN, EntryType.PAYMENT_OUT, EntryType.EXPENSE, EntryType.QUOTATION,
        )
        for (type in free) assertNull(type.name, Pro.ofEntryType(type))
        assertEquals(ProFeature.ORDERS, Pro.ofEntryType(EntryType.DELIVERY_CHALLAN))
        assertEquals(ProFeature.STORES, Pro.ofEntryType(EntryType.TRANSFER_OUT))
        assertEquals(ProFeature.BANKING, Pro.ofEntryType(EntryType.CONTRA))
    }

    @Test fun threeBillDesignsAreFree() {
        for (design in listOf("", "classic", "modern", "simple")) assertFalse(design, Pro.designNeedsPro(design))
        for (design in listOf("bold", "elegant", "minimal", "retail", "wholesale", "stripe")) {
            assertTrue(design, Pro.designNeedsPro(design))
        }
    }

    @Test fun everyFeatureSaysWhatItDoes() {
        for (f in ProFeature.entries) {
            assertTrue(f.name, f.title.isNotBlank() && f.what.isNotBlank() && !f.what.endsWith("."))
        }
    }
}
