package com.stockbook.app

import com.stockbook.app.util.BankImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Parses statements laid out like common Indian bank CSV exports. */
class BankImportTest {
    private fun d(t: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(t))

    private fun run(csv: String): List<Triple<String, String, Double>> {
        val p = assertNotNullP(BankImport.parse(csv))
        val m = BankImport.guess(p.headers)
        val (lines, _) = BankImport.toLines(p, m, "bank")
        return lines.map { Triple(d(it.date), it.desc, it.amount.rupees()) }
    }
    private fun <T> assertNotNullP(v: T?): T {
        assertNotNull("header row not found", v)
        return v!!
    }

    @Test fun hdfcStyle() {
        val csv = """
            HDFC BANK Ltd.,,,,,,
            Statement of account,,,,,,
            Account No :,50100012345678,,,,,
            Date,Narration,Chq./Ref.No.,Value Dt,Withdrawal Amt.,Deposit Amt.,Closing Balance
            03/11/26,UPI-RAVI KIRANA STORE-ravi@okicici-12345,0000631234567,03/11/26,,"5,000.00","30,000.00"
            05/11/26,NEFT DR-SHARMA TRADERS-N123,N123456,05/11/26,"15,000.00",,"15,000.00"
            09/11/26,CHARGES FOR SMS ALERT,,09/11/26,17.70,,"14,982.30"
            ,,,,,,
            STATEMENT SUMMARY :-,,,,,,
        """.trimIndent()
        val r = run(csv)
        assertEquals(3, r.size)
        assertEquals(Triple("2026-11-03", "UPI-RAVI KIRANA STORE-ravi@okicici-12345", 5000.0), r[0])
        assertEquals(-15000.0, r[1].third, 0.001)
        assertEquals(-17.70, r[2].third, 0.001)
    }

    @Test fun sbiStyle() {
        val csv = """
            Account Name,:,GUPTA WHOLESALE MART
            Txn Date,Value Date,Description,Ref No./Cheque No.,Debit,Credit,Balance
            1 Nov 2026,1 Nov 2026,BY TRANSFER-UPI/CR/631234/MEENA GENERAL,TRANSFER FROM 123,,"2,000.00","27,000.00"
            7 Nov 2026,7 Nov 2026,TO TRANSFER-RENT NOV,TRANSFER TO 456,"12,000.00",,"15,000.00"
        """.trimIndent()
        val r = run(csv)
        assertEquals(2, r.size)
        assertEquals("2026-11-01", r[0].first)
        assertEquals(2000.0, r[0].third, 0.001)
        assertEquals("2026-11-07", r[1].first)
        assertEquals(-12000.0, r[1].third, 0.001)
    }

    @Test fun iciciSingleAmountWithType() {
        val csv = """
            S No.,Value Date,Transaction Date,Cheque Number,Transaction Remarks,Amount (INR),Cr/Dr,Balance (INR)
            1,02-11-2026,02-11-2026,,UPI/FRESH OILS/PAYMENT,4608.00,DR,20392.00
            2,04-11-2026,04-11-2026,,INT.PD:01-08-2026 to 31-10-2026,215.00,CR,20607.00
        """.trimIndent()
        val r = run(csv)
        assertEquals(2, r.size)
        assertEquals("2026-11-02", r[0].first)
        assertEquals(-4608.0, r[0].third, 0.001)
        assertEquals(215.0, r[1].third, 0.001)
    }

    @Test fun axisAmountWithCrDrSuffix() {
        val csv = """
            Tran Date,PARTICULARS,Amount,Balance
            08-Nov-2026,CASH DEPOSIT BY SELF,"5,000.00 Cr","25,000.00 Cr"
            09-Nov-2026,ATM WDL,"2,000.00 Dr","23,000.00 Cr"
        """.trimIndent()
        val r = run(csv)
        assertEquals(2, r.size)
        assertEquals("2026-11-08", r[0].first)
        assertEquals(5000.0, r[0].third, 0.001)
        assertEquals(-2000.0, r[1].third, 0.001)
    }

    @Test fun amounts() {
        assertEquals(1250.5, BankImport.parseAmount("1,250.50")!!, 0.001)
        assertEquals(-500.0, BankImport.parseAmount("(500.00)")!!, 0.001)
        assertEquals(-300.0, BankImport.parseAmount("300 Dr")!!, 0.001)
        assertEquals(null, BankImport.parseAmount(" "))
    }
}
