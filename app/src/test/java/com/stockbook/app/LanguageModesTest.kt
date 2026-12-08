package com.stockbook.app

import com.stockbook.app.ui.activityText
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.inEnglish
import com.stockbook.app.util.t
import com.stockbook.app.util.tLine
import com.stockbook.app.util.tn
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneId

/**
 * Screens follow the app's language (words, month names, report lines, the activity log); bills, receipts and
 * labels are made inside inEnglish() and stay English for customers and accountants.
 */
@RunWith(RobolectricTestRunner::class)
class LanguageModesTest {
    private val day = LocalDate.of(2026, 11, 24).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @After fun backToEnglish() {
        testShop.updateSettings { it.copy(language = "en") }
    }

    @Test fun screensFollowTheLanguageAndBillsStayEnglish() {
        testShop.updateSettings { it.copy(language = "hi") }
        assertEquals("मुख्य स्टोर", t("Main Store"))
        val hindiDate = day.dateStr()
        assertTrue(hindiDate, hindiDate.startsWith("24 ") && hindiDate.endsWith(" 2026"))
        assertFalse("month in Hindi: $hindiDate", hindiDate.contains("Nov"))

        assertEquals("Main Store", inEnglish { t("Main Store") })
        assertEquals("24 Nov 2026", inEnglish { day.dateStr() })
        assertEquals("back in Hindi after a bill", "मुख्य स्टोर", t("Main Store"))
    }

    /** Found on the phone: a party with 1 credit day showed "(1 days credit)" on the bill. */
    @Test fun creditDaysOnABillAreCountedRight() {
        fun due(n: Int) = tn(n, "Payment due by {1} ({0} day credit)", "Payment due by {1} ({0} days credit)", "8 Dec")
        assertEquals("Payment due by 8 Dec (1 day credit)", due(1))
        assertEquals("Payment due by 8 Dec (7 days credit)", due(7))
        testShop.updateSettings { it.copy(language = "hi") }
        assertEquals("8 Dec तक भुगतान (1 दिन उधार)", due(1))
        assertEquals("8 Dec तक भुगतान (7 दिन उधार)", due(7))
    }

    @Test fun reportLinesAndTheActivityLogAreShownInTheLanguage() {
        testShop.updateSettings { it.copy(language = "hi") }
        assertEquals("मुख्य स्टोर  •  24 Nov 2026 तक", tLine("Main Store  •  As of 24 Nov 2026"))
        assertEquals("Godown 2", tLine("Godown 2"))
        assertEquals("S-1 जोड़ा · ₹10", activityText("S-1 added · ₹10"))
        assertEquals("S-1 बदला: कुल ₹10 → ₹12, Rice 1 → 2", activityText("S-1 changed: total ₹10 → ₹12, Rice 1 → 2"))
        assertEquals("anything else stays", activityText("anything else stays"))
    }
}
