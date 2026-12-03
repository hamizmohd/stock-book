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
        testShop.deviceKey = phoneA
        testShop.reopen(dir)
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Basmati Rice", openingStock = 25.0))
        testShop.saveParty(Party(name = "Ravi Traders", openingBalance = Paise.of(1500.0)))
    }

    @After fun noKey() {
        testShop.flush()
        testShop.deviceKey = null
    }

    private fun setPassword(pw: String) {
        testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey(pw)) }
        assertTrue(testShop.setDataEncryption(true))
    }

    private fun filesText() = dir.listFiles()!!.filter { it.isFile }.joinToString("\n") { it.readText() }

    private fun checkShop() {
        assertEquals(listOf("Basmati Rice"), testShop.items.map { it.name })
        assertEquals(1500.0, testShop.partyBalance(testShop.parties.single()), 0.0)
    }

    @Test fun withAPasswordTheFilesAreUnreadableAndOpenSilentlyOnThisPhone() {
        setPassword("chai-2026")
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Toor Dal")) // goes to the encrypted journal
        testShop.flush()
        assertFalse("plain files are gone", File(dir, FileShopStorage.SNAPSHOT).exists())
        assertTrue(File(dir, EncryptedShopStorage.SNAPSHOT).exists() && File(dir, DataKeyFile.NAME).exists())
        val disk = filesText()
        // A short fragment such as "Dal" can occur by chance in Base64 ciphertext.
        assertFalse(
            "nothing readable on disk",
            disk.contains("Basmati Rice") || disk.contains("Ravi Traders") || disk.contains("Toor Dal"),
        )

        testShop.reopen(dir)
        assertEquals(setOf("Basmati Rice", "Toor Dal"), testShop.items.map { it.name }.toSet())
    }

    @Test fun aNewPhoneOpensItWithTheBackupPasswordOnce() {
        setPassword("chai-2026")
        testShop.flush()
        val phoneB = MemoryDeviceKey() // the files were copied to another phone
        testShop.deviceKey = phoneB
        assertNull("another phone can't open it alone", testShop.storageFor(dir))
        assertNull(testShop.unlockData(dir, "chai-2025"))
        val storage = testShop.unlockData(dir, "chai-2026")!!
        testShop.reopen(storage)
        checkShop()
        assertNotNull("after the password, this phone opens it alone", testShop.storageFor(dir))
    }

    @Test fun removingThePasswordBringsPlainFilesBack() {
        setPassword("chai-2026")
        testShop.updateSettings { it.copy(backupKey = "") }
        assertTrue(testShop.setDataEncryption(false))
        testShop.flush()
        assertFalse(File(dir, EncryptedShopStorage.SNAPSHOT).exists() || File(dir, DataKeyFile.NAME).exists())
        assertTrue(filesText().contains("Basmati"))
        testShop.reopen(dir)
        checkShop()
    }

    @Test fun aNewPasswordKeepsTheDataAndChangesOnlyTheKeyFile() {
        setPassword("chai-2026")
        setPassword("lassi-2027")
        testShop.flush()
        testShop.deviceKey = MemoryDeviceKey()
        assertNull(testShop.unlockData(dir, "chai-2026"))
        testShop.reopen(testShop.unlockData(dir, "lassi-2027")!!)
        checkShop()
    }

    @Test fun aTornEncryptedJournalLineIsSkipped() {
        setPassword("chai-2026")
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Toor Dal"))
        testShop.flush()
        File(dir, EncryptedShopStorage.JOURNAL).appendText("QUJDREVGR0hJSktM") // a power cut mid-line
        testShop.reopen(dir)
        assertEquals(setOf("Basmati Rice", "Toor Dal"), testShop.items.map { it.name }.toSet())
    }

    @Test fun restoringALockedBackupEncryptsTheDataOnTheNewPhone() {
        setPassword("chai-2026")
        val backup = AutoBackup.fullZip(testShop)
        val other = Files.createTempDirectory("phone2").toFile()
        testShop.deviceKey = MemoryDeviceKey()
        testShop.reopen(other)
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        AutoBackup.restoreAny(testShop, backup, "chai-2026")
        testShop.flush()
        checkShop()
        assertTrue("the restored shop is encrypted too", File(other, DataKeyFile.NAME).exists())
        assertFalse(File(other, FileShopStorage.SNAPSHOT).exists())
    }

    @Test fun whatIsSavedWhileTheNewFileIsWrittenIsKept() {
        // The app writes the new file off the main thread (it takes seconds for a big shop) while the shop is in use.
        testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("chai-2026")) }
        val switch = testShop.prepareEncryption(true)!!
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Saved meanwhile", openingStock = 3.0))
        switch.run()
        assertTrue(testShop.finishEncryption(switch))
        assertFalse("nothing readable on disk", filesText().contains("Saved meanwhile"))
        testShop.reopen(dir)
        assertEquals(listOf("Basmati Rice", "Saved meanwhile"), testShop.items.map { it.name }.sorted())
        assertTrue(File(dir, DataKeyFile.NAME).exists())
        assertFalse("the plain files are gone", File(dir, FileShopStorage.SNAPSHOT).exists())
    }

    @Test fun aSwitchFromBeforeAnotherOneIsRefused() {
        testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("chai-2026")) }
        val first = testShop.prepareEncryption(true)!!
        assertTrue(testShop.setDataEncryption(true))
        first.run()
        assertFalse("the data moved on meanwhile: the old switch does nothing", testShop.finishEncryption(first))
        testShop.reopen(dir)
        checkShop()
    }
}
