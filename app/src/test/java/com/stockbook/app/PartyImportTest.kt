package com.stockbook.app

import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.util.PartyImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PartyImportTest {
    @Test fun compressedExcelBombIsRejectedBeforeParsing() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            val block = ByteArray(1_000_000)
            repeat(21) { zip.write(block) }
            zip.closeEntry()
        }
        val result = PartyImport.read(out.toByteArray(), emptyList())
        assertFalse(result.ready)
        assertTrue(result.problem, result.problem.contains("too large"))
    }

    @Test fun fiveHundredPartiesFromExcelHaveExactBalances() {
        val bytes = requireNotNull(javaClass.getResourceAsStream("/party-import-500.xlsx")).use { it.readBytes() }
        val result = PartyImport.read(bytes, emptyList())
        assertTrue(result.problem, result.ready)
        assertEquals(500, result.added)
        assertEquals(Paise(123_456), result.parties.last().openingBalance)
    }

    @Test fun fiveHundredPartiesPreviewWithExactBalances() {
        val csv = buildString {
            appendLine("Name,Type,Phone,To Receive,To Pay,Credit Days,Address")
            repeat(500) { n -> appendLine("Shop $n,Customer,90000$n,1234.56,,14,Market Road") }
        }
        val result = PartyImport.read(csv.toByteArray(), emptyList())
        assertTrue(result.problem, result.ready)
        assertEquals(500, result.added)
        assertEquals(500, result.parties.size)
        assertEquals(Paise(123_456), result.parties.last().openingBalance)
    }

    @Test fun duplicateRowsMergeWithoutLosingExistingBalance() {
        val old = Party(id = "p1", name = "Anil Store", phone = "9876543210", openingBalance = Paise(5_000))
        val text = "Name,Type,Phone,Address,Credit Days\n" +
            "Anil Store,Customer,9876543210,Old Road,\n" +
            "Anil Store,Customer,9876543210,,30\n"
        val result = PartyImport.read(text.toByteArray(), listOf(old))
        assertTrue(result.ready)
        assertEquals(1, result.updated)
        assertEquals(1, result.parties.size)
        assertEquals("p1", result.parties.single().id)
        assertEquals(Paise(5_000), result.parties.single().openingBalance)
        assertEquals("Old Road", result.parties.single().address)
        assertEquals(30, result.parties.single().creditDays)
    }

    @Test fun badRowsPreventTheWholeImport() {
        val text = "Name,Type,To Receive,To Pay\n" +
            "Good,Customer,10,\nBad,Supplier,10,20\n"
        val result = PartyImport.read(text.toByteArray(), emptyList())
        assertFalse(result.ready)
        assertEquals(2, result.rows.size)
        assertTrue(result.rows[1].problem.contains("balance"))
    }

    @Test fun quotedAddressWithNewlineStaysInOneParty() {
        val text = "Name,Type,Address,Opening Balance\n" +
            "Rice Shop,Supplier,\"Market, Road\nNear station\",(20.50)\n"
        val result = PartyImport.read(text.toByteArray(), emptyList())
        assertTrue(result.problem, result.ready)
        assertEquals(PartyType.SUPPLIER, result.parties.single().type)
        assertEquals("Market, Road\nNear station", result.parties.single().address)
        assertEquals(Paise(-2_050), result.parties.single().openingBalance)
    }

    @Test fun importedGstinMustBeValidAndFillsPanAndState() {
        val invalid = PartyImport.read(
            "Name,Type,GSTIN\nShop,Customer,27AKUPD0205A2ZS\n".toByteArray(), emptyList(),
        )
        assertFalse(invalid.ready)
        assertTrue(invalid.rows.single().problem.contains("check digit"))
        val valid = PartyImport.read(
            "Name,Type,GSTIN\nShop,Customer,27AKUPD0205A2ZR\n".toByteArray(), emptyList(),
        )
        assertTrue(valid.ready)
        assertEquals("AKUPD0205A", valid.parties.single().pan)
        assertEquals("Maharashtra", valid.parties.single().state)
    }
}
