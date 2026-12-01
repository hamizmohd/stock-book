package com.stockbook.app.data

import java.util.Calendar

/**
 * How a new bill is numbered. By default each kind of bill counts on its own: S-1, S-2 for sales, P-1 for
 * purchases. The owner can give sale bills their own prefix (GM/1, GM/2) and restart every kind of bill each
 * financial year (GM/25-26/1 from 1 April 2025), as GST invoices are usually numbered. A bill keeps the series it
 * was made in ([Entry.series]); changing the settings only affects new bills.
 */
object BillNumbers {
    /** Longest prefix: with "25-26/" and five digits a bill number stays within the e-invoice's 16 characters. */
    const val MAX_PREFIX = 5

    /** A GST invoice number has at most 16 characters (letters, digits, "/" and "-"). */
    const val MAX_LENGTH = 16

    /** Room left for the counter: five digits (99,999 bills of a kind a year on one phone). */
    const val COUNTER_DIGITS = 5

    /**
     * The codes that tell phones' bills apart (docs/SYNC.md): one character each, A to Z and then 2 to 9 (no 0 or
     * 1, which look like O and I). The main phone has none; every other phone gets the next free one.
     */
    val PHONE_CODES: List<String> = ('A'..'Z').map { it.toString() } + ('2'..'9').map { it.toString() }

    /** The next free phone code, or null when all 34 are used. */
    fun nextPhoneCode(taken: Collection<String>): String? = PHONE_CODES.firstOrNull { it !in taken }

    /** The longest number a bill in [series] can get ("" means the kind's own prefix). */
    fun longest(series: String, type: EntryType = EntryType.SALE): Int =
        series.ifEmpty { type.prefix }.length + COUNTER_DIGITS

    /**
     * Whether some kind of bill could get a number over [MAX_LENGTH] with this sale prefix and yearly setting, on a
     * phone with a code ([withCode]) or without. Bill Settings and phone linking refuse such a setting, so no bill
     * at the counter ever has to be refused.
     */
    fun tooLong(salePrefix: String, yearly: Boolean, withCode: Boolean): Boolean {
        val code = if (withCode) PHONE_CODES.first() else ""
        return EntryType.entries.any { t -> longest(series(t, 0L, salePrefix, yearly, code), t) > MAX_LENGTH }
    }

    /** What the owner typed, as a prefix: capitals, digits, "/" and "-" only, at most [MAX_PREFIX] characters. */
    fun cleanPrefix(typed: String): String =
        typed.uppercase().filter { (it in 'A'..'Z') || (it in '0'..'9') || it == '/' || it == '-' }.take(MAX_PREFIX)

    /** The Indian financial year a date falls in, April to March, e.g. "25-26". */
    fun financialYear(date: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = date }
        val start = if (c.get(Calendar.MONTH) >= Calendar.APRIL) c.get(Calendar.YEAR) else c.get(Calendar.YEAR) - 1
        return "%02d-%02d".format(start % 100, (start + 1) % 100)
    }

    /**
     * The series for a new bill of [type] dated [date]: "" for the plain S-, P-… numbering, otherwise the text in
     * front of the number ("GM/", "GM/25-26/", "P-25-26/"). A phone other than the main one adds its [code] ("S-A/",
     * "GM/25-26A/"), so two phones never give out the same number. With the code right after the year, even
     * "EXP-25-26A/12345" stays within 16 characters.
     */
    fun series(type: EntryType, date: Long, salePrefix: String, yearly: Boolean, code: String = ""): String {
        val base = if (type == EntryType.SALE && salePrefix.isNotBlank()) salePrefix else type.prefix
        return when {
            yearly -> base + financialYear(date) + code + "/"
            code.isNotEmpty() -> "$base$code/"
            base == type.prefix -> ""
            else -> base
        }
    }
}
