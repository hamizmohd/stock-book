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
        Db.reopen(Files.createTempDirectory("bk").toFile())
        Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        Db.saveItem(Item(storeId = Db.storeId, name = "Basmati Rice", openingStock = 25.0, salePrice = 120.0))
        Db.saveParty(Party(name = "Ravi Traders", openingBalance = Paise.of(1500.0)))
    }

    private fun emptyTheShop() =
        Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())

    @Test fun aLockedBackupNeedsTheRightPassword() {
        Db.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("chai-2026")) }
        val file = AutoBackup.fullZip(Db)
        assertTrue(BackupCrypto.isLocked(file))
        val readable = String(file, Charsets.ISO_8859_1)
        assertFalse("shop data is not readable in the file", readable.contains("Basmati") || readable.contains("Ravi"))

        emptyTheShop()
        assertThrows(BackupCrypto.NeedsPassword::class.java) { AutoBackup.restoreAny(Db, file) }
        assertThrows(BackupCrypto.WrongPassword::class.java) { AutoBackup.restoreAny(Db, file, "chai-2025") }
        assertTrue("a failed restore changes nothing", Db.items.isEmpty())

        AutoBackup.restoreAny(Db, file, "chai-2026")
        assertEquals(listOf("Basmati Rice"), Db.items.map { it.name })
        assertEquals(1500.0, Db.partyBalance(Db.parties.single()), 0.0)
        assertTrue("the restored shop keeps locking its backups", Db.settings.backupKey.isNotBlank())
    }

    @Test fun oldUnlockedBackupsStillRestore() {
        val plainZip = AutoBackup.fullZip(Db) // no password set: a plain .zip, as older versions wrote
        val plainJson = Db.toJson().toString().toByteArray()
        assertFalse(BackupCrypto.isLocked(plainZip))
        assertEquals('P'.code.toByte(), plainZip[0])
        emptyTheShop()
        AutoBackup.restoreAny(Db, plainZip)
        assertEquals(listOf("Basmati Rice"), Db.items.map { it.name })
        emptyTheShop()
        AutoBackup.restoreAny(Db, plainJson, password = "ignored for an unlocked file")
        assertEquals(listOf("Ravi Traders"), Db.parties.map { it.name })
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
