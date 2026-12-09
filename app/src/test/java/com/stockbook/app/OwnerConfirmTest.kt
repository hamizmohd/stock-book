package com.stockbook.app

import com.stockbook.app.data.OwnerConfirm
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.Pins
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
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

    @Test fun theOwnerPinIsAskedAgainAndLastsTwoMinutes(): Unit = runBlocking {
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

    @Test fun wrongPinsMakeYouWaitEvenWithTheRightOne(): Unit = runBlocking {
        testShop.updateSettings { it.copy(pin = Pins.hash("4821")) }
        val c = confirm()
        repeat(5) { assertFalse(c.checkPin("0000")) }
        assertTrue(c.waitMs() > 0)
        assertFalse("no tries while waiting", c.checkPin("4821"))
        assertTrue(c.needed)
    }

    @Test fun theBackupPasswordProvesItIsTheOwner(): Unit = runBlocking {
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
        // The phone restarted (uptime from 0 again): the wait starts again in full, whatever the date says (T6).
        assertEquals(30_000L, Pins.waitMs(testShop.settingsRepo, t0 + 12_000, 100))
        assertEquals("then counts down on the new uptime", 10_000L, Pins.waitMs(testShop.settingsRepo, t0, 20_100))
        assertEquals(0L, Pins.waitMs(testShop.settingsRepo, t0 - 3_600_000L, 30_100))
        Pins.recordSuccess(testShop.settingsRepo)
        assertEquals(0L, Pins.waitMs(testShop.settingsRepo, t0, up))
        assertEquals(0L, testShop.settings.pinLockMs)
    }

    /**
     * T6: after a restart the uptime clock starts from 0 and soon passes the wait's old start, which made the wait look
     * over. The phone's boot count shows the restart, so the wait starts again in full.
     */
    @Test fun aRestartNeverShortensTheWait() {
        val t0 = 1_700_000_000_000L
        repeat(5) { Pins.recordFailure(testShop.settingsRepo, t0, up = 50_000L, boot = 7) }
        assertEquals(30_000L, Pins.waitMs(testShop.settingsRepo, t0, up = 50_000L, boot = 7))
        // Restarted, and the new uptime is already past the old start.
        assertEquals(30_000L, Pins.waitMs(testShop.settingsRepo, t0 + 1_000, up = 90_000L, boot = 8))
        assertEquals(8, testShop.settings.pinLockBoot)
        assertEquals(20_000L, Pins.waitMs(testShop.settingsRepo, t0 + 99_000, up = 100_000L, boot = 8))
        assertEquals(0L, Pins.waitMs(testShop.settingsRepo, t0, up = 120_000L, boot = 8))
        Pins.recordSuccess(testShop.settingsRepo)
        assertEquals(-1, testShop.settings.pinLockBoot)
    }

    @Test fun theWaitIsKeptInTheDataFile() {
        repeat(5) { Pins.recordFailure(testShop.settingsRepo, 1_000L, 2_000L) }
        val back = com.stockbook.app.data.Settings.from(testShop.settings.toJson())
        assertEquals(30_000L, back.pinLockMs)
        assertEquals(2_000L, back.pinLockStart)
        assertEquals(testShop.settings.pinLockBoot, back.pinLockBoot)
        assertFalse("not written when there is no wait", com.stockbook.app.data.Settings().toJson().has("pinLockMs"))
    }

    /** Two guesses at once would get round the wait: a PIN typed while another is checked is neither checked nor counted. */
    @Test fun aPinTypedWhileAnotherIsCheckedIsIgnored(): Unit = runBlocking {
        testShop.updateSettings { it.copy(pin = Pins.hash("4821")) }
        val c = confirm()
        val first = async { c.checkPin("0000") }
        yield()
        assertFalse("not checked while the first runs", c.checkPin("4821"))
        assertFalse(first.await())
        assertEquals("only the first counted", 1, testShop.settings.pinFails)
        assertTrue("not confirmed by the ignored right PIN", c.needed)
    }
}
