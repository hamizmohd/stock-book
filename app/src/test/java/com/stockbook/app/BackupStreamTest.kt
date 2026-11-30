package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupCrypto
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream

/**
 * Backups written and read as streams (a big shop's backup is never all in memory): they hold the data file's lines,
 * locked ones are sealed in pieces (SBK2), photos come back, and anything damaged, cut short or locked with another
 * password is refused before the shop is touched. Older backups (SBK1, single JSON) still restore.
 */
class BackupStreamTest {
    private lateinit var dir: File

    @Before fun shop() {
        dir = Files.createTempDirectory("bks").toFile()
        testShop.reopen(dir)
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        val rice = Item(storeId = testShop.storeId, name = "Basmati Rice", openingStock = 500.0, salePrice = 120.0)
        testShop.saveItem(rice)
        repeat(300) { k ->
            testShop.saveEntry(
                Entry(
                    type = EntryType.SALE, storeId = rice.storeId,
                    lines = listOf(EntryLine(rice.id, rice.name, 1.0, 120.0 + k, 0.0, rice.unit)),
                ),
            )
        }
        testShop.imagesDir.mkdirs()
        File(testShop.imagesDir, "${rice.id}.jpg").writeBytes(byteArrayOf(1, 2, 3))
    }

    private fun emptyTheShop() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.imagesDir.listFiles()?.forEach { it.delete() }
    }

    private fun zipTo(f: File): File = f.also { AutoBackup.fullZip(testShop, it.outputStream()) }

    @Test fun aFullBackupHoldsTheDataFilesLinesAndComesBackWithItsPhotos() {
        val f = zipTo(File(dir, "plain.zip"))
        ZipInputStream(f.inputStream()).use { z ->
            assertEquals("stockbook.json", z.nextEntry?.name)
            val first = z.bufferedReader().readLine()
            assertEquals("the data file's format (one record per line)", 3, JSONObject(first).getInt("version"))
        }
        assertEquals(300, AutoBackup.verify({ f.inputStream() }, ""))
        emptyTheShop()
        AutoBackup.applyRestore(testShop, AutoBackup.prepareRestore(testShop, { f.inputStream() }))
        assertEquals(300, testShop.entries.size)
        assertEquals(listOf("Basmati Rice"), testShop.items.map { it.name })
        val photo = File(testShop.imagesDir, "${testShop.items.single().id}.jpg")
        assertArrayEquals(byteArrayOf(1, 2, 3), photo.readBytes())
    }

    @Test fun aLockedBackupIsSealedInPiecesAndChecked() {
        testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("chai-2026")) }
        val f = zipTo(File(dir, "locked.zip"))
        assertEquals("SBK2", String(f.readBytes().copyOf(4)))
        assertEquals(300, AutoBackup.verify({ f.inputStream() }, testShop.settings.backupKey))
        assertTrue(AutoBackup.isLocked { f.inputStream() })
        emptyTheShop()
        assertThrows(BackupCrypto.NeedsPassword::class.java) {
            AutoBackup.prepareRestore(testShop, { f.inputStream() })
        }
        assertThrows(BackupCrypto.WrongPassword::class.java) {
            AutoBackup.prepareRestore(testShop, { f.inputStream() }, "chai-2025")
        }
        AutoBackup.applyRestore(testShop, AutoBackup.prepareRestore(testShop, { f.inputStream() }, "chai-2026"))
        assertEquals(300, testShop.entries.size)
    }

    @Test fun aBackupCutShortOrDamagedIsRefusedBeforeTheShopIsTouched() {
        testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("chai-2026")) }
        val bytes = zipTo(File(dir, "locked.zip")).readBytes()
        val cut = bytes.copyOf(bytes.size - 40)
        assertTrue(runCatching { AutoBackup.verify(cut, testShop.settings.backupKey) }.isFailure)
        val flipped = bytes.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        assertTrue(runCatching { AutoBackup.verify(flipped, testShop.settings.backupKey) }.isFailure)
        val before = testShop.entries.size
        assertTrue(runCatching { AutoBackup.prepareRestore(testShop, { cut.inputStream() }, "chai-2026") }.isFailure)
        assertEquals("nothing replaced", before, testShop.entries.size)

        // A plain backup with one damaged record line: refused as a whole, never half a shop.
        testShop.updateSettings { it.copy(backupKey = "") }
        val lines = zipTo(File(dir, "plain.zip")).let { z ->
            ZipInputStream(z.inputStream()).use {
                it.nextEntry
                it.bufferedReader().readLines()
            }
        }
        val damaged = (lines.take(5) + "entries\t1\t1\t{not json" + lines.drop(5)).joinToString("\n").toByteArray()
        assertTrue(runCatching { AutoBackup.prepareRestore(testShop, { damaged.inputStream() }) }.isFailure)
        assertTrue(runCatching { AutoBackup.verify(damaged, "") }.isFailure)
        assertEquals(before, testShop.entries.size)
    }

    @Test fun olderBackupsStillRestore() {
        val key = BackupCrypto.newStoredKey("chai-2026")
        val oldJson = testShop.toJson().toString().toByteArray()
        val oldLocked = BackupCrypto.lock(oldJson, key) // SBK1, one sealed block
        assertEquals("SBK1", String(oldLocked.copyOf(4)))
        assertEquals(300, AutoBackup.verify(oldLocked, key))
        emptyTheShop()
        AutoBackup.restoreAny(testShop, oldLocked, "chai-2026")
        assertEquals(300, testShop.entries.size)
        emptyTheShop()
        AutoBackup.restoreAny(testShop, oldJson)
        assertEquals(listOf("Basmati Rice"), testShop.items.map { it.name })
    }
}
