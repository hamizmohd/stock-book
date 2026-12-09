package com.stockbook.app

import com.stockbook.app.util.Pins
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Opening the app: each stored PIN is deliberately slow to check (about a seventh of a second on a budget phone), and the
 * lock screen used to check the staff's PINs and then the owner's one after another on the screen's thread, so a shop
 * with five staff froze for seconds after the last digit. They are now checked all at once on the
 * phone's cores. A timing test: it runs alone, after the other tests (testDebugTimingTests).
 */
class PinSpeedTest {
    private val stored = listOf("1111", "2222", "3333", "4444", "5555", "6666").map(Pins::hash)

    @Test fun everyHashIsCheckedAndEachAnswerIsRight() = runBlocking {
        assertEquals(listOf(false, false, true, false, false, false), Pins.matchAll("3333", stored))
        assertEquals(List(6) { false }, Pins.matchAll("9999", stored))
    }

    @Test fun anOwnerAndFiveStaffTakeLittleMoreThanOneCheck() = runBlocking {
        assumeTrue("needs a computer with at least 4 cores", Runtime.getRuntime().availableProcessors() >= 4)
        Pins.warmUp()
        Pins.matchAll("0000", stored) // first run: the JIT compiles the hashing code
        val oneByOne = time { stored.forEach { Pins.matches("0000", it) } }
        val atOnce = time { Pins.matchAll("0000", stored) }
        assertTrue(
            "six PINs at once took $atOnce ms, one by one $oneByOne ms",
            atOnce < oneByOne * 6 / 10,
        )
    }

    private inline fun time(block: () -> Unit): Long {
        val t = System.nanoTime()
        block()
        return (System.nanoTime() - t) / 1_000_000
    }
}
