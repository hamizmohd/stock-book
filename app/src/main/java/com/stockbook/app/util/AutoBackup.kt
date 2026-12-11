package com.stockbook.app.util

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.stockbook.app.data.Settings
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
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Daily automatic backup. Runs when the app is opened or comes back to the front and the last one is older than ~20
 * hours (after a failure, every hour). Always writes to the app's own folder on the phone (last 7 kept) and, if the
 * user picked one, to their chosen folder too (that copy survives uninstalling the app; see [BackupFolder]).
 * Before a restore replaces the shop, the shop as it was is saved next to them ([saveBeforeRestore]).
 *
 * Backups hold the same lines as the data file (version 3, one record per line) and are written, checked and
 * restored as streams: a big shop's backup (tens of MB) is never all in memory at once. Older single-JSON backups
 * still restore.
 */
object AutoBackup {
    /** Classifies a backup-read failure without exposing storage implementation types to screens. */
    fun outOfMemory(e: Throwable): Boolean = ShopFileReader.outOfMemory(e)
    private const val KEEP = 7

    /** "Before the restore" copies kept ([saveBeforeRestore]). */
    private const val KEEP_BEFORE_RESTORE = 3
    private const val AUTO = "StockBook_auto_"
    private const val BEFORE_RESTORE = "StockBook_before_restore_"
    private const val DAILY_MS = 20L * 3_600_000
    private const val RETRY_MS = 3_600_000L

    /** A daily backup is being written: no second one starts meanwhile. */
    private val running = AtomicBoolean(false)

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

    /**
     * Writes the daily backup in the background if one is due ([isDue]). A linked staff phone never backs up (its
     * copy is the owner's data, kept on the owner phone), and a new shop waits for its first item, party or bill: a
     * backup of nothing would only look like one.
     */
    fun runIfDue(shop: BackupHost, ctx: Context, scope: CoroutineScope, now: Long = System.currentTimeMillis()) {
        val s = shop.settings
        if (!s.autoBackup || s.staffLink != null || !shop.hasData) return
        if (!isDue(s, now)) return
        if (!running.compareAndSet(false, true)) return
        // Big shops have tens of MB of data: the lists are copied now and written off the main thread.
        val lines = shop.backupLines()
        val app = ctx.applicationContext
        scope.launch(Dispatchers.IO) {
            try {
                write(shop, app, lines)
            } finally {
                running.set(false)
            }
        }
    }

    /**
     * Once a day; after a failure (on the phone or in the chosen folder), every hour until one works. A clock set
     * back counts as due, so a wrong date can't stop backups.
     */
    fun isDue(s: Settings, now: Long): Boolean {
        val failedAt = maxOf(s.backupProblemAt, s.phoneBackupFailedAt)
        val since = now - if (failedAt != 0L) failedAt else s.lastAutoBackup
        return since < 0 || since >= if (failedAt != 0L) RETRY_MS else DAILY_MS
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
    fun verify(open: () -> InputStream, storedKey: String): Int = contents(open, storedKey).bills

    /** What a backup holds, as shown before restoring it. */
    data class Contents(val items: Int, val bills: Int) {
        val isEmpty: Boolean get() = items == 0 && bills == 0
    }

    /** As [verify], and also counts the items: reads and checks the whole backup. */
    fun contents(open: () -> InputStream, storedKey: String): Contents = open().use { raw ->
        val plain =
            BufferedInputStream(unlocked(BufferedInputStream(raw)) { BackupCrypto.unlockingWithKey(it, storedKey) })
        if (isZip(plain)) {
            ZipInputStream(plain).use { z ->
                generateSequence { z.nextEntry }.firstOrNull { it.name == DATA } ?: error("No data in this backup")
                count(z)
            }
        } else {
            count(plain)
        }
    }

    /** As [verify], for a backup already in memory (small backups, tests). */
    fun verify(file: ByteArray, storedKey: String): Int = verify({ file.inputStream() }, storedKey)

    /** Reads a backup's data line by line, checking every record, and counts the items and bills. */
    private fun count(input: InputStream): Contents {
        var first: String? = null
        var v3 = false
        var bills = 0
        var items = 0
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
                    if (p[0] == "items") items++
                }
            }
        }
        checkNotNull(first) { ShopFileReader.NOT_A_BACKUP }
        if (v3) return Contents(items, bills)
        // An older backup: one JSON object (small enough to read whole).
        val o = JSONObject(legacy.toString())
        check(o.has("settings") || o.has("items") || o.has("entries")) { "Not a Stock Book backup" }
        return Contents(o.optJSONArray("items")?.length() ?: 0, o.optJSONArray("entries")?.length() ?: 0)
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

    /** Writes the daily backup now. Returns null on success, or a short error message. Call off the main thread. */
    fun runNow(shop: BackupHost, ctx: Context): String? = write(shop, ctx, shop.backupLines())

    private fun write(shop: BackupHost, ctx: Context, lines: (SnapshotWriter) -> Unit): String? {
        val name = AUTO + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"
        var err: String? = null
        runCatching {
            val d = dir(ctx).apply { mkdirs() }
            writeSafely(shop, File(d, name), lines)
            prune(d, AUTO, KEEP)
        }.onSuccess {
            shop.updateSettings { it.copy(lastAutoBackup = System.currentTimeMillis(), phoneBackupFailedAt = 0) }
        }.onFailure {
            // Home says so, and the app tries again every hour until one works.
            shop.updateSettings { it.copy(phoneBackupFailedAt = System.currentTimeMillis()) }
            err = "Phone backup failed: ${it.message}"
        }
        val folder = shop.settings.backupFolder
        if (folder.isNotBlank()) {
            runCatching {
                val tree = folder.toUri()
                BackupFolder.write(ctx, tree, name, { out -> writeLines(shop, out, lines) }) { open ->
                    // Read back from the folder and opened like a restore would: only then is it a real copy.
                    verify(open, shop.settings.backupKey)
                }
                markChecked(shop, tree)
            }.onFailure {
                markProblem(shop)
                err = "Couldn't write to your backup folder. Choose it again in Settings."
            }
        }
        return err
    }

    /** Writes [f] through a ".part" file renamed at the end: a phone that runs out of space leaves no half backup. */
    private fun writeSafely(shop: BackupHost, f: File, lines: (SnapshotWriter) -> Unit) {
        val part = File(f.parentFile, f.name + ".part")
        try {
            writeLines(shop, part.outputStream(), lines)
            try {
                Files.move(
                    part.toPath(),
                    f.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            part.delete()
        }
    }

    /** Deletes the files in [d] named [prefix]… but the newest [keep] (the date and time are in the names). */
    private fun prune(d: File, prefix: String, keep: Int) {
        d.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(".json") }
            ?.sortedByDescending { it.name }?.drop(keep)?.forEach { it.delete() }
    }

    /** Thrown when the shop as it is couldn't be saved before a restore: then the restore doesn't go ahead. */
    class NotKept(cause: Throwable) : Exception(cause)

    /**
     * Before a restore replaces the shop: saves it as it is now with the daily backups, so "Restore automatic backup"
     * can undo the restore (the last [KEEP_BEFORE_RESTORE] are kept). [lines] come from [BackupHost.backupLines] on
     * the main thread; call this off it. Throws [NotKept] if the copy can't be written or read back.
     */
    @Synchronized
    @Suppress("TooGenericExceptionCaught") // Any backup serialization or verification failure must block the restore.
    fun saveBeforeRestore(shop: BackupHost, ctx: Context, lines: (SnapshotWriter) -> Unit, now: Date = Date()): File =
        try {
            val d = dir(ctx).apply { mkdirs() }
            val name = BEFORE_RESTORE + SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(now)
            var f = File(d, "$name.json")
            var n = 1
            while (f.exists()) {
                f = File(d, "${name}_$n.json")
                n++
            }
            writeSafely(shop, f, lines)
            verify({ f.inputStream() }, shop.settings.backupKey)
            prune(d, BEFORE_RESTORE, KEEP_BEFORE_RESTORE)
            f
        } catch (e: Exception) {
            throw NotKept(e)
        }

    /** Whether [f] is the shop as it was before a restore ([saveBeforeRestore]), not a daily backup. */
    fun isBeforeRestore(f: File): Boolean = f.name.startsWith(BEFORE_RESTORE)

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
     * [applyRestore]. A locked backup is opened with [password], or else with [storedKey] (this phone's own
     * backups need no typing). Throws [BackupCrypto.NeedsPassword] if it is locked and neither was given,
     * [BackupCrypto.WrongPassword] if the password is wrong, or another exception if it isn't a Stock Book backup
     * or is damaged.
     */
    fun prepareRestore(
        shop: BackupHost,
        open: () -> InputStream,
        password: String? = null,
        storedKey: String = "",
    ): PreparedRestore = open().use { raw ->
        val plain = BufferedInputStream(
            unlocked(BufferedInputStream(raw)) {
                when {
                    password != null -> BackupCrypto.unlocking(it, password)
                    storedKey.isNotBlank() -> BackupCrypto.unlockingWithKey(it, storedKey)
                    else -> throw BackupCrypto.NeedsPassword()
                }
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
