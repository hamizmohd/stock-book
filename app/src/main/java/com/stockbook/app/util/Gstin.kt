package com.stockbook.app.util

import java.util.Locale

/** Local format check only: it cannot establish whether a GST registration is active. */
object Gstin {
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private val panPattern = Regex("[A-Z]{5}[0-9]{4}[A-Z]")

    fun normalized(value: String): String = value.trim().uppercase(Locale.ROOT)

    /** Returns a short reason suitable for a form, or null for a well-formed GSTIN. Blank is optional. */
    fun problem(value: String): String? {
        val id = normalized(value)
        return when {
            id.isEmpty() -> null
            id.length != 15 || id.any { it !in ALPHABET } -> "GSTIN must have 15 letters or digits."
            id.take(2) !in GST_STATE_CODES.values && !id.startsWith("97") -> "GSTIN has an unknown state code."
            !panPattern.matches(id.substring(2, 12)) -> "Check the PAN in the GSTIN."
            id[12] == '0' || id[12] !in ALPHABET || id[13] !in ALPHABET -> "Check the GSTIN registration code."
            id[14] != checkDigit(id.take(14)) -> "GSTIN check digit does not match."
            else -> null
        }
    }

    fun pan(value: String): String? = normalized(value).takeIf { problem(it) == null && it.isNotEmpty() }
        ?.substring(2, 12)

    fun state(value: String): String? {
        val id = normalized(value).takeIf { problem(it) == null && it.isNotEmpty() } ?: return null
        return GST_STATE_CODES.entries.firstOrNull { it.value == id.take(2) }?.key
    }

    private fun checkDigit(first14: String): Char {
        var factor = 2
        var sum = 0
        for (char in first14.reversed()) {
            val product = ALPHABET.indexOf(char) * factor
            sum += product / 36 + product % 36
            factor = if (factor == 2) 1 else 2
        }
        return ALPHABET[(36 - sum % 36) % 36]
    }
}
