package com.stockbook.app

import com.stockbook.app.util.BankImport
import com.stockbook.app.util.PdfStatement
import com.stockbook.app.util.StatementReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Every supported statement format, read from real files in src/test/resources/statements. */
class StatementFormatsTest {
    private fun bytes(name: String) = javaClass.getResourceAsStream("/statements/$name")!!.readBytes()
    private fun d(t: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(t))

    private fun lines(name: String): List<Triple<String, String, Double>> {
        val r = StatementReader.read(bytes(name))
        if (r !is StatementReader.Result.Ok) fail("$name: $r")
        val p = (r as StatementReader.Result.Ok).parsed
        val m = BankImport.guess(p.headers)
        val (ls, _) = BankImport.toLines(p, m, "bank")
        return ls.map { Triple(d(it.date), it.desc, it.amount.rupees()) }
    }

    @Test fun xlsxWithRealDateCells() {
        val r = lines("hdfc.xlsx")
        assertEquals(3, r.size)
        assertEquals("2026-11-03", r[0].first)
        assertEquals("UPI-RAVI KIRANA STORE-ravi@okicici-12345", r[0].second)
        assertEquals(5000.0, r[0].third, 0.001)
        assertEquals(-15000.0, r[1].third, 0.001)
        assertEquals(-17.70, r[2].third, 0.001)
        assertTrue(r[2].second.endsWith("₹"))
    }

    @Test fun xlsBiff8Large() {
        val r = lines("sbi_big.xls")
        assertEquals(200, r.size)
        assertEquals("2026-11-01", r[0].first)
        assertEquals(1000.0, r[0].third, 0.001) // i=0 is a credit
        assertEquals(-1010.5, r[1].third, 0.001) // i=1 is a debit
        assertEquals("TO TRANSFER-RENT 1", r[1].second)
    }

    @Test fun xlsBiff8SmallUsesMiniStream() {
        val r = lines("sbi_small.xls")
        assertEquals(2, r.size)
        assertEquals(1000.0, r[0].third, 0.001)
    }

    @Test fun htmlSavedAsXls() {
        val r = lines("web.xls")
        assertEquals(2, r.size)
        assertEquals("UPI/CR/RAVI KIRANA", r[0].second)
        assertEquals(5000.0, r[0].third, 0.001)
        assertEquals(-15000.0, r[1].third, 0.001)
    }

    @Test fun utf16TabTextSavedAsXls() {
        val r = lines("tabs.xls")
        assertEquals(2, r.size)
        assertEquals("UPI, RAVI, KIRANA", r[0].second) // commas inside a tab file stay in the narration
        assertEquals(-12000.0, r[1].third, 0.001)
    }

    @Test fun pdfTextLines() {
        val text = listOf(
            "ICICI Bank  Statement of Account  Page 1 of 1",
            "Date        Particulars                         Withdrawals   Deposits   Balance",
            "Opening Balance                                                       25,000.00",
            "01-11-2026  UPI/RAVI KIRANA/ravi@okicici/Payment              5,000.00   30,000.00",
            "            for bill S-12",
            "02-11-2026  NEFT-SHARMA TRADERS-N12345          15,000.00               15,000.00",
            "04-11-2026  INT.PD:01-08-2026 TO 31-10-2026                    215.00    15,215.00",
            "09-11-2026  ATM WDL 0911 INDORE                  2,000.00               13,215.00",
            "Closing Balance                                                       13,215.00",
        )
        val p = PdfStatement.parse(text)!!
        val (ls, _) = BankImport.toLines(p, BankImport.guess(p.headers), "bank")
        assertEquals(listOf(5000.0, -15000.0, 215.0, -2000.0), ls.map { it.amount.rupees() })
        assertTrue(ls[0].desc.contains("for bill S-12"))
        assertEquals("2026-11-04", d(ls[2].date))
        assertEquals(13215.0, ls[3].balance!!.rupees(), 0.001)
    }

    @Test fun pdfWithoutBalanceUsesWords() {
        val p = PdfStatement.parse(
            listOf(
                "05/11/2026 BY TRANSFER NEFT CR MEENA 2,500.00",
                "06/11/2026 TO CHQ 000123 SHARMA 1,200.00",
                "07/11/2026 POS PURCHASE 300.00 Dr",
            ),
        )!!
        val (ls, _) = BankImport.toLines(p, BankImport.guess(p.headers), "bank")
        assertEquals(listOf(2500.0, -1200.0, -300.0), ls.map { it.amount.rupees() })
    }

    @Test fun garbageIsAnError() {
        val r = StatementReader.read("hello world\nnothing here".toByteArray())
        assertTrue(r is StatementReader.Result.Error)
    }
}
