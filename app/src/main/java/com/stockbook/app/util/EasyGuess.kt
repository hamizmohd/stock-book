package com.stockbook.app.util

/**
 * PINs and passwords that are tried first. A 4-digit PIN has 10,000 choices, but a few dozen (1234, 1111, 0000,
 * 1212...) are a large share of the PINs people pick, and someone at the counter tries those before anything else;
 * the same goes for 123456 as a backup password. They are refused when chosen, so the lock means something. PINs and
 * passwords set before keep working.
 */
object EasyGuess {
    /**
     * Common 4-digit PINs that the rules below don't catch: straight lines on the phone's keypad (2580 down the
     * middle, 1470 and 3690 down the sides, either way) and a few others near the top of leaked-PIN lists.
     */
    private val pins = setOf("2580", "0852", "1470", "0741", "7410", "3690", "9630", "1004", "6969")

    /** Passwords at the top of every leaked-password list, as typed in lower case. */
    private val passwords = setOf(
        "password", "password1", "passw0rd", "qwerty", "qwerty123", "qwertyuiop", "abc123", "abcdef", "abcd1234",
        "iloveyou", "1q2w3e4r", "1qaz2wsx", "123qwe", "123abc", "admin123", "welcome", "letmein", "monkey",
        "112233", "121212", "123123", "654321",
    )

    /**
     * True for a PIN made of one digit (1111), a run (1234, 4321), a pair repeated (1212) or doubled (1122), or a year
     * someone might be born in or remember (1950-2039).
     */
    fun pin(pin: String): Boolean {
        if (pin.length != 4 || !pin.all(Char::isDigit)) return false
        val pairs = (pin[0] == pin[2] && pin[1] == pin[3]) || (pin[0] == pin[1] && pin[2] == pin[3])
        return pin in pins || sameChar(pin) || run(pin) || pairs || pin.toInt() in years
    }

    private val years = 1950..2039

    /** True for a password on the common list, one character repeated (aaaaaa) or a run of digits (123456). */
    fun password(password: String): Boolean {
        val p = password.trim().lowercase()
        return p in passwords || sameChar(p) || (p.all(Char::isDigit) && run(p))
    }

    private fun sameChar(s: String) = s.isNotEmpty() && s.all { it == s[0] }

    /** Each character one more than the last (1234) or one less (4321). */
    private fun run(s: String): Boolean {
        if (s.length < 2) return false
        val steps = s.zipWithNext { a, b -> b - a }.toSet()
        return steps == setOf(1) || steps == setOf(-1)
    }
}
