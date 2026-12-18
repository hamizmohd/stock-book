package com.stockbook.app

import androidx.test.core.app.ApplicationProvider
import com.stockbook.app.util.BankImport
import com.stockbook.app.util.PdfText
import com.stockbook.app.util.StatementReader
import com.stockbook.app.util.wrapText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Real PDF files through PdfBox, including a password-locked statement. */
@RunWith(RobolectricTestRunner::class)
class PdfReadTest {
    private fun bytes(name: String) = javaClass.getResourceAsStream("/statements/$name")!!.readBytes()

    @Before fun setUp() {
        PdfText.install(ApplicationProvider.getApplicationContext())
    }

    @Test fun readsPdfStatement() {
        val r = StatementReader.read(bytes("icici.pdf"))
        assertTrue("got $r", r is StatementReader.Result.Ok)
        val p = (r as StatementReader.Result.Ok).parsed
        val (ls, _) = BankImport.toLines(p, BankImport.guess(p.headers), "bank")
        assertEquals(listOf(5000.0, -15000.0, 215.0, -2000.0), ls.map { it.amount.rupees() })
    }

    @Test fun lockedPdfAsksForPasswordThenOpens() {
        assertTrue(StatementReader.read(bytes("icici_locked.pdf")) is StatementReader.Result.NeedsPassword)
        assertTrue(StatementReader.read(bytes("icici_locked.pdf"), "wrong") is StatementReader.Result.NeedsPassword)
        val r = StatementReader.read(bytes("icici_locked.pdf"), "55512345")
        assertTrue("got $r", r is StatementReader.Result.Ok)
        assertEquals(4, (r as StatementReader.Result.Ok).parsed.rows.size)
    }

    /** ECC review: long terms, remarks, addresses and footers ran off the PDF bill; they now wrap. */
    @Test fun longPdfTextWrapsBetweenTheMargins() {
        val chars: (String) -> Float = { it.length.toFloat() }
        assertEquals(
            listOf("Goods once sold", "will not be", "taken back."),
            wrapText("Goods once sold will not be taken back.", 15f, chars),
        )
        assertEquals(
            "lines typed stay",
            listOf("Line one", "", "Line two"),
            wrapText("Line one\n\nLine two", 40f, chars),
        )
        assertEquals(
            "a word longer than a line is broken where it must",
            listOf("GSTIN27", "ABCDE12", "34F1Z5"),
            wrapText("GSTIN27ABCDE1234F1Z5", 7f, chars),
        )
        assertEquals("a short text is one line", listOf("Thank you"), wrapText("Thank you", 40f, chars))
        val wrapped = wrapText("x ".repeat(200), 50f, chars)
        assertTrue("every line fits", wrapped.all { it.length <= 50 })
    }
}
