package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.storage.FileShopStorage
import com.stockbook.app.data.storage.SnapshotWriter
import com.stockbook.app.util.MemoryDeviceKey
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * T4 (docs/PLAN_PROGRESS.md): the linked staff phones' secrets are never in the data file, a backup or an export,
 * so a backup shared on WhatsApp is not enough to join the shop. They are kept in their own file, locked to this
 * phone; restored on another phone, the staff phones are linked again.
 */
class LinkSecretsTest {
    private val secret = "SECRET-ABCDEFGHJKLMNPQRSTUVWX12345"
    private val staffSecret = "STAFF-SECRET-9876543210ZYXWVUTSR"

    @After fun noKey() {
        testShop.deviceKey = null
    }

    private fun shopWithAPhone(key: MemoryDeviceKey): File {
        val dir = Files.createTempDirectory("links").toFile()
        testShop.deviceKey = key
        testShop.reopen(FileShopStorage(dir))
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings {
            it.copy(
                linkedDevices = listOf(LinkedDevice("d1", "st1", "Redmi", secret, Role.SALES, 1, 1, series = "A")),
                staffLink = StaffLink(deviceId = "me", secret = staffSecret, ownerAddress = "192.168.1.2"),
            )
        }
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Rice"))
        // A full snapshot, so the settings (without the secrets) are in the data file's header.
        testShop.restore(testShop.toJson().toString())
        testShop.flush()
        return dir
    }

    private fun backupText(): String {
        val sb = StringBuilder()
        testShop.backupLines()(SnapshotWriter { sb.append(it).append('\n') })
        return sb.toString()
    }

    @Test fun noBackupDataFileOrExportHasASecret() {
        val dir = shopWithAPhone(MemoryDeviceKey())
        val texts = listOf(backupText(), testShop.toJson().toString()) +
            dir.listFiles()!!.filter { it.name.startsWith("stockbook.json") || it.name.startsWith("stockbook.log") }
                .map { it.readText() }
        texts.forEach { assertFalse(it.contains(secret) || it.contains(staffSecret)) }
        val links = File(dir, "stockbook.links")
        assertTrue(links.exists())
        assertFalse("locked to the phone", links.readText().contains(secret))
        assertEquals("still there while the app runs", secret, testShop.settings.linkedDevices.single().secret)
    }

    @Test fun theSecretsComeBackOnThisPhone() {
        val key = MemoryDeviceKey()
        val dir = shopWithAPhone(key)
        testShop.reopen(FileShopStorage(dir))
        assertEquals(secret, testShop.settings.linkedDevices.single().secret)
        assertEquals(staffSecret, testShop.settings.staffLink!!.secret)
    }

    @Test fun onAnotherPhoneTheStaffPhonesAreLinkedAgain() {
        val dir = shopWithAPhone(MemoryDeviceKey())
        val backup = backupText().toByteArray()
        // Another phone: another Keystore key, and the secrets file isn't copied by any backup.
        val other = Files.createTempDirectory("other").toFile()
        dir.listFiles()!!.filter { it.name != "stockbook.links" }.forEach { it.copyTo(File(other, it.name)) }
        testShop.deviceKey = MemoryDeviceKey()
        testShop.reopen(FileShopStorage(other))
        com.stockbook.app.util.AutoBackup.restoreAny(testShop, backup)
        val d = testShop.settings.linkedDevices.single()
        assertEquals("the phone is still listed", "Redmi", d.name)
        assertEquals("but can't connect until linked again", "", d.secret)
        assertEquals("", testShop.settings.staffLink!!.secret)
    }

    @Test fun anOlderDataFileHasItsSecretsMovedOut() {
        val key = MemoryDeviceKey()
        val dir = shopWithAPhone(key)
        File(dir, "stockbook.links").delete()
        // As an older version wrote it: the secret inside the data file.
        val snap = File(dir, "stockbook.json")
        val lines = snap.readLines()
        val head = JSONObject(lines.first())
        val dev = head.getJSONObject("settings").getJSONArray("linkedDevices").getJSONObject(0).put("secret", secret)
        assertEquals("d1", dev.getString("id"))
        snap.writeText((listOf(head.toString()) + lines.drop(1)).joinToString("\n") + "\n")
        testShop.reopen(FileShopStorage(dir))
        assertEquals(secret, testShop.settings.linkedDevices.single().secret)
        testShop.flush()
        assertFalse("written again without it", snap.readText().contains(secret))
        assertTrue(File(dir, "stockbook.links").exists())
    }
}
