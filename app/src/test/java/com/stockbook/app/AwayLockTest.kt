package com.stockbook.app

import com.stockbook.app.data.Session
import com.stockbook.app.data.Staff
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The PIN is asked again when the app comes back after a minute or more out of sight. */
class AwayLockTest {
    private val minute = Session.AWAY_LOCK_MS

    private fun unlocked(user: Staff? = null) = Session().apply {
        this.user = user
        unlocked = true
    }

    @Test fun aShortTripToWhatsAppDoesNotLock() {
        val s = unlocked()
        s.wentAway(1_000L)
        s.cameBack(1_000L + minute - 1, lockEnabled = true)
        assertFalse(s.awayLocked)
    }

    @Test fun aMinuteAwayLocksAndForgetsTheOwnersConfirmation() {
        val s = unlocked().apply { confirmedAt = 5L }
        s.wentAway(1_000L)
        s.cameBack(1_000L + minute, lockEnabled = true)
        assertTrue(s.awayLocked)
        assertTrue("still the same session underneath", s.unlocked)
        assertTrue(s.confirmedAt == null)
    }

    @Test fun withoutAPinNothingLocks() {
        val s = unlocked()
        s.wentAway(1_000L)
        s.cameBack(1_000L + 10 * minute, lockEnabled = false)
        assertFalse(s.awayLocked)
    }

    @Test fun startingTheAppIsNotComingBack() {
        val s = unlocked()
        s.cameBack(10 * minute, lockEnabled = true)
        assertFalse("no time away was noted", s.awayLocked)
    }

    @Test fun theSamePersonCarriesOnAndSomeoneElseStartsAgain() {
        val raju = Staff(name = "Raju")
        val s = unlocked(raju)
        s.wentAway(1L)
        s.cameBack(1 + minute, lockEnabled = true)
        assertFalse("Raju unlocks: his screens stay", s.unlockedAfterAway())
        assertFalse(s.awayLocked)

        s.wentAway(2 * minute)
        s.cameBack(3 * minute, lockEnabled = true)
        s.user = null // the owner's PIN
        assertTrue("the owner unlocks: the screens start again", s.unlockedAfterAway())
    }

    @Test fun lockingByHandClearsTheAwayLock() {
        val s = unlocked()
        s.wentAway(1L)
        s.cameBack(1 + minute, lockEnabled = true)
        s.lock()
        assertFalse(s.awayLocked)
    }
}
