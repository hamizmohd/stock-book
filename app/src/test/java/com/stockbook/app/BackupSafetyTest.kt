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
        rule.onNodeWithText("Choose a backup folder (e.g. Google Drive)").assertIsDisplayed()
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
