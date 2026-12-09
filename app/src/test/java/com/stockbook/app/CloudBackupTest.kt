package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.cloud.CloudBackup
import com.stockbook.app.data.cloud.CloudCopy
import com.stockbook.app.data.cloud.CloudError
import com.stockbook.app.data.cloud.CloudFile
import com.stockbook.app.data.cloud.CloudState
import com.stockbook.app.data.cloud.DriveStore
import com.stockbook.app.data.cloud.RecoveryCode
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupCrypto
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneId

/**
 * The shop's copies in Google Drive, end to end over HTTP ([FakeDrive]): a copy made on one phone comes back on a new
 * phone with its photos, with the backup password or the recovery code; nothing is sent when nothing changed, photos
 * go up once, a copy Drive got wrong is never counted as safe, and older copies and photos are thinned out over time.
 */
class CloudBackupTest {
    private val dir: File = Files.createTempDirectory("cloud").toFile()
    private val drive = FakeDrive()
    private var clock = drive.now
    private val cloud = CloudBackup(
        DriveStore(drive.tokens, drive.url, pause = { }),
        File(dir, "temp"),
        now = { clock },
        zone = ZoneId.of("UTC"),
    )
    private val state = CloudState(File(dir, "phone1/${CloudState.FILE}"))
    private lateinit var rice: Item

    @Before fun shop() {
        testShop.reopen(File(dir, "phone1"))
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings {
            it.copy(businessName = "Gupta Store", backupKey = BackupCrypto.newStoredKey(PASSWORD))
        }
        rice = Item(storeId = testShop.storeId, name = "Basmati Rice", openingStock = 50.0, salePrice = 120.0)
        testShop.saveItem(rice)
        repeat(3) { sell(120.0 + it) }
        testShop.imagesDir.mkdirs()
        File(testShop.imagesDir, "${rice.id}.jpg").writeBytes(PHOTO)
    }

    @After fun stop() = drive.close()

    private fun sell(price: Double) {
        val line = EntryLine(rice.id, rice.name, 1.0, price, 0.0, rice.unit)
        testShop.saveEntry(Entry(type = EntryType.SALE, storeId = rice.storeId, lines = listOf(line)))
    }

    private fun backup(recovery: String? = null) = cloud.backup(testShop, "main", state, recovery)

    private fun saved(recovery: String? = null) = backup(recovery) as CloudBackup.Outcome.Saved

    private fun later(minutes: Long) {
        clock += minutes * 60_000
    }

    /** A new phone: an empty shop in another folder. */
    private fun newPhone() = testShop.reopen(File(dir, "phone2"))

    private fun restore(copy: CloudCopy, key: String): CloudBackup.Restoring =
        cloud.prepare(testShop, copy, key).also { AutoBackup.applyRestore(testShop, it.prepared) }

    @Test fun aCopyComesBackOnANewPhoneWithItsPhotos() {
        val saved = saved()
        assertEquals(1, saved.photosSent)
        assertEquals(3, saved.copy.bills)
        assertEquals(clock, state.lastCopy)
        assertTrue("the state is kept on the phone", File(dir, "phone1/${CloudState.FILE}").exists())
        assertEquals(1, drive.named("sb1.main.snap.").size)
        assertEquals(1, drive.named("sb1.main.photo.").size)
        assertFalse(
            "nothing readable leaves the phone",
            drive.files.values.any {
                "Basmati" in String(it.bytes, Charsets.ISO_8859_1)
            },
        )

        newPhone()
        val copy = cloud.copies().single()
        assertEquals(3, copy.bills)
        val back = restore(copy, cloud.keyFor(copy, PASSWORD))
        assertEquals("Gupta Store", back.business)
        assertEquals(0, back.missingPhotos)
        assertEquals(listOf("Basmati Rice"), testShop.items.map { it.name })
        assertEquals(3, testShop.entries.size)
        assertArrayEquals(PHOTO, File(testShop.imagesDir, "${rice.id}.jpg").readBytes())
        val sameKey = cloud.keyFor(copy, PASSWORD)
        assertEquals("the new phone goes on with the same key", testShop.settings.backupKey, sameKey)
        cloud.clearDownloads()
        assertTrue(File(dir, "temp").listFiles().orEmpty().isEmpty())
    }

    @Test fun nothingIsSentWhenNothingChanged() {
        saved()
        val sent = drive.requests.size
        later(60)
        assertEquals(CloudBackup.Outcome.Unchanged, backup())
        testShop.updateSettings { it.copy(lastAutoBackup = clock) }
        assertEquals("a time the app records itself is not a change", CloudBackup.Outcome.Unchanged, backup())
        assertEquals("not even a list was asked for", sent, drive.requests.size)

        sell(200.0)
        val next = saved()
        assertEquals("the photo was already there", 0, next.photosSent)
        assertEquals(4, next.copy.bills)
        assertEquals(2, drive.named("sb1.main.snap.").size)
    }

    @Test fun aWrongPasswordOpensNothing() {
        saved()
        newPhone()
        val copy = cloud.copies().single()
        assertThrows(BackupCrypto.WrongPassword::class.java) { cloud.keyFor(copy, "chai-2025") }
    }

    @Test fun theRecoveryCodeOpensACopyWhenThePasswordIsForgotten() {
        val code = RecoveryCode.generate()
        assertTrue(RecoveryCode.looksValid(code))
        saved(RecoveryCode.storedKey(code))
        val key = testShop.settings.backupKey
        newPhone()
        val copy = cloud.copies().single()
        val typed = code.lowercase().replace("-", " ")
        assertEquals("typed in small letters with spaces", key, cloud.keyFromRecovery(copy, typed))
        assertThrows(BackupCrypto.WrongPassword::class.java) { cloud.keyFromRecovery(copy, RecoveryCode.generate()) }
        restore(copy, cloud.keyFromRecovery(copy, code))
        assertEquals(3, testShop.entries.size)
    }

    @Test fun aNewPasswordSendsPhotosAgainAndMovesTheRecoveryFile() {
        val code = RecoveryCode.generate()
        val recovery = RecoveryCode.storedKey(code)
        saved(recovery)
        testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("new-pass-7")) }
        later(1)
        val next = saved(recovery)
        assertEquals("photos are locked with the new key too", 1, next.photosSent)
        assertNotEquals(cloud.copies().last().keyId, next.copy.keyId)
        assertEquals("the older copy keeps its photos", 2, drive.named("sb1.main.photo.").size)
        assertEquals(1, drive.named("sb1.main.recovery").size)
        assertEquals(testShop.settings.backupKey, cloud.keyFromRecovery(cloud.copies().first(), code))
        assertThrows(CloudBackup.NoRecovery::class.java) { cloud.keyFromRecovery(cloud.copies().last(), code) }
    }

    @Test fun aNewRecoveryCodeIsSentEvenWhenNothingElseChanged() {
        saved()
        val code = RecoveryCode.generate()
        later(1)
        val next = backup(RecoveryCode.storedKey(code))
        assertTrue(next is CloudBackup.Outcome.Saved)
        assertEquals(testShop.settings.backupKey, cloud.keyFromRecovery(cloud.copies().first(), code))
    }

    @Test fun withoutARecoveryFileTheCodeCantHelp() {
        saved()
        assertThrows(CloudBackup.NoRecovery::class.java) {
            cloud.keyFromRecovery(cloud.copies().single(), RecoveryCode.generate())
        }
    }

    @Test fun aCopyDriveGotWrongIsDeletedAndNotCountedAsSafe() {
        drive.badMd5 = true
        val e = assertThrows(CloudError::class.java) { backup() }
        assertEquals(CloudError.Kind.DAMAGED, e.kind)
        assertEquals(0, state.lastCopy)
        assertTrue("nothing half-checked is left", drive.files.isEmpty())
        assertTrue(File(dir, "temp").listFiles().orEmpty().isEmpty())
    }

    @Test fun aDamagedDownloadIsRefusedBeforeTheShopIsTouched() {
        saved()
        drive.badMd5 = true
        val copy = cloud.copies().single()
        val e = assertThrows(CloudError::class.java) { cloud.keyFor(copy, PASSWORD) }
        assertEquals(CloudError.Kind.DAMAGED, e.kind)
        assertEquals(3, testShop.entries.size)
    }

    @Test fun aPhotoMissingFromDriveDoesNotStopTheRestore() {
        saved()
        drive.named("sb1.main.photo.").forEach { drive.files.remove(it.id) }
        newPhone()
        val copy = cloud.copies().single()
        val back = restore(copy, cloud.keyFor(copy, PASSWORD))
        assertEquals(1, back.missingPhotos)
        assertEquals(3, testShop.entries.size)
        assertFalse(File(testShop.imagesDir, "${rice.id}.jpg").exists())
    }

    @Test fun withoutABackupPasswordNothingIsSent() {
        testShop.updateSettings { it.copy(backupKey = "") }
        assertThrows(CloudBackup.NoPassword::class.java) { backup() }
        assertTrue(drive.requests.isEmpty())
    }

    @Test fun copiesOfOneDayAreThinnedToTheNewest() {
        repeat(6) {
            sell(300.0 + it)
            later(60)
            saved()
        }
        assertEquals(CloudBackup.KEEP_NEWEST, drive.named("sb1.main.snap.").size)
        assertEquals(CloudBackup.KEEP_NEWEST, cloud.copies().size)
    }

    @Test fun olderCopiesKeepOnePerDayWeekAndMonth() {
        val day = 86_400_000L
        val copies = (0 until 4 * 500).map { k ->
            val at = clock - k * day / 4
            CloudCopy(CloudFile("c$k", "n$k", 1, null, at, emptyMap()), "main", at, 1, "key")
        }
        val kept = cloud.kept(copies)
        assertTrue(copies.first() in kept)
        assertTrue("one a day for a week", kept.count { clock - it.at < 7 * day } >= 7)
        assertTrue("nothing older than a year", kept.all { clock - it.at <= CloudBackup.KEEP_MONTHS * 31 * day })
        assertTrue("about ${kept.size}", kept.size in 20..28)
    }

    @Test fun aPhotoOutOfTheShopIsRemovedFromDriveAfterAYear() {
        saved()
        File(testShop.imagesDir, "${rice.id}.jpg").delete()
        later(24 * 60)
        saved()
        assertEquals("kept for now: older copies show it", 1, drive.named("sb1.main.photo.").size)
        later((CloudBackup.PHOTO_DAYS + 1) * 24 * 60)
        sell(500.0)
        saved()
        assertTrue(drive.named("sb1.main.photo.").isEmpty())
    }

    private companion object {
        const val PASSWORD = "chai-2026"
        val PHOTO = byteArrayOf(-1, -40, -1, 1, 2, 3)
    }
}
