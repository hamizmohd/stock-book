package com.stockbook.app

import com.stockbook.app.data.DemoShop
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.cloud.CloudBackup
import com.stockbook.app.data.cloud.CloudError
import com.stockbook.app.data.cloud.CloudRunner
import com.stockbook.app.data.cloud.CloudSetup
import com.stockbook.app.data.cloud.DriveStore
import com.stockbook.app.data.cloud.RecoveryCode
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.MemoryDeviceKey
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * One Drive backup run as the app makes it: skipped where copies don't belong, a good copy counts as the shop's copy
 * off the phone, and each failure is kept with when it began, so Home can say what the owner should do. The phone's
 * own Drive settings keep the recovery code's key locked to the phone.
 */
class CloudRunnerTest {
    private val dir: File = Files.createTempDirectory("runner").toFile()
    private val drive = FakeDrive()
    private var clock = drive.now
    private val phone = MemoryDeviceKey()
    private val setup = CloudSetup(File(dir, "cloud"), phone)
    private var api = drive.url
    private val runner = CloudRunner(setup, { DriveStore(drive.tokens, api, pause = { }) }, File(dir, "temp")) { clock }

    @Before fun shop() {
        testShop.reopen(File(dir, "shop"))
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("chai-2026"), lastSafeBackup = 0) }
        sell()
    }

    @After fun stop() = drive.close()

    private fun sell() {
        val rice = Item(storeId = testShop.storeId, name = "Rice", openingStock = 5.0, salePrice = 60.0)
        testShop.saveItem(rice)
        val line = EntryLine(rice.id, rice.name, 1.0, 60.0, 0.0, rice.unit)
        testShop.saveEntry(Entry(type = EntryType.SALE, storeId = rice.storeId, lines = listOf(line)))
    }

    private fun run(biz: String = "main") = runner.run(testShop, biz)

    private fun failed(biz: String = "main") = run(biz) as CloudRunner.Result.Failed

    @Test fun nothingRunsWhileDriveBackupIsOff() {
        assertEquals(CloudRunner.Result.Skipped, run())
        assertTrue(drive.requests.isEmpty())
    }

    @Test fun theDemoShopIsNeverBackedUp() {
        setup.turnOn("shop@example.com")
        assertEquals(CloudRunner.Result.Skipped, run(DemoShop.ID))
    }

    @Test fun aGoodCopyIsTheShopsCopyOffThePhone() {
        setup.turnOn("shop@example.com")
        val done = run() as CloudRunner.Result.Done
        assertTrue(done.outcome is CloudBackup.Outcome.Saved)
        assertEquals(clock, testShop.settings.lastSafeBackup)
        assertEquals(clock, runner.state("main").lastCopy)
        assertTrue("kept beside the phone's Drive settings", setup.stateFile("main").exists())
    }

    @Test fun eachProblemIsKeptWithWhenItBegan() {
        setup.turnOn("shop@example.com")
        api = "http://127.0.0.1:1"
        val first = failed()
        assertEquals(CloudError.Kind.OFFLINE.name, first.problem)
        assertTrue("tried again later by itself", first.later)
        val began = clock
        clock += 3_600_000
        failed()
        assertEquals(began, runner.state("main").problemSince)
        assertEquals(0, testShop.settings.lastSafeBackup)

        api = drive.url
        run() as CloudRunner.Result.Done
        assertEquals("", runner.state("main").problem)
        assertEquals(0, runner.state("main").problemSince)
    }

    @Test fun withoutAPasswordTheOwnerIsAsked() {
        setup.turnOn("shop@example.com")
        testShop.updateSettings { it.copy(backupKey = "") }
        val f = failed()
        assertEquals(CloudRunner.PASSWORD, f.problem)
        assertFalse("waits for the owner", f.later)
        drive.full = true
        testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("chai-2026")) }
        assertEquals(CloudError.Kind.FULL.name, failed().problem)
    }

    @Test fun anUnchangedShopIsLookedForInDriveAfterADay() {
        setup.turnOn("shop@example.com")
        run()
        clock += 2 * 86_400_000L
        val asked = drive.requests.size
        assertEquals(CloudBackup.Outcome.Unchanged, (run() as CloudRunner.Result.Done).outcome)
        assertEquals("one look in Drive", asked + 1, drive.requests.size)
        assertEquals(clock, testShop.settings.lastSafeBackup)

        clock += 2 * 86_400_000L
        drive.named("sb1.main.snap.").forEach { drive.files.remove(it.id) }
        val again = (run() as CloudRunner.Result.Done).outcome
        assertTrue("deleted from Drive: made again", again is CloudBackup.Outcome.Saved)
        assertEquals(1, drive.named("sb1.main.snap.").size)
    }

    @Test fun theRecoveryCodesKeyStaysLockedToThePhone() {
        val code = RecoveryCode.generate()
        val key = RecoveryCode.storedKey(code)
        setup.turnOn("shop@example.com")
        setup.keepRecovery(key)
        run()
        assertEquals(1, drive.named("sb1.main.recovery").size)

        assertFalse(File(dir, "cloud/setup.json").readText().contains(key))
        assertEquals(key, CloudSetup(File(dir, "cloud"), phone).recoveryKey)
        val copied = CloudSetup(File(dir, "cloud"), MemoryDeviceKey())
        assertEquals("shop@example.com", copied.account)
        assertNull("another phone can't open it", copied.recoveryKey)

        setup.turnOff()
        val off = CloudSetup(File(dir, "cloud"), phone)
        assertFalse(off.on)
        assertNull(off.recoveryKey)
    }
}
