package com.stockbook.app

import com.stockbook.app.data.storage.LinkSecrets
import com.stockbook.app.data.storage.RestoreFiles
import com.stockbook.app.util.Businesses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RestoreFilesTest {
    @Test fun damagedRollbackNeverDeletesTheCurrentShop() {
        val dir = Files.createTempDirectory("restore-damaged").toFile()
        File(dir, "stockbook.json").writeText("old")
        val transaction = RestoreFiles.forShop(dir)
        transaction.prepare()
        transaction.activate()
        File(dir, "stockbook.json").writeText("current")
        File(dir, ".restore-rollback/records/stockbook.json").writeText("damaged")
        assertThrows(IllegalStateException::class.java) { RestoreFiles.recoverIfNeeded(dir) }
        assertEquals("current", File(dir, "stockbook.json").readText())
    }

    @Test fun interruptedRestoreRecoversRecordsEncryptionIdentityAndPhotoBytes() {
        val dir = Files.createTempDirectory("restore-transaction").toFile()
        val photos = Businesses.imagesDirFor(dir).apply { mkdirs() }
        File(dir, "stockbook.json").writeText("old records")
        File(photos, "same.jpg").writeText("old photo")
        val transaction = RestoreFiles.forShop(dir)
        transaction.prepare()
        transaction.activate()
        File(dir, "stockbook.json").writeText("new records")
        File(dir, "stockbook.key").writeText("new key")
        val staged = File(dir, "staged").apply { mkdirs() }
        File(staged, "same.jpg").writeText("new photo")
        transaction.replacePhotos(staged)
        RestoreFiles.recoverIfNeeded(dir)
        assertEquals("old records", File(dir, "stockbook.json").readText())
        assertEquals("old photo", File(photos, "same.jpg").readText())
        assertFalse(File(dir, "stockbook.key").exists())
        RestoreFiles.recoverIfNeeded(dir)
        assertEquals("old records", File(dir, "stockbook.json").readText())
    }

    @Test fun anotherBusinessWithoutPhotosRecoversWithItsStaffPhoneSecrets() {
        val filesDir = Files.createTempDirectory("restore-business").toFile()
        val dir = File(filesDir, "businesses/b2").apply { mkdirs() }
        File(dir, "stockbook.json").writeText("old")
        val links = LinkSecrets.forDataDir(dir).apply { writeText("old secrets") }
        RestoreFiles.forShop(dir).apply {
            prepare()
            activate()
        }
        File(dir, "stockbook.json").writeText("half restored")
        links.writeText("other secrets")
        assertFalse("It never had a photo", Businesses.imagesDirFor(dir).parentFile!!.exists())
        RestoreFiles.recoverIfNeeded(dir)
        assertEquals("old", File(dir, "stockbook.json").readText())
        assertEquals("old secrets", links.readText())
        assertFalse("Recovery is finished", File(dir, ".restore-rollback").exists())
    }

    @Test fun committedRestoreSurvivesRecoveryCheck() {
        val dir = Files.createTempDirectory("restore-commit").toFile()
        File(dir, "stockbook.json").writeText("old")
        val transaction = RestoreFiles.forShop(dir)
        transaction.prepare()
        transaction.activate()
        File(dir, "stockbook.json").writeText("new")
        transaction.commit()
        RestoreFiles.recoverIfNeeded(dir)
        assertEquals("new", File(dir, "stockbook.json").readText())
    }
}
