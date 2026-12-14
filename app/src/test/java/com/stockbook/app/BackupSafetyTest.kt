package com.stockbook.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.*
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupAdvice
import com.stockbook.app.util.BackupCrypto
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Keeping the shop safe when the phone is lost: Home reminds the owner while no copy has left the phone for a week
 * and while no backup password is set; Google's automatic backup leaves the item photos out so the shop's data stays
 * under its 25 MB limit.
 */
@RunWith(RobolectricTestRunner::class)
class BackupSafetyTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val day = 24 * 3_600_000L

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(businessName = "Test Shop", language = "en", pin = "", backupKey = "", lastSafeBackup = 0)
            }
            testShop.session.user = null
            testShop.session.unlocked = true
        }
        rule.waitForIdle()
    }

    /** Home is a scrolling list: brings the "Needs attention" card into view. */
    private fun showAttention() {
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Needs attention"))
        rule.waitForIdle()
    }

    private fun seeOnHome(text: String) {
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text))
        rule.onNodeWithText(text).assertExists()
    }

    @Test fun whenToRemind() {
        val now = 100 * day
        val never = Settings()
        assertFalse("an empty shop has nothing to lose yet", BackupAdvice.needsBackup(never, false, now))
        assertTrue(BackupAdvice.needsBackup(never, hasData = true, now = now))
        assertNull(BackupAdvice.daysSinceSafeBackup(never, now))
        val recent = never.copy(lastSafeBackup = now - 6 * day)
        assertEquals(6, BackupAdvice.daysSinceSafeBackup(recent, now))
        assertFalse(BackupAdvice.needsBackup(recent, hasData = true, now = now))
        assertTrue("a week old", BackupAdvice.needsBackup(never.copy(lastSafeBackup = now - 7 * day), true, now))
        assertTrue(BackupAdvice.needsPassword(never, hasData = true))
        assertFalse(BackupAdvice.needsPassword(never.copy(backupKey = BackupCrypto.newStoredKey("secret1")), true))
        assertFalse(BackupAdvice.needsPassword(never, hasData = false))
    }

    @Test fun aCopyOffThePhoneIsRememberedInTheDataFile() {
        rule.runOnUiThread { AutoBackup.markSafe(testShop, 12_345L) }
        assertEquals(12_345L, testShop.settings.lastSafeBackup)
        assertEquals(12_345L, Settings.from(testShop.settings.toJson()).lastSafeBackup)
        assertFalse("not written when never", Settings().toJson().has("lastSafeBackup"))
    }

    @Test fun homeRemindsTheOwnerUntilACopyLeavesThePhone() {
        seeOnHome("All clear. Nothing needs you right now.")
        rule.runOnUiThread { testShop.saveItem(Item(storeId = testShop.storeId, name = "Rice", openingStock = 5.0)) }
        rule.waitForIdle()
        seeOnHome("No copy of your shop off this phone yet")
        seeOnHome("Set a backup password to lock your data")

        rule.onNodeWithText("No copy of your shop off this phone yet").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Keep your shop safe").assertIsDisplayed()
        rule.onNodeWithText("Back up to Google Drive").assertIsDisplayed()
        rule.onNodeWithText("Choose a backup folder").assertIsDisplayed()
        rule.onNodeWithText("Save a full backup now").assertIsDisplayed()
        rule.onNodeWithText("Later").performClick()
        rule.waitForIdle()

        rule.runOnUiThread {
            AutoBackup.markSafe(testShop, System.currentTimeMillis() - 8 * day)
        }
        rule.waitForIdle()
        seeOnHome("Last backup off this phone: 8 days ago")
        rule.runOnUiThread {
            AutoBackup.markSafe(testShop)
            testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("secret1")) }
        }
        rule.waitForIdle()
        showAttention()
        rule.onAllNodesWithText("Last backup off this phone", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("Set a backup password to lock your data").assertCountEquals(0)
        seeOnHome("All clear. Nothing needs you right now.")
    }

    @Test fun everyBackupIsOpenedAndCheckedLikeARestore() {
        rule.runOnUiThread {
            testShop.saveItem(Item(storeId = testShop.storeId, name = "Rice", openingStock = 5.0))
            testShop.saveEntry(
                Entry(
                    type = EntryType.STOCK_IN,
                    storeId = testShop.storeId,
                    lines = listOf(EntryLine(testShop.items.first().id, "Rice", 1.0, 10.0, 0.0, "PCS")),
                ),
            )
        }
        val plain = testShop.toJson().toString().toByteArray()
        assertEquals("a plain .json backup", 1, AutoBackup.verify(plain, ""))
        assertEquals("a full .zip backup", 1, AutoBackup.verify(AutoBackup.fullZip(testShop), ""))
        val key = BackupCrypto.newStoredKey("secret1")
        val locked = BackupCrypto.lock(plain, key)
        assertEquals("locked with the backup password", 1, AutoBackup.verify(locked, key))
        val otherKey = BackupCrypto.newStoredKey("secret2")
        assertTrue(runCatching { AutoBackup.verify(locked, otherKey) }.isFailure)
        assertTrue("damaged", runCatching { AutoBackup.verify(locked.copyOf(locked.size - 5), key) }.isFailure)
        assertTrue("not a backup", runCatching { AutoBackup.verify("hello".toByteArray(), "") }.isFailure)
        assertTrue("other JSON", runCatching { AutoBackup.verify("{\"a\":1}".toByteArray(), "") }.isFailure)
    }

    @Test fun aFailedDailyBackupIsShownAtOnceUntilOneWorks() {
        rule.runOnUiThread {
            testShop.saveItem(Item(storeId = testShop.storeId, name = "Rice", openingStock = 5.0))
            testShop.updateSettings { it.copy(backupFolder = "content://no.such.provider/tree/x") }
            AutoBackup.markSafe(testShop)
            // The folder can't be written: the error is returned and kept for Home.
            assertTrue(AutoBackup.runNow(testShop, rule.activity) != null)
        }
        rule.waitForIdle()
        assertTrue(testShop.settings.backupProblemAt > 0)
        assertTrue(BackupAdvice.failed(testShop.settings))
        seeOnHome("Daily backup to your folder failed")
        rule.onAllNodesWithText("Last backup off this phone", substring = true).assertCountEquals(0)

        rule.runOnUiThread { AutoBackup.markSafe(testShop) }
        rule.waitForIdle()
        assertFalse(BackupAdvice.failed(testShop.settings))
        showAttention()
        rule.onAllNodesWithText("Daily backup to your folder failed").assertCountEquals(0)
        assertFalse("no folder, no alert", BackupAdvice.failed(Settings(backupProblemAt = 5)))
    }

    @Test fun aCopyOnThePhoneItselfIsNotACopyOffThePhone() {
        fun uri(s: String) = android.net.Uri.parse(s)
        val downloads = uri("content://com.android.providers.downloads.documents/document/42")
        val drive = uri("content://com.google.android.apps.docs.storage/document/acc%3D1%3Bdoc%3D9")
        assertFalse(AutoBackup.isOffPhone(downloads))
        val phoneFolder = uri("content://com.android.externalstorage.documents/tree/primary%3ADownload")
        assertFalse(AutoBackup.isOffPhone(phoneFolder))
        assertTrue(AutoBackup.isOffPhone(drive))
        // T7: only places known to be off the phone count; a phone maker's file manager doesn't.
        assertFalse(AutoBackup.isOffPhone(uri("content://com.vivo.filemanager.documents/tree/x")))
        assertEquals(AutoBackup.Place.UNKNOWN, AutoBackup.placeOf(uri("content://com.sdcard.app.documents/tree/x")))
        assertTrue(AutoBackup.isOffPhone(uri("content://com.google.android.apps.docs.storage.legacy/tree/x")))
        assertTrue(AutoBackup.isOffPhone(uri("content://com.android.mtp.documents/tree/x")))
        assertEquals(AutoBackup.Place.ON_PHONE, AutoBackup.placeOf(phoneFolder))
        rule.runOnUiThread {
            AutoBackup.markProblem(testShop, 5)
            AutoBackup.markChecked(testShop, downloads)
        }
        assertEquals("a checked copy clears the alert", 0L, testShop.settings.backupProblemAt)
        assertEquals("but Downloads isn't off the phone", 0L, testShop.settings.lastSafeBackup)
        rule.runOnUiThread { AutoBackup.markChecked(testShop, drive) }
        assertEquals("A provider read-back doesn't confirm remote upload", 0L, testShop.settings.lastSafeBackup)
        rule.runOnUiThread { AutoBackup.markChecked(testShop, uri("content://com.android.mtp.documents/tree/x")) }
        assertTrue(testShop.settings.lastSafeBackup > 0)
    }

    @Test fun staffAreNotAskedToBackUp() {
        rule.runOnUiThread {
            testShop.saveItem(Item(storeId = testShop.storeId, name = "Rice", openingStock = 5.0))
            testShop.updateSettings { it.copy(pin = "1234") }
            testShop.saveStaff(Staff(name = "Ramesh", pin = "1111", role = Role.ADMIN))
            testShop.session.user = testShop.staff.first()
        }
        rule.waitForIdle()
        showAttention()
        rule.onAllNodesWithText("No copy of your shop off this phone yet").assertCountEquals(0)
        rule.onAllNodesWithText("Set a backup password to lock your data").assertCountEquals(0)
    }

    @Test fun googleBackupLeavesPhotosOutButPhoneTransferKeepsThem() {
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val cloud = rules.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")
        val transfer = rules.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        assertFalse("no photos in Google backup", cloud.contains("path=\"images/\""))
        assertTrue("the shop's data is in Google backup", cloud.contains("path=\"stockbook.json\""))
        assertTrue("photos go to a new phone", transfer.contains("path=\"images/\""))
        val old = File("src/main/res/xml/backup_rules.xml").readText()
        assertFalse(old.contains("<include domain=\"file\" path=\"images/\""))
        assertTrue(old.contains("path=\"stockbook.enc\""))
    }
}
