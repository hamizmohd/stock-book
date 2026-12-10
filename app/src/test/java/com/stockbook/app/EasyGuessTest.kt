package com.stockbook.app

import com.stockbook.app.util.EasyGuess
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The PINs and passwords tried first are refused; ordinary ones are not. */
class EasyGuessTest {
    @Test fun easyPins() {
        listOf(
            "1234", "0000", "1111", "9999", "4321", "6789", "3210", "1212", "1122", "2000", "6969", "1004",
            "1950", "1987", "2001", "2026", "2039", "2580", "0852", "1470", "3690",
        )
            .forEach { assertTrue(it, EasyGuess.pin(it)) }
    }

    @Test fun ordinaryPins() {
        listOf("7391", "4821", "2468", "5038", "1357", "8024", "1235", "1949", "2040", "1820")
            .forEach { assertFalse(it, EasyGuess.pin(it)) }
    }

    @Test fun easyPasswords() {
        listOf("123456", "12345678", "987654", "111111", "aaaaaa", "password", "Password", "qwerty", " 123456 ")
            .forEach { assertTrue(it, EasyGuess.password(it)) }
    }

    @Test fun ordinaryPasswords() {
        listOf("sharma@2026", "kirana-indore", "shop-secret", "124356", "mera dukaan")
            .forEach { assertFalse(it, EasyGuess.password(it)) }
    }
}
