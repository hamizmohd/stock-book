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
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
    }

    @Test fun pinsAreHashedAndStillWork() {
        val h = Pins.hash("4821")
        assertTrue(h.startsWith("p2:${Pins.ROUNDS}:"))
        assertFalse(h.contains("4821"))
        assertTrue(Pins.matches("4821", h))
        assertFalse(Pins.matches("4822", h))
        assertFalse(Pins.matches("", h))
        assertNotEquals("same PIN, different salt", h, Pins.hash("4821"))
        assertTrue(Pins.matches("1234", "1234")) // old plain PIN still opens until converted
    }

    @Test fun olderHashesStillOpenAndAreStrengthened() {
        // A hash made by the first version of the app (12,000 rounds), for PIN 4821.
        val salt = ByteArray(12) { it.toByte() }
        val v1 = "p1:" + java.util.Base64.getEncoder().withoutPadding().encodeToString(salt) + ":" +
            java.util.Base64.getEncoder().withoutPadding().encodeToString(
                javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(javax.crypto.spec.PBEKeySpec("4821".toCharArray(), salt, 12_000, 256)).encoded,
            )
        assertTrue(Pins.isHashed(v1))
        assertTrue("an old hash still opens the app", Pins.matches("4821", v1))
        assertFalse(Pins.matches("4822", v1))
        val better = Pins.strengthened("4821", v1)!!
        assertTrue(better.startsWith("p2:${Pins.ROUNDS}:"))
        assertTrue(Pins.matches("4821", better))
        assertNull("a current hash is left alone", Pins.strengthened("4821", better))
        assertNotNull("a plain old PIN is hashed", Pins.strengthened("1234", "1234"))
        assertTrue(Pins.ROUNDS >= 100_000)
        // Damaged or hostile values never match and never hang.
        for (bad in listOf(
            "p2:",
            "p2:abc:x:y",
            "p2:0:AAAA:AAAA",
            "p2:999999999:AAAA:AAAA",
            "p2:100000:!!:!!",
            "p1:only-two",
            "p3:1:2:3",
        )) {
            assertFalse(bad, Pins.matches("4821", bad))
        }
    }

    @Test fun oldPlainPinsAreConvertedAndNeverReachBackups() {
        val old = JSONObject().put("items", JSONArray()).put("stores", JSONArray())
            .put("settings", JSONObject().put("pin", "1234"))
            .put(
                "staff",
                JSONArray().put(
                    JSONObject().put("id", "s1").put("name", "Ramesh").put("pin", "1111").put("role", "SALES"),
                ),
            )
        testShop.restore(old.toString())
        assertTrue(Pins.isHashed(testShop.settings.pin))
        assertTrue(Pins.isHashed(testShop.staff.single().pin))
        assertTrue(Pins.matches("1234", testShop.settings.pin))
        assertTrue(Pins.matches("1111", testShop.staff.single().pin))
        val backup = testShop.toJson().toString()
        assertFalse("owner PIN in backup", backup.contains("\"1234\""))
        assertFalse("staff PIN in backup", backup.contains("\"1111\""))
    }

    @Test fun wrongGuessesAreSlowedDown() {
        val t0 = 1_000_000L
        repeat(4) { Pins.recordFailure(testShop.settingsRepo, t0, t0) }
        assertEquals(0L, Pins.waitMs(testShop.settingsRepo, t0, t0)) // 4 wrong: no wait yet
        Pins.recordFailure(testShop.settingsRepo, t0, t0)
        assertEquals(30_000L, Pins.waitMs(testShop.settingsRepo, t0, t0)) // 5th wrong: 30 s
        repeat(5) { Pins.recordFailure(testShop.settingsRepo, t0 + 31_000, t0 + 31_000) }
        assertEquals(60_000L, Pins.waitMs(testShop.settingsRepo, t0 + 31_000, t0 + 31_000)) // 10th wrong: 60 s
        repeat(40) { Pins.recordFailure(testShop.settingsRepo, t0, t0) }
        assertTrue(Pins.waitMs(testShop.settingsRepo, t0, t0) <= 15 * 60_000L) // never more than 15 min
        Pins.recordSuccess(testShop.settingsRepo)
        assertEquals(0L, Pins.waitMs(testShop.settingsRepo, t0, t0))
        assertEquals(0, testShop.settings.pinFails)
        // trying all 10,000 PINs now takes days instead of minutes
        var t = 0L
        var fails = 0
        testShop.updateSettings { it.copy(pinFails = 0, pinLockUntil = 0) }
        repeat(10_000) {
            t += Pins.waitMs(testShop.settingsRepo, t, t) + 1_000
            Pins.recordFailure(testShop.settingsRepo, t, t)
            fails++
        }
        assertTrue("all PINs in ${t / 3_600_000} h", t > 7 * 24 * 3_600_000L)
    }
}
