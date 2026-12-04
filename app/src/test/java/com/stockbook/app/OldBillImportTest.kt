package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.util.OldBillImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class OldBillImportTest {
    private val now = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse("2026-12-03")!!.time
    private val customer = Party(id = "p", name = "Ravi", openingBalance = Paise.of(1_500.0))
    private val header = "Bill No,Bill Date,Due Date,Amount,Included in Opening\n"

    @Test fun importsHistoricalDatesAndAllocatesOpeningExactly() {
        val csv = header +
            "A-1,2025-01-10,2025-02-10,1000.00,Yes\n" +
            "A-2,2025-02-10,2025-03-10,500.00,Yes\n"
        val result = OldBillImport.read(csv.toByteArray(), customer, "main", emptyList(), now)
        assertTrue(result.problem, result.ready)
        assertEquals(2, result.bills.size)
        assertEquals(Paise.of(1_500.0), Paise(result.bills.sumOf { it.openingApplied.v }))
        assertEquals("A-1", result.bills.first().numberStr)
        assertEquals(EntryType.OLD_RECEIVABLE, result.bills.first().type)
    }

    @Test fun duplicateAndOverAllocationRejectTheWholeFile() {
        val old = Entry(
            type = EntryType.OLD_RECEIVABLE, partyId = "p", oldBillRef = "A-1",
            openingApplied = Paise.of(1_000.0),
        )
        val csv = header +
            "a-1,2025-01-10,2025-02-10,100.00,No\n" +
            "A-2,2025-02-10,2025-03-10,600.00,Yes\n"
        val result = OldBillImport.read(csv.toByteArray(), customer, "main", listOf(old), now)
        assertFalse(result.ready)
        assertTrue(result.rows[0].problem.contains("Duplicate"))
        assertTrue(result.rows[1].problem.contains("opening balance"))
    }

    @Test fun supplierAndInvalidDatesAreChecked() {
        val supplier = customer.copy(type = PartyType.SUPPLIER, openingBalance = Paise.of(-300.0))
        val valid = OldBillImport.read(
            (header + "S-1,2025-01-10,2025-02-10,300,Yes\n").toByteArray(),
            supplier, "main", emptyList(), now,
        )
        assertTrue(valid.problem, valid.ready)
        assertEquals(EntryType.OLD_PAYABLE, valid.bills.single().type)
        val invalid = OldBillImport.read(
            (header + "S-1,2025-02-10,2025-01-10,300,Yes\n").toByteArray(),
            supplier, "main", emptyList(), now,
        )
        assertFalse(invalid.ready)
        assertTrue(invalid.rows.single().problem.contains("due date"))
    }
}
