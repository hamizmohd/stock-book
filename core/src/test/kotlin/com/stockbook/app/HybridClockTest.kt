package com.stockbook.app

import com.stockbook.app.data.sync.HybridClock
import org.junit.Assert.*
import org.junit.Test

/** The hybrid clock on its own, with a fake wall clock: no testShop, no files. */
class HybridClockTest {
    private var wall = 1_000_000L
    private val clock = HybridClock { wall }

    @Test fun stampsAlwaysIncreaseEvenWhenTheWallClockStandsStillOrGoesBack() {
        val a = clock.now()
        val b = clock.now()
        wall -= 60_000
        val c = clock.now()
        assertEquals(1_000_000L, a)
        assertTrue(b > a)
        assertTrue(c > b)
    }

    @Test fun followsTheWallClockWhenItMovesAhead() {
        clock.now()
        wall += 5_000
        assertEquals(wall, clock.now())
    }

    @Test fun observedStampsMoveTheClockPastThem() {
        clock.observe(wall + 3_600_000)
        assertEquals(wall + 3_600_001, clock.now())
        clock.observe(5) // older stamps change nothing
        assertEquals(wall + 3_600_002, clock.now())
    }

    @Test fun acceptsStampsUpToTwoDaysAhead() {
        assertTrue(clock.accepts(wall + HybridClock.MAX_AHEAD_MS))
        assertFalse(clock.accepts(wall + HybridClock.MAX_AHEAD_MS + 1))
        assertEquals(wall + HybridClock.MAX_AHEAD_MS, clock.limit())
    }

    @Test fun neverOverflows() {
        clock.observe(Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, clock.now())
        assertEquals(Long.MAX_VALUE, clock.now())
        wall = Long.MAX_VALUE - 10
        assertEquals(Long.MAX_VALUE, clock.limit())
    }

    @Test fun resetForgetsObservedStamps() {
        clock.observe(wall + 1_000_000)
        clock.reset()
        assertEquals(wall, clock.now())
    }
}
