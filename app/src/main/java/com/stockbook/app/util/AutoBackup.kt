package com.stockbook.app.util

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.stockbook.app.data.Db
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Daily automatic backup. Runs when the app is opened and the last backup is older than ~20 hours.
 * Always writes to the app's own folder on the phone (last 7 kept) and, if the user picked one,
 * to their chosen folder too (that copy survives uninstalling the app).
 */
object AutoBackup {
    private const val KEEP = 7

    fun dir(ctx: Context): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "backups")

    fun runIfDue(ctx: Context) {
        val s = Db.settings
        if (!s.autoBackup) return
        if (System.currentTimeMillis() - s.lastAutoBackup < 20L * 3600 * 1000) return
        // Big shops have tens of MB of data: serialize and write off the main thread.
        val make = Db.snapshotMaker()
        val app = ctx.applicationContext
        Db.updateSettings { it.copy(lastAutoBackup = System.currentTimeMillis()) }
        Thread { runCatching { write(app, make()) } }.start()
    }

    /** The backup as it goes into a file: locked with the backup password if the owner set one. */
    fun protect(plain: ByteArray): ByteArray =
        Db.settings.backupKey.takeIf { it.isNotBlank() }?.let { BackupCrypto.lock(plain, it) } ?: plain

    /** Returns null on success, or a short error message. */
    fun runNow(ctx: Context): String? {
        val err = write(ctx, Db.toJson().toString())
        Db.updateSettings { it.copy(lastAutoBackup = System.currentTimeMillis()) }
        return err
    }

    // Lint's Recycle check reports the backup-folder stream as never closed, but it is closed by use{} (lint does not
    // follow use{} on a nullable stream). Nothing else in this function opens a resource.
    @SuppressLint("Recycle")
    private fun write(ctx: Context, json: String): String? {
        val bytes = protect(json.toByteArray())
        val name = "StockBook_auto_" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"
        var err: String? = null
        runCatching {
            val d = dir(ctx).apply { mkdirs() }
            File(d, name).writeBytes(bytes)
            d.listFiles { f ->
                f.name.startsWith("StockBook_auto_")
            }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        }.onFailure { err = "Phone backup failed: ${it.message}" }
        val folder = Db.settings.backupFolder
        if (folder.isNotBlank()) {
            runCatching {
                val tree = folder.toUri()
                val parent = DocumentsContract.buildDocumentUriUsingTree(
                    tree,
                    DocumentsContract.getTreeDocumentId(tree),
                )
                val doc = DocumentsContract.createDocument(ctx.contentResolver, parent, "application/json", name)
                    ?: error("could not create file")
                ctx.contentResolver.openOutputStream(doc)?.use { it.write(bytes) }
            }.onFailure { err = "Couldn't write to your backup folder. Choose it again in Settings." }
        }
        return err
    }

    /**
     * Full backup: data + item photos in one .zip (for Google Drive, WhatsApp, a PC...), locked with the backup
     * password if one is set.
     */
    fun fullZip(): ByteArray = protect(plainZip())

    private fun plainZip(): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("stockbook.json"))
            z.write(Db.toJson().toString().toByteArray())
            z.closeEntry()
            Db.imagesDir.listFiles()?.filter { it.isFile && it.name.endsWith(".jpg") }?.forEach { f ->
                z.putNextEntry(ZipEntry("images/" + f.name))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    /**
     * Restores a full .zip backup (data + photos) or a plain .json backup, locked with a backup password or not
     * (older backups never are). Throws [BackupCrypto.NeedsPassword] if it is locked and no [password] was given,
     * [BackupCrypto.WrongPassword] if the password is wrong, or another exception if it isn't a Stock Book backup.
     */
    fun restoreAny(file: ByteArray, password: String? = null) {
        val bytes = if (BackupCrypto.isLocked(file)) {
            BackupCrypto.unlock(file, password ?: throw BackupCrypto.NeedsPassword())
        } else {
            file
        }
        if (bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            var json: String? = null
            val photos = HashMap<String, ByteArray>()
            ZipInputStream(bytes.inputStream()).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    val n = e.name
                    if (n == "stockbook.json") {
                        json = z.readBytes().toString(Charsets.UTF_8)
                    } else if (n.startsWith("images/") && n.endsWith(".jpg") &&
                        !n.contains("..")
                    ) {
                        photos[n.removePrefix("images/")] = z.readBytes()
                    }
                    e = z.nextEntry
                }
            }
            Db.restore(json ?: error("No data in this backup"))
            Db.imagesDir.mkdirs()
            photos.forEach { (name, b) -> File(Db.imagesDir, File(name).name).writeBytes(b) }
            Photos.version.intValue++
        } else {
            Db.restore(bytes.toString(Charsets.UTF_8))
        }
        // The restored settings say whether the data file should be encrypted (a backup password came with it).
        Db.setDataEncryption(Db.settings.backupKey.isNotBlank())
    }

    /** Backups on this phone, newest first. */
    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() } ?: emptyList()
}
