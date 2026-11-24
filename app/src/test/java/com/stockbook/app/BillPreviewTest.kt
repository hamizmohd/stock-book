package com.stockbook.app

import com.stockbook.app.data.BillNumbers
import com.stockbook.app.data.Settings
import com.stockbook.app.data.repo.SampleBill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Bill Settings preview is a sample sale made with the settings as typed (not yet saved). */
class BillPreviewTest {
    @Test fun theSampleBillFollowsTheTypedSettings() {
        val typed = Settings(businessName = "Gupta Mart", salePrefix = "GM/", yearlyNumbers = true)
        val (shop, sale) = SampleBill.make(typed)
        val fy = BillNumbers.financialYear(sale.date)
        assertEquals("GM/$fy/14", sale.numberStr)
        assertEquals("Gupta Mart", shop.settings.businessName)
        val (before, total) = shop.billBalance(sale)!!
        assertEquals(1_200.0, before, 0.001)
        assertEquals(1_200.0 + sale.due.rupees(), total, 0.001)
        assertTrue("the sample has two lines", sale.lines.size == 2)
    }

    @Test fun turningTheBalanceOffShowsInThePreview() {
        val (shop, sale) = SampleBill.make(Settings(showBalanceOnBill = false))
        assertEquals("S-14", sale.numberStr)
        assertNull(shop.billBalance(sale))
    }
}
