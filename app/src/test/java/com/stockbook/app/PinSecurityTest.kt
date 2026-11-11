package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.util.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** PINs are hashed (never in backups as typed) and the lock screen slows down guessing. */
class PinSecurityTest {
    @Before fun reset() {
        Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
    }

    @Test fun pinsAreHashedAndStillWork() {
        val h = Pins.hash("4821")
        assertTrue(h.startsWith("p1:")); assertFalse(h.contains("4821"))
        assertTrue(Pins.matches("4821", h)); assertFalse(Pins.matches("4822", h)); assertFalse(Pins.matches("", h))
        assertNotEquals("same PIN, different salt", h, Pins.hash("4821"))
        assertTrue(Pins.matches("1234", "1234"))  // old plain PIN still opens until converted
    }

    @Test fun oldPlainPinsAreConvertedAndNeverReachBackups() {
        val old = JSONObject().put("items", JSONArray()).put("stores", JSONArray())
            .put("settings", JSONObject().put("pin", "1234"))
            .put("staff", JSONArray().put(JSONObject().put("id", "s1").put("name", "Ramesh").put("pin", "1111").put("role", "SALES")))
        Db.restore(old.toString())
        assertTrue(Pins.isHashed(Db.settings.pin)); assertTrue(Pins.isHashed(Db.staff.single().pin))
        assertTrue(Pins.matches("1234", Db.settings.pin)); assertTrue(Pins.matches("1111", Db.staff.single().pin))
        val backup = Db.toJson().toString()
        assertFalse("owner PIN in backup", backup.contains("\"1234\"")); assertFalse("staff PIN in backup", backup.contains("\"1111\""))
    }

    @Test fun wrongGuessesAreSlowedDown() {
        val t0 = 1_000_000L
        repeat(4) { Pins.recordFailure(t0) }
        assertEquals(0L, Pins.waitMs(t0))                 // 4 wrong: no wait yet
        Pins.recordFailure(t0)
        assertEquals(30_000L, Pins.waitMs(t0))            // 5th wrong: 30 s
        repeat(5) { Pins.recordFailure(t0 + 31_000) }
        assertEquals(60_000L, Pins.waitMs(t0 + 31_000))   // 10th wrong: 60 s
        repeat(40) { Pins.recordFailure(t0) }
        assertTrue(Pins.waitMs(t0) <= 15 * 60_000L)       // never more than 15 min
        Pins.recordSuccess()
        assertEquals(0L, Pins.waitMs(t0)); assertEquals(0, Db.settings.pinFails)
        // trying all 10,000 PINs now takes days instead of minutes
        var t = 0L; var fails = 0
        Db.updateSettings { it.copy(pinFails = 0, pinLockUntil = 0) }
        repeat(10_000) { t += Pins.waitMs(t) + 1_000; Pins.recordFailure(t); fails++ }
        assertTrue("all PINs in ${t / 3_600_000} h", t > 7 * 24 * 3_600_000L)
    }
}
