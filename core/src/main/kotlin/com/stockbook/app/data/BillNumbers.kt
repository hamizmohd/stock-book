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
     * front of the number ("GM/", "GM/25-26/", "P-25-26/").
     */
    fun series(type: EntryType, date: Long, salePrefix: String, yearly: Boolean): String {
        val base = if (type == EntryType.SALE && salePrefix.isNotBlank()) salePrefix else type.prefix
        return when {
            yearly -> base + financialYear(date) + "/"
            base == type.prefix -> ""
            else -> base
        }
    }
}
