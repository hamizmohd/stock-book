package com.stockbook.app

import com.stockbook.app.data.BillNumbers
import com.stockbook.app.data.EntryType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

/** The bill number's series: plain S-/P- by default, the owner's prefix, and a restart each financial year. */
class BillNumbersTest {
    private fun day(y: Int, m: Int, d: Int): Long =
        Calendar.getInstance().apply { set(y, m - 1, d, 12, 0, 0) }.timeInMillis

    @Test fun theFinancialYearRunsFromAprilToMarch() {
        assertEquals("25-26", BillNumbers.financialYear(day(2025, 4, 1)))
        assertEquals("25-26", BillNumbers.financialYear(day(2026, 3, 31)))
        assertEquals("26-27", BillNumbers.financialYear(day(2026, 4, 1)))
        assertEquals("99-00", BillNumbers.financialYear(day(2099, 6, 1)))
    }

    @Test fun seriesFollowTheSettings() {
        val d = day(2026, 11, 24)
        assertEquals("plain S- numbering", "", BillNumbers.series(EntryType.SALE, d, "", false))
        assertEquals("GM/", BillNumbers.series(EntryType.SALE, d, "GM/", false))
        assertEquals("only sale bills take the prefix", "", BillNumbers.series(EntryType.PURCHASE, d, "GM/", false))
        assertEquals("GM/26-27/", BillNumbers.series(EntryType.SALE, d, "GM/", true))
        assertEquals("P-26-27/", BillNumbers.series(EntryType.PURCHASE, d, "GM/", true))
        assertEquals("S-26-27/", BillNumbers.series(EntryType.SALE, d, "", true))
    }

    @Test fun aTypedPrefixIsTidied() {
        assertEquals("GM/", BillNumbers.cleanPrefix("gm/"))
        assertEquals("AB-12", BillNumbers.cleanPrefix("ab -12 34"))
        assertEquals("only letters, digits, / and -", "AB", BillNumbers.cleanPrefix("a#b ₹"))
    }
}
