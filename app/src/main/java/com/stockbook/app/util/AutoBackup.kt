package com.stockbook.app.util

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.stockbook.app.data.storage.BackupHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

    fun runIfDue(shop: BackupHost, ctx: Context, scope: CoroutineScope) {
        val s = shop.settings
        // A linked staff phone never backs up: its copy is the owner's data, kept on the owner phone.
        if (!s.autoBackup || s.staffLink != null) return
        // Once a day; after a failed one, at every start until it works again.
        if (s.backupProblemAt == 0L && System.currentTimeMillis() - s.lastAutoBackup < 20L * 3600 * 1000) return
        // Big shops have tens of MB of data: serialize and write off the main thread.
        val make = shop.snapshotMaker()
        val app = ctx.applicationContext
        shop.updateSettings { it.copy(lastAutoBackup = System.currentTimeMillis()) }
        scope.launch(Dispatchers.IO) { runCatching { write(shop, app, make()) } }
    }

    /** A copy of the shop has just left this phone and was checked (see Settings.lastSafeBackup). */
    fun markSafe(shop: BackupHost, now: Long = System.currentTimeMillis()) {
        shop.updateSettings { it.copy(lastSafeBackup = now, backupProblemAt = 0) }
    }

    /**
     * The phone's own storage (Downloads, internal storage, SD card, photos): a copy there is lost with the phone, so
     * it doesn't count as a copy off the phone. Google Drive, OneDrive, a PC over USB and the like do.
     */
    private val ON_PHONE = setOf(
        "com.android.externalstorage.documents",
        "com.android.providers.downloads.documents",
        "com.android.providers.media.documents",
    )

    fun isOffPhone(uri: Uri): Boolean = uri.authority !in ON_PHONE

    /** A backup was written to [uri] and checked: a copy off the phone if [uri] is somewhere else, else just fine. */
    fun markChecked(shop: BackupHost, uri: Uri) {
        if (isOffPhone(uri)) markSafe(shop) else shop.updateSettings { it.copy(backupProblemAt = 0) }
    }

    /** The daily backup to the chosen folder failed or couldn't be read back: Home says so until one works. */
    fun markProblem(shop: BackupHost, now: Long = System.currentTimeMillis()) {
        shop.updateSettings { it.copy(backupProblemAt = now) }
    }

    /**
     * Checks a backup file as it was written: opens it like a restore would (with the backup password's key if it is
     * locked), reads the shop's data and returns the number of bills in it. Throws if it can't be opened or read, so
     * a backup that could never be restored is noticed now, not when it is needed.
     */
    fun verify(file: ByteArray, storedKey: String): Int {
        val bytes = if (BackupCrypto.isLocked(file)) BackupCrypto.unlockWithKey(file, storedKey) else file
        val json = if (bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            ZipInputStream(bytes.inputStream()).use { z ->
                generateSequence { z.nextEntry }.firstOrNull { it.name == "stockbook.json" }
                    ?: error("No data in this backup")
                z.readBytes().toString(Charsets.UTF_8)
            }
        } else {
            bytes.toString(Charsets.UTF_8)
        }
        val o = org.json.JSONObject(json)
        check(o.has("settings") || o.has("items") || o.has("entries")) { "Not a Stock Book backup" }
        return o.optJSONArray("entries")?.length() ?: 0
    }

    /** The backup as it goes into a file: locked with the backup password if the owner set one. */
    fun protect(shop: BackupHost, plain: ByteArray): ByteArray =
        shop.settings.backupKey.takeIf { it.isNotBlank() }?.let { BackupCrypto.lock(plain, it) } ?: plain

    /** Returns null on success, or a short error message. */
    fun runNow(shop: BackupHost, ctx: Context): String? {
        val err = write(shop, ctx, shop.toJson().toString())
        shop.updateSettings { it.copy(lastAutoBackup = System.currentTimeMillis()) }
        return err
    }

    // Lint's Recycle check reports the backup-folder stream as never closed, but it is closed by use{} (lint does not
    // follow use{} on a nullable stream). Nothing else in this function opens a resource.
    @SuppressLint("Recycle")
    private fun write(shop: BackupHost, ctx: Context, json: String): String? {
        val bytes = protect(shop, json.toByteArray())
        val name = "StockBook_auto_" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"
        var err: String? = null
        runCatching {
            val d = dir(ctx).apply { mkdirs() }
            File(d, name).writeBytes(bytes)
            d.listFiles { f ->
                f.name.startsWith("StockBook_auto_")
            }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        }.onFailure { err = "Phone backup failed: ${it.message}" }
        val folder = shop.settings.backupFolder
        if (folder.isNotBlank()) {
            runCatching {
                val tree = folder.toUri()
                val parent = DocumentsContract.buildDocumentUriUsingTree(
                    tree,
                    DocumentsContract.getTreeDocumentId(tree),
                )
                val doc = DocumentsContract.createDocument(ctx.contentResolver, parent, "application/json", name)
                    ?: error("could not create file")
                ctx.contentResolver.openOutputStream(doc)?.use { it.write(bytes) } ?: error("could not open file")
                // Read it back from the folder and open it like a restore would: only then is it a real copy.
                val back = ctx.contentResolver.openInputStream(doc)?.use { it.readBytes() }
                check(back != null && back.contentEquals(bytes)) { "the copy in the folder differs" }
                verify(back, shop.settings.backupKey)
                markChecked(shop, tree)
            }.onFailure {
                markProblem(shop)
                err = "Couldn't write to your backup folder. Choose it again in Settings."
            }
        }
        return err
    }

    /**
     * Full backup: data + item photos in one .zip (for Google Drive, WhatsApp, a PC...), locked with the backup
     * password if one is set.
     */
    fun fullZip(shop: BackupHost): ByteArray = protect(shop, plainZip(shop))

    private fun plainZip(shop: BackupHost): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("stockbook.json"))
            z.write(shop.toJson().toString().toByteArray())
            z.closeEntry()
            shop.imagesDir.listFiles()?.filter { it.isFile && it.name.endsWith(".jpg") }?.forEach { f ->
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
    fun restoreAny(shop: BackupHost, file: ByteArray, password: String? = null) {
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
            shop.restore(json ?: error("No data in this backup"))
            shop.imagesDir.mkdirs()
            photos.forEach { (name, b) -> File(shop.imagesDir, File(name).name).writeBytes(b) }
            Photos.version.intValue++
        } else {
            shop.restore(bytes.toString(Charsets.UTF_8))
        }
        // Pairing and bill-number identity belong to a phone, not to the shop backup. A replacement phone
        // must pair again and receive its own series before creating bills.
        shop.updateSettings {
            it.copy(
                deviceId = java.util.UUID.randomUUID().toString(), syncPeer = "", syncCode = "", lastSync = 0,
                peerClock = 0,
            )
        }
        // The restored settings say whether the data file should be encrypted (a backup password came with it).
        shop.setDataEncryption(shop.settings.backupKey.isNotBlank())
    }

    /** Backups on this phone, newest first. */
    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() } ?: emptyList()
}
