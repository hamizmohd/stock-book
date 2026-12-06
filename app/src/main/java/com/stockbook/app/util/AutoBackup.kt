package com.stockbook.app.util

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.stockbook.app.data.storage.BackupHost
import com.stockbook.app.data.storage.ShopFileReader
import com.stockbook.app.data.storage.SnapshotWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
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
 *
 * Backups hold the same lines as the data file (version 3, one record per line) and are written, checked and
 * restored as streams: a big shop's backup (tens of MB) is never all in memory at once. Older single-JSON backups
 * still restore.
 */
object AutoBackup {
    private const val KEEP = 7

    /** The shop's data inside a full .zip backup. */
    private const val DATA = "stockbook.json"

    /** The tables a version-3 backup may hold (as in the data file). */
    private val TABLES = setOf(
        "stores", "categories", "items", "parties", "entries", "accounts", "staff", "bankLines", "priceLists", "audits",
        "attendance",
    )

    /** Where automatic backups go: `backups`, and `backups/<id>` for each other business ([Businesses]). */
    fun dir(ctx: Context): File {
        val base = baseDir(ctx)
        val id = Businesses.current(ctx)
        return if (id == Businesses.MAIN) base else File(base, id)
    }

    /** The first business's automatic backups; the others' are in folders named after them inside it. */
    fun baseDir(ctx: Context): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "backups")

    fun runIfDue(shop: BackupHost, ctx: Context, scope: CoroutineScope) {
        val s = shop.settings
        // A linked staff phone never backs up: its copy is the owner's data, kept on the owner phone.
        if (!s.autoBackup || s.staffLink != null) return
        // Once a day; after a failed one, at every start until it works again.
        if (s.backupProblemAt == 0L && System.currentTimeMillis() - s.lastAutoBackup < 20L * 3600 * 1000) return
        // Big shops have tens of MB of data: the lists are copied now and written off the main thread.
        val lines = shop.backupLines()
        val app = ctx.applicationContext
        shop.updateSettings { it.copy(lastAutoBackup = System.currentTimeMillis()) }
        scope.launch(Dispatchers.IO) { runCatching { write(shop, app, lines) } }
    }

    /** A copy of the shop has just left this phone and was checked (see Settings.lastSafeBackup). */
    fun markSafe(shop: BackupHost, now: Long = System.currentTimeMillis()) {
        shop.updateSettings { it.copy(lastSafeBackup = now, backupProblemAt = 0) }
    }

    /** Where a chosen backup folder is: off the phone, on it, or a place the app doesn't know. */
    enum class Place { OFF_PHONE, ON_PHONE, UNKNOWN }

    /**
     * Folders known to be off the phone (T7): a copy there survives losing the phone. Only these stop the "no copy
     * off this phone" reminder; any other place (a phone maker's file manager, an SD card app) keeps it going.
     * Where each name comes from:
     */
    private val OFF_PHONE = setOf(
        // Google Drive (both names seen on the Vivo test phone, Dec 2026).
        "com.google.android.apps.docs.storage",
        "com.google.android.apps.docs.storage.legacy",
        // A camera, player or drive plugged into the phone by USB (seen on the Vivo test phone).
        "com.android.mtp.documents",
        // Microsoft OneDrive and Dropbox, as their apps publish them (not installed on the test phones).
        "com.microsoft.skydrive.content.StorageAccessProvider",
        "com.dropbox.product.android.dbapp.document_provider.documents",
    )

    /** The phone's own storage (Downloads, internal storage, SD card, photos): lost with the phone. */
    private val ON_PHONE = setOf(
        "com.android.externalstorage.documents",
        "com.android.providers.downloads.documents",
        "com.android.providers.media.documents",
    )

    fun placeOf(uri: Uri): Place = when (uri.authority) {
        in OFF_PHONE -> Place.OFF_PHONE
        in ON_PHONE -> Place.ON_PHONE
        else -> Place.UNKNOWN
    }

    fun isOffPhone(uri: Uri): Boolean = placeOf(uri) == Place.OFF_PHONE

    /** A backup was written to [uri] and checked: a copy off the phone if [uri] is somewhere else, else just fine. */
    fun markChecked(shop: BackupHost, uri: Uri) {
        if (isOffPhone(uri)) markSafe(shop) else shop.updateSettings { it.copy(backupProblemAt = 0) }
    }

    /** The daily backup to the chosen folder failed or couldn't be read back: Home says so until one works. */
    fun markProblem(shop: BackupHost, now: Long = System.currentTimeMillis()) {
        shop.updateSettings { it.copy(backupProblemAt = now) }
    }

    // ---------- reading a backup file ----------

    /** Whether the backup that [open] opens is locked with a backup password (only its first bytes are read). */
    fun isLocked(open: () -> InputStream): Boolean = open().use { BackupCrypto.isLocked(head(it, 4)) }

    /** Up to [n] first bytes of [input]. */
    private fun head(input: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = input.read(b, got, n - got)
            if (r < 0) break
            got += r
        }
        return b.copyOf(got)
    }

    /** Peeks at the first [n] bytes of [input] without using them up. */
    private fun peek(input: BufferedInputStream, n: Int): ByteArray {
        input.mark(n)
        return head(input, n).also { input.reset() }
    }

    /** [input] with its lock taken off by [unlock] if it is a locked backup, as it is otherwise. */
    private fun unlocked(input: BufferedInputStream, unlock: (InputStream) -> InputStream): InputStream =
        if (BackupCrypto.isLocked(peek(input, 4))) unlock(input) else input

    private fun isZip(input: BufferedInputStream): Boolean =
        peek(input, 2).let { it.size == 2 && it[0] == 'P'.code.toByte() && it[1] == 'K'.code.toByte() }

    /** Lines of [input] as text, without closing it (a .zip entry's stream must stay open). */
    private fun lines(input: InputStream, line: (String) -> Unit) {
        val r = BufferedReader(InputStreamReader(input, Charsets.UTF_8))
        while (true) line(r.readLine() ?: break)
    }

    /**
     * Checks a backup file as it was written: opens it like a restore would (with the backup password's key if it is
     * locked), reads every record of the shop's data as it goes and returns the number of bills in it. Throws if it
     * can't be opened or read, so a backup that could never be restored is noticed now, not when it is needed.
     */
    fun verify(open: () -> InputStream, storedKey: String): Int = open().use { raw ->
        val plain =
            BufferedInputStream(unlocked(BufferedInputStream(raw)) { BackupCrypto.unlockingWithKey(it, storedKey) })
        if (isZip(plain)) {
            ZipInputStream(plain).use { z ->
                generateSequence { z.nextEntry }.firstOrNull { it.name == DATA } ?: error("No data in this backup")
                countBills(z)
            }
        } else {
            countBills(plain)
        }
    }

    /** As [verify], for a backup already in memory (small backups, tests). */
    fun verify(file: ByteArray, storedKey: String): Int = verify({ file.inputStream() }, storedKey)

    /** Reads a backup's data line by line, checking every record, and counts the bills. */
    private fun countBills(input: InputStream): Int {
        var first: String? = null
        var v3 = false
        var bills = 0
        val legacy = StringBuilder()
        lines(input) { line ->
            when {
                first == null -> {
                    first = line
                    v3 = runCatching { JSONObject(line).optInt("version") }.getOrNull() == 3
                    if (!v3) legacy.append(line)
                }

                !v3 -> legacy.append('\n').append(line)

                line.isEmpty() -> Unit

                else -> {
                    val p = line.split('\t', limit = 4)
                    check(p.size == 4 && p[0] in TABLES) { "A record in this backup is damaged" }
                    JSONObject(p[3])
                    if (p[0] == "entries") bills++
                }
            }
        }
        checkNotNull(first) { ShopFileReader.NOT_A_BACKUP }
        if (v3) return bills
        // An older backup: one JSON object (small enough to read whole).
        val o = JSONObject(legacy.toString())
        check(o.has("settings") || o.has("items") || o.has("entries")) { "Not a Stock Book backup" }
        return o.optJSONArray("entries")?.length() ?: 0
    }

    // ---------- writing a backup ----------

    /** [out] locked with the backup password if the owner set one (closing it writes the last sealed piece). */
    private fun protect(shop: BackupHost, out: OutputStream): OutputStream =
        shop.settings.backupKey.takeIf { it.isNotBlank() }?.let { BackupCrypto.locking(out, it) } ?: out

    /** Writes the backup's [lines] to [out] (locked if a backup password is set) and closes it. */
    private fun writeLines(shop: BackupHost, out: OutputStream, lines: (SnapshotWriter) -> Unit) {
        protect(shop, out).bufferedWriter(Charsets.UTF_8).use { w ->
            lines { text ->
                w.write(text)
                w.write('\n'.code)
            }
        }
    }

    /** Returns null on success, or a short error message. Call off the main thread. */
    fun runNow(shop: BackupHost, ctx: Context): String? {
        val err = write(shop, ctx, shop.backupLines())
        shop.updateSettings { it.copy(lastAutoBackup = System.currentTimeMillis()) }
        return err
    }

    // Lint's Recycle check reports the backup-folder stream as never closed, but it is closed by use{} (lint does not
    // follow use{} on a nullable stream). Nothing else in this function opens a resource.
    @SuppressLint("Recycle")
    private fun write(shop: BackupHost, ctx: Context, lines: (SnapshotWriter) -> Unit): String? {
        val name = "StockBook_auto_" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"
        var err: String? = null
        runCatching {
            val d = dir(ctx).apply { mkdirs() }
            writeLines(shop, File(d, name).outputStream(), lines)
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
                writeLines(shop, ctx.contentResolver.openOutputStream(doc) ?: error("could not open file"), lines)
                // Read it back from the folder and open it like a restore would: only then is it a real copy.
                verify({
                    ctx.contentResolver.openInputStream(doc) ?: error("could not read the copy")
                }, shop.settings.backupKey)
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
     * password if one is set, written to [out] as it is made and closed. [lines] are copied on the calling thread.
     */
    fun fullZip(shop: BackupHost, out: OutputStream, lines: (SnapshotWriter) -> Unit = shop.backupLines()) {
        ZipOutputStream(protect(shop, out).buffered()).use { z ->
            z.putNextEntry(ZipEntry(DATA))
            val w = z.writer(Charsets.UTF_8)
            lines { text ->
                w.write(text)
                w.write('\n'.code)
            }
            w.flush()
            z.closeEntry()
            shop.imagesDir.listFiles()?.filter { it.isFile && it.name.endsWith(".jpg") }?.forEach { f ->
                z.putNextEntry(ZipEntry("images/" + f.name))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    /** As [fullZip], in memory (small shops, tests). */
    fun fullZip(shop: BackupHost): ByteArray = ByteArrayOutputStream().also { fullZip(shop, it) }.toByteArray()

    // ---------- restoring ----------

    /** A backup read and checked in full, ready to replace the shop ([applyRestore]). */
    class PreparedRestore internal constructor(
        internal val data: ShopFileReader.Loaded,
        /** Item photos from a full backup, unpacked here until the restore is applied. */
        internal val photos: File?,
    )

    /**
     * Reads a full .zip backup (data + photos) or a plain .json backup, locked with a backup password or not (older
     * backups never are), as a stream, and checks all of it. Call off the main thread; nothing changes until
     * [applyRestore]. Throws [BackupCrypto.NeedsPassword] if it is locked and no [password] was given,
     * [BackupCrypto.WrongPassword] if the password is wrong, or another exception if it isn't a Stock Book backup
     * or is damaged.
     */
    fun prepareRestore(shop: BackupHost, open: () -> InputStream, password: String? = null): PreparedRestore =
        open().use { raw ->
            val plain = BufferedInputStream(
                unlocked(BufferedInputStream(raw)) {
                    BackupCrypto.unlocking(it, password ?: throw BackupCrypto.NeedsPassword())
                },
            )
            if (isZip(plain)) readZip(shop, plain) else PreparedRestore(shop.readBackup(reader(plain)), null)
        }

    /** A line source for [ShopFileReader] over [input]. */
    private fun reader(input: InputStream): ((String) -> Unit) -> Boolean = { line ->
        lines(input, line)
        true
    }

    private fun readZip(shop: BackupHost, input: InputStream): PreparedRestore {
        val photos = File(shop.imagesDir.parentFile ?: shop.imagesDir, "images.restoring").apply {
            deleteRecursively()
            mkdirs()
        }
        var data: ShopFileReader.Loaded? = null
        runCatching {
            ZipInputStream(input).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    val n = e.name
                    if (n == DATA) {
                        data = shop.readBackup(reader(z))
                    } else if (n.startsWith("images/") && n.endsWith(".jpg") && !n.contains("..")) {
                        File(photos, File(n).name).outputStream().use { z.copyTo(it) }
                    }
                    e = z.nextEntry
                }
            }
        }.onFailure {
            photos.deleteRecursively()
            throw it
        }
        return PreparedRestore(data ?: error("No data in this backup"), photos)
    }

    /**
     * Replaces the shop with a backup read by [prepareRestore]. Main thread. With [switchEncryption] the data file's
     * encryption is switched to match the restored settings at once; the app does that in the background instead.
     */
    fun applyRestore(shop: BackupHost, restore: PreparedRestore, switchEncryption: Boolean = true) {
        shop.applyBackup(restore.data)
        restore.photos?.let { dir ->
            shop.imagesDir.mkdirs()
            dir.listFiles()?.forEach { f -> f.copyTo(File(shop.imagesDir, f.name), overwrite = true) }
            dir.deleteRecursively()
            Photos.version.intValue++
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
        if (switchEncryption) shop.setDataEncryption(shop.settings.backupKey.isNotBlank())
    }

    /** Reads and restores a backup held in memory in one go (small backups, tests). */
    fun restoreAny(shop: BackupHost, file: ByteArray, password: String? = null) =
        applyRestore(shop, prepareRestore(shop, { file.inputStream() }, password))

    /** Backups on this phone, newest first. */
    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() } ?: emptyList()
}
