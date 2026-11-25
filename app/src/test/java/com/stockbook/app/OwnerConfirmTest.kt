package com.stockbook.app

import com.stockbook.app.data.OwnerConfirm
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.Pins
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * "Confirm it's you" before sensitive settings: the owner PIN is asked again (once per two minutes), wrong PINs wait
 * like on the lock screen, the backup password can stand in for a forgotten PIN, and changing the phone's date doesn't
 * end a wait.
 */
class OwnerConfirmTest {
    private var clock = 1_000_000L
    private fun confirm() = OwnerConfirm(testShop.settingsRepo, testShop.session) { clock }

    @Before fun reset() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.session.lock()
        testShop.updateSettings { it.copy(pin = "", backupKey = "", pinFails = 0, pinLockUntil = 0, pinLockMs = 0) }
    }

    @Test fun withoutAnOwnerPinThereIsNothingToAsk() {
        assertFalse(confirm().needed)
    }

    @Test fun theOwnerPinIsAskedAgainAndLastsTwoMinutes() {
        testShop.updateSettings { it.copy(pin = Pins.hash("4821")) }
        val c = confirm()
        assertTrue(c.needed)
        assertFalse(c.checkPin("1111"))
        assertEquals("a wrong PIN counts like on the lock screen", 1, testShop.settings.pinFails)
        assertTrue(c.needed)
        assertTrue(c.checkPin("4821"))
        assertEquals(0, testShop.settings.pinFails)
        assertFalse("confirmed", c.needed)
        clock += OwnerConfirm.GRACE_MS
        assertFalse("still within two minutes", c.needed)
        clock += 1
        assertTrue("asked again after two minutes", c.needed)
        assertTrue(c.checkPin("4821"))
        testShop.session.lock()
        assertTrue("locking the app forgets the confirmation", c.needed)
    }

    @Test fun wrongPinsMakeYouWaitEvenWithTheRightOne() {
        testShop.updateSettings { it.copy(pin = Pins.hash("4821")) }
        val c = confirm()
        repeat(5) { assertFalse(c.checkPin("0000")) }
        assertTrue(c.waitMs() > 0)
        assertFalse("no tries while waiting", c.checkPin("4821"))
        assertTrue(c.needed)
    }

    @Test fun theBackupPasswordProvesItIsTheOwner() {
        val key = BackupCrypto.newStoredKey("shop-secret")
        testShop.updateSettings { it.copy(pin = Pins.hash("4821"), backupKey = key) }
        assertTrue(BackupCrypto.matches("shop-secret", testShop.settings.backupKey))
        assertFalse(BackupCrypto.matches("shop-secreT", testShop.settings.backupKey))
        assertFalse("no backup password set", BackupCrypto.matches("shop-secret", ""))
        val c = confirm()
        assertFalse(c.checkBackupPassword("guess"))
        assertEquals(1, testShop.settings.pinFails)
        assertTrue(c.checkBackupPassword("shop-secret"))
        assertFalse(c.needed)
    }

    @Test fun changingTheDateDoesNotEndTheWait() {
        val t0 = 1_700_000_000_000L
        val up = 50_000L
        repeat(5) { Pins.recordFailure(testShop.settingsRepo, t0, up) }
        assertEquals(30_000L, Pins.waitMs(testShop.settingsRepo, t0, up))
        // Date moved an hour ahead, 5 s really passed: 25 s still to wait.
        assertEquals(25_000L, Pins.waitMs(testShop.settingsRepo, t0 + 3_600_000L, up + 5_000))
        // Date moved back: never more than the wait itself.
        assertEquals(20_000L, Pins.waitMs(testShop.settingsRepo, t0 - 3_600_000L, up + 10_000))
        // The phone restarted (uptime from 0 again): the date is used, at most the wait's length.
        assertEquals(18_000L, Pins.waitMs(testShop.settingsRepo, t0 + 12_000, 100))
        assertEquals(30_000L, Pins.waitMs(testShop.settingsRepo, t0 - 3_600_000L, 100))
        assertEquals(0L, Pins.waitMs(testShop.settingsRepo, t0 + 31_000, 100))
        Pins.recordSuccess(testShop.settingsRepo)
        assertEquals(0L, Pins.waitMs(testShop.settingsRepo, t0, up))
        assertEquals(0L, testShop.settings.pinLockMs)
    }

    @Test fun theWaitIsKeptInTheDataFile() {
        repeat(5) { Pins.recordFailure(testShop.settingsRepo, 1_000L, 2_000L) }
        val back = com.stockbook.app.data.Settings.from(testShop.settings.toJson())
        assertEquals(30_000L, back.pinLockMs)
        assertEquals(2_000L, back.pinLockStart)
        assertFalse("not written when there is no wait", com.stockbook.app.data.Settings().toJson().has("pinLockMs"))
    }
}
