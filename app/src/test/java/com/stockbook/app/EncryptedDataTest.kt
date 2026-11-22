package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.storage.DataKeyFile
import com.stockbook.app.data.storage.EncryptedShopStorage
import com.stockbook.app.data.storage.FileShopStorage
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.MemoryDeviceKey
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The data file encrypted under the backup password: unreadable on disk, opens silently on this phone, opens with
 * the password on a new phone (Google restore), goes back to plain files when the password is removed, and never
 * loses data on the way.
 */
class EncryptedDataTest {
    private lateinit var dir: File
    private val phoneA = MemoryDeviceKey()

    @Before fun shop() {
        dir = Files.createTempDirectory("enc").toFile()
        Db.deviceKey = phoneA
        Db.reopen(dir)
        Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        Db.saveItem(Item(storeId = Db.storeId, name = "Basmati Rice", openingStock = 25.0))
        Db.saveParty(Party(name = "Ravi Traders", openingBalance = Paise.of(1500.0)))
    }

    @After fun noKey() {
        Db.flush()
        Db.deviceKey = null
    }

    private fun setPassword(pw: String) {
        Db.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey(pw)) }
        assertTrue(Db.setDataEncryption(true))
    }

    private fun filesText() = dir.listFiles()!!.filter { it.isFile }.joinToString("\n") { it.readText() }

    private fun checkShop() {
        assertEquals(listOf("Basmati Rice"), Db.items.map { it.name })
        assertEquals(1500.0, Db.partyBalance(Db.parties.single()), 0.0)
    }

    @Test fun withAPasswordTheFilesAreUnreadableAndOpenSilentlyOnThisPhone() {
        setPassword("chai-2026")
        Db.saveItem(Item(storeId = Db.storeId, name = "Toor Dal")) // goes to the encrypted journal
        Db.flush()
        assertFalse("plain files are gone", File(dir, FileShopStorage.SNAPSHOT).exists())
        assertTrue(File(dir, EncryptedShopStorage.SNAPSHOT).exists() && File(dir, DataKeyFile.NAME).exists())
        val disk = filesText()
        assertFalse(
            "nothing readable on disk",
            disk.contains("Basmati") || disk.contains("Ravi") || disk.contains("Dal"),
        )

        Db.reopen(dir)
        assertEquals(setOf("Basmati Rice", "Toor Dal"), Db.items.map { it.name }.toSet())
    }

    @Test fun aNewPhoneOpensItWithTheBackupPasswordOnce() {
        setPassword("chai-2026")
        Db.flush()
        val phoneB = MemoryDeviceKey() // the files were copied to another phone
        Db.deviceKey = phoneB
        assertNull("another phone can't open it alone", Db.storageFor(dir))
        assertNull(Db.unlockData(dir, "chai-2025"))
        val storage = Db.unlockData(dir, "chai-2026")!!
        Db.reopen(storage)
        checkShop()
        assertNotNull("after the password, this phone opens it alone", Db.storageFor(dir))
    }

    @Test fun removingThePasswordBringsPlainFilesBack() {
        setPassword("chai-2026")
        Db.updateSettings { it.copy(backupKey = "") }
        assertTrue(Db.setDataEncryption(false))
        Db.flush()
        assertFalse(File(dir, EncryptedShopStorage.SNAPSHOT).exists() || File(dir, DataKeyFile.NAME).exists())
        assertTrue(filesText().contains("Basmati"))
        Db.reopen(dir)
        checkShop()
    }

    @Test fun aNewPasswordKeepsTheDataAndChangesOnlyTheKeyFile() {
        setPassword("chai-2026")
        setPassword("lassi-2027")
        Db.flush()
        Db.deviceKey = MemoryDeviceKey()
        assertNull(Db.unlockData(dir, "chai-2026"))
        Db.reopen(Db.unlockData(dir, "lassi-2027")!!)
        checkShop()
    }

    @Test fun aTornEncryptedJournalLineIsSkipped() {
        setPassword("chai-2026")
        Db.saveItem(Item(storeId = Db.storeId, name = "Toor Dal"))
        Db.flush()
        File(dir, EncryptedShopStorage.JOURNAL).appendText("QUJDREVGR0hJSktM") // a power cut mid-line
        Db.reopen(dir)
        assertEquals(setOf("Basmati Rice", "Toor Dal"), Db.items.map { it.name }.toSet())
    }

    @Test fun restoringALockedBackupEncryptsTheDataOnTheNewPhone() {
        setPassword("chai-2026")
        val backup = AutoBackup.fullZip(Db)
        val other = Files.createTempDirectory("phone2").toFile()
        Db.deviceKey = MemoryDeviceKey()
        Db.reopen(other)
        Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        AutoBackup.restoreAny(Db, backup, "chai-2026")
        Db.flush()
        checkShop()
        assertTrue("the restored shop is encrypted too", File(other, DataKeyFile.NAME).exists())
        assertFalse(File(other, FileShopStorage.SNAPSHOT).exists())
    }
}
