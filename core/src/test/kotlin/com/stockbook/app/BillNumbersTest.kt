package com.stockbook.app

import com.stockbook.app.data.BillNumbers
import com.stockbook.app.data.EntryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /**
     * T1 (docs/PLAN_PROGRESS.md): with any setting Bill Settings accepts, every kind of bill on any phone stays within
     * the 16 characters a GST invoice number may have, even at the 99,999th bill.
     */
    @Test fun everyAcceptedSettingKeepsNumbersWithin16Characters() {
        val d = day(2026, 11, 24)
        val prefixes = listOf("", "G", "GM/", "GM-1", "ABCDE", "A/B-C")
        val codes = listOf("", "A", "Z", "9")
        var checked = 0
        for (prefix in prefixes) {
            for (yearly in listOf(false, true)) {
                for (code in codes) {
                    if (BillNumbers.tooLong(prefix, yearly, withCode = code.isNotEmpty())) continue
                    for (t in EntryType.entries) {
                        val series = BillNumbers.series(t, d, prefix, yearly, code)
                        val longest = series.ifEmpty { t.prefix } + "99999"
                        assertTrue("$longest is too long", longest.length <= BillNumbers.MAX_LENGTH)
                        assertTrue(longest.all { it.isLetterOrDigit() || it == '/' || it == '-' })
                        checked++
                    }
                }
            }
        }
        assertTrue(checked > 300)
    }

    @Test fun whatIsRefusedAndWhatIsNot() {
        assertFalse("one phone: the longest prefix with yearly numbers", BillNumbers.tooLong("ABCDE", true, false))
        assertTrue("with a phone code it needs one character less", BillNumbers.tooLong("ABCDE", true, true))
        assertFalse(BillNumbers.tooLong("ABCD", true, true))
        assertFalse(BillNumbers.tooLong("ABCDE", false, true))
    }

    @Test fun phonesGetOneCharacterCodes() {
        assertEquals("GM/26-27A/", BillNumbers.series(EntryType.SALE, day(2026, 11, 24), "GM/", true, "A"))
        assertEquals("S-B/", BillNumbers.series(EntryType.SALE, day(2026, 11, 24), "", false, "B"))
        assertEquals("EXP-26-27C/", BillNumbers.series(EntryType.EXPENSE, day(2026, 11, 24), "", true, "C"))
        assertEquals("A", BillNumbers.nextPhoneCode(emptyList()))
        assertEquals("C", BillNumbers.nextPhoneCode(listOf("A", "B", "RED")))
        assertEquals("after Z come 2 to 9 (no 0 or 1)", "2", BillNumbers.nextPhoneCode(('A'..'Z').map { "$it" }))
        assertNull("all 34 used", BillNumbers.nextPhoneCode(BillNumbers.PHONE_CODES))
        assertEquals(34, BillNumbers.PHONE_CODES.size)
    }
}
