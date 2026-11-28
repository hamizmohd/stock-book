package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupCrypto
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

/** Password-protected backups: locked files need the password; old, unlocked backups still restore. */
class BackupPasswordTest {
    @Before fun shop() {
        testShop.reopen(Files.createTempDirectory("bk").toFile())
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.saveItem(
            Item(storeId = testShop.storeId, name = "Basmati Rice", openingStock = 25.0, salePrice = 120.0),
        )
        testShop.saveParty(Party(name = "Ravi Traders", openingBalance = Paise.of(1500.0)))
    }

    private fun emptyTheShop() =
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())

    @Test fun aLockedBackupNeedsTheRightPassword() {
        testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("chai-2026")) }
        val file = AutoBackup.fullZip(testShop)
        assertTrue(BackupCrypto.isLocked(file))
        val readable = String(file, Charsets.ISO_8859_1)
        assertFalse("shop data is not readable in the file", readable.contains("Basmati") || readable.contains("Ravi"))

        emptyTheShop()
        assertThrows(BackupCrypto.NeedsPassword::class.java) { AutoBackup.restoreAny(testShop, file) }
        assertThrows(BackupCrypto.WrongPassword::class.java) { AutoBackup.restoreAny(testShop, file, "chai-2025") }
        assertTrue("a failed restore changes nothing", testShop.items.isEmpty())

        AutoBackup.restoreAny(testShop, file, "chai-2026")
        assertEquals(listOf("Basmati Rice"), testShop.items.map { it.name })
        assertEquals(1500.0, testShop.partyBalance(testShop.parties.single()), 0.0)
        assertTrue("the restored shop keeps locking its backups", testShop.settings.backupKey.isNotBlank())
    }

    @Test fun oldUnlockedBackupsStillRestore() {
        val plainZip = AutoBackup.fullZip(testShop) // no password set: a plain .zip, as older versions wrote
        val plainJson = testShop.toJson().toString().toByteArray()
        assertFalse(BackupCrypto.isLocked(plainZip))
        assertEquals('P'.code.toByte(), plainZip[0])
        emptyTheShop()
        AutoBackup.restoreAny(testShop, plainZip)
        assertEquals(listOf("Basmati Rice"), testShop.items.map { it.name })
        emptyTheShop()
        AutoBackup.restoreAny(testShop, plainJson, password = "ignored for an unlocked file")
        assertEquals(listOf("Ravi Traders"), testShop.parties.map { it.name })
    }

    @Test fun replacementPhoneGetsItsOwnBillSeriesAndMustPairAgain() {
        testShop.updateSettings {
            it.copy(
                deviceId = "aaaaaaaa-0000-0000-0000-000000000000", syncPeer = "192.168.1.3",
                syncCode = "ABCDEFGH12", lastSync = 123, peerClock = 456,
            )
        }
        val backup = testShop.toJson().toString().toByteArray()
        emptyTheShop()
        AutoBackup.restoreAny(testShop, backup)
        assertEquals(listOf("Basmati Rice"), testShop.items.map { it.name })
        assertNotEquals("aaaaaaaa-0000-0000-0000-000000000000", testShop.settings.deviceId)
        assertTrue(testShop.settings.deviceId.isNotBlank())
        assertEquals("", testShop.settings.syncPeer)
        assertEquals("", testShop.settings.syncCode)
        assertEquals(0L, testShop.settings.lastSync)
    }

    @Test fun aDamagedLockedFileIsRefused() {
        val key = BackupCrypto.newStoredKey("secret1")
        val locked = BackupCrypto.lock("hello".toByteArray(), key)
        assertEquals("hello", String(BackupCrypto.unlock(locked, "secret1")))
        val damaged = locked.copyOf().also { it[it.size - 3] = (it[it.size - 3] + 1).toByte() }
        assertThrows(BackupCrypto.WrongPassword::class.java) { BackupCrypto.unlock(damaged, "secret1") }
        val again = BackupCrypto.lock("hello".toByteArray(), key)
        assertNotEquals("each file gets its own nonce", locked.toList(), again.toList())
    }
}
