package com.stockbook.app.util

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.stockbook.app.container
import com.stockbook.app.data.Settings
import com.stockbook.app.data.storage.BackupHost
import com.stockbook.app.data.storage.BackupValidation
import com.stockbook.app.data.storage.ShopFileReader
import com.stockbook.app.data.storage.SnapshotWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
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

    /**
     * The first business's automatic backups; the others' are in folders named after them inside it. In the app's
     * private storage: a backup without a password is the whole shop in plain text.
     */
    fun baseDir(ctx: Context): File = File(ctx.filesDir, "backups")

    /**
     * Older versions kept the automatic backups in the app's folder on shared storage, which a PC can read over USB
     * (and, on older Android, any app allowed to read storage). Moves them once into [baseDir], with any other
     * business's folder. Each file is copied, forced to disk and checked for size before the old one is deleted, so a
     * power cut or a full phone never loses one: what isn't moved stays where it was and is tried again at the next
     * start. Call off the main thread, before the shop is opened.
     */
    fun moveToPrivateStorage(ctx: Context) {
        val old = File(ctx.getExternalFilesDir(null) ?: return, "backups")
        if (!old.isDirectory) return
        val target = baseDir(ctx)
        old.walkTopDown().filter { it.isFile }.forEach { f ->
            runCatching { moveOne(f, File(target, f.relativeTo(old).path)) }
        }
        // Folders are deleted only once empty (delete() leaves a folder that still has files).
        old.walkBottomUp().filter { it.isDirectory }.forEach { it.delete() }
    }

    private fun moveOne(from: File, to: File) {
        // A half-copied file left by a power cut, or one already moved: the copy in private storage is kept.
        if (from.name.endsWith(".part") || to.exists()) {
            from.delete()
            return
        }
        to.parentFile?.mkdirs()
        val part = File(to.path + ".part") // a leftover is deleted by BackupLeftovers
        from.inputStream().use { i ->
            java.io.FileOutputStream(part).use { o ->
                i.copyTo(o)
                o.fd.sync()
            }
        }
        if (part.length() == from.length() && part.renameTo(to)) {
            to.setLastModified(from.lastModified()) // the restore list is newest first
            from.delete()
        } else {
            part.delete()
        }
    }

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
        val captured = runCatching { CapturedBackup.capture(shop, ctx) }.getOrElse {
            running.set(false)
            throw it
        }
        val lines = captured.backupLines()
        val app = ctx.applicationContext
        scope.launch(Dispatchers.IO) {
            app.container.backupOperations.withLock {
                write(captured, app, lines)
            }
        }.invokeOnCompletion { running.set(false) }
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
        // A cloud document provider may only have queued an upload. Only direct Drive verification or a
        // physically separate MTP device confirms the bytes have actually left this phone.
        if (uri.authority == "com.android.mtp.documents") {
            markSafe(shop)
        } else {
            shop.updateSettings { it.copy(backupProblemAt = 0) }
        }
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
    @Suppress("NestedBlockDepth")
    fun contents(open: () -> InputStream, storedKey: String): Contents = open().use { raw ->
        val plain =
            BufferedInputStream(
                unlocked(BufferedInputStream(raw)) {
                    if (storedKey.isBlank()) throw BackupCrypto.NeedsPassword()
                    BackupCrypto.unlockingWithKey(it, storedKey)
                },
            )
        if (isZip(plain)) {
            ZipInputStream(plain).use { z ->
                var contents: Contents? = null
                val names = HashSet<String>()
                var entries = 0
                var photoBytes = 0L
                val photos = BackupPhotos()
                generateSequence { z.nextEntry }.forEach { entry ->
                    require(++entries <= MAX_ZIP_ENTRIES && names.add(entry.name)) {
                        "Duplicate or excessive backup entries"
                    }
                    if (entry.name == DATA) {
                        contents = count(z)
                    } else if (entry.name == BackupPhotos.NAME) {
                        photos.read(z)
                    } else if (entry.name == "cloud.json") {
                        val metadata = ByteArrayOutputStream()
                        copyPhoto(z, metadata)
                        JSONObject(metadata.toString(Charsets.UTF_8.name()))
                    } else {
                        require(safePhoto(entry.name)) { "Unexpected backup entry" }
                        photoBytes += photos.copy(entry.name, z, null)
                        require(photoBytes <= MAX_TOTAL_PHOTO_BYTES) { "Backup photos are too large" }
                    }
                    z.closeEntry()
                }
                // ZIP ends before the encrypted stream's end marker: authenticate that too.
                drain(plain)
                photos.verify()
                contents ?: error("No data in this backup")
            }
        } else {
            count(plain)
        }
    }

    /** As [verify], for a backup already in memory (small backups, tests). */
    fun verify(file: ByteArray, storedKey: String): Int = verify({ file.inputStream() }, storedKey)

    /** Reads a backup's data line by line, checking every record, and counts the items and bills. */
    @Suppress("CyclomaticComplexMethod")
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
                    if (v3) BackupValidation.header(JSONObject(line))
                    if (!v3) legacy.append(line)
                }

                !v3 -> legacy.append('\n').append(line)

                line.isEmpty() -> Unit

                else -> {
                    val p = line.split('\t', limit = 4)
                    check(p.size == 4 && p[0] in TABLES) { "A record in this backup is damaged" }
                    p[1].toLong()
                    p[2].toLong()
                    BackupValidation.record(p[0], JSONObject(p[3]))
                    if (p[0] == "entries") bills++
                    if (p[0] == "items") items++
                }
            }
        }
        checkNotNull(first) { ShopFileReader.NOT_A_BACKUP }
        if (v3) return Contents(items, bills)
        // An older backup: one JSON object (small enough to read whole).
        val o = JSONObject(legacy.toString())
        check(o.has("items") && o.has("stores")) { "Not a Stock Book backup" }
        o.optJSONObject("settings")?.let { com.stockbook.app.data.Settings.from(it) }
        TABLES.forEach { table ->
            o.optJSONArray(table)?.let { records ->
                repeat(records.length()) { BackupValidation.record(table, records.getJSONObject(it)) }
            }
        }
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

    @Synchronized
    private fun write(shop: BackupHost, ctx: Context, lines: (SnapshotWriter) -> Unit): String? {
        // Another shop was opened (or restored) while this one waited its turn: not a failure, just no longer due.
        if ((shop as? CapturedBackup)?.isCurrent() == false) return "The shop changed. Try backing up again."
        val name = AUTO + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"
        var err: String? = null
        runCatching {
            val d = (shop as? CapturedBackup)?.directory?.apply { mkdirs() } ?: dir(ctx).apply { mkdirs() }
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
                val business = (shop as? CapturedBackup)?.businessId ?: Businesses.current(ctx)
                val folderName = name.replace(AUTO, AUTO + business + "_")
                BackupFolder.write(ctx, tree, folderName, { out -> writeLines(shop, out, lines) }) { open ->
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
        val part = File.createTempFile("backup-", ".part", f.parentFile)
        try {
            writeLines(shop, part.outputStream(), lines)
            verify({ part.inputStream() }, shop.settings.backupKey)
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
        d.listFiles { f -> f.name.startsWith(prefix) && (f.name.endsWith(".json") || f.name.endsWith(".zip")) }
            ?.sortedByDescending { it.name }?.drop(keep)?.forEach { it.delete() }
    }

    /** Thrown when the shop as it is couldn't be saved before a restore: then the restore doesn't go ahead. */
    class NotKept(cause: Throwable) : Exception(cause)

    /** Thrown when the shop changed while the backup was being read (a sync, say): nothing was replaced. */
    class ShopChanged : Exception("The shop changed while the backup was being read")

    /** Thrown when a checked backup couldn't be put in place (storage full, say): the shop is back as it was. */
    class NotFinished(cause: Throwable) : Exception(cause)

    /** [e], which stopped a restore that had been read and checked, as the screens explain it. */
    fun notRestored(e: Throwable): Exception = e as? ShopChanged ?: NotFinished(e)

    /**
     * Before a restore replaces the shop: saves it as it is now with the daily backups, so "Restore automatic backup"
     * can undo the restore (the last [KEEP_BEFORE_RESTORE] are kept). [lines] come from [BackupHost.backupLines] on
     * the main thread; call this off it. Throws [NotKept] if the copy can't be written or read back.
     */
    @Synchronized
    @Suppress("TooGenericExceptionCaught") // Any backup serialization or verification failure must block the restore.
    fun saveBeforeRestore(shop: BackupHost, ctx: Context, lines: (SnapshotWriter) -> Unit, now: Date = Date()): File =
        try {
            val d = ((shop as? CapturedBackup)?.directory ?: dir(ctx)).apply { mkdirs() }
            val name = BEFORE_RESTORE + SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(now)
            var f = File(d, "$name.zip")
            var n = 1
            while (f.exists()) {
                f = File(d, "${name}_$n.zip")
                n++
            }
            val part = File.createTempFile("before-restore-", ".part", d)
            try {
                fullZip(shop, part.outputStream(), lines)
                verify({ part.inputStream() }, shop.settings.backupKey)
                Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                part.delete()
            }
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
            check((shop as? CapturedBackup)?.isCurrent() != false) { "The shop changed. Try backing up again." }
            val photos = BackupPhotos()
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
                f.inputStream().use { photos.copy("images/" + f.name, it, z) }
                z.closeEntry()
            }
            z.putNextEntry(ZipEntry(BackupPhotos.NAME))
            z.write(photos.json().toByteArray(Charsets.UTF_8))
            z.closeEntry()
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

    /** Keeps the undo copy, discarding only the incoming temporary photos if that fails. Call off Main. */
    fun keepBeforeRestore(
        shop: BackupHost,
        ctx: Context,
        prepared: PreparedRestore,
        lines: ((SnapshotWriter) -> Unit)?,
    ) {
        runCatching { lines?.let { saveBeforeRestore(shop, ctx, it) } }.onFailure {
            prepared.photos?.deleteRecursively()
            throw it
        }
    }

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

    @Suppress("NestedBlockDepth")
    private fun readZip(shop: BackupHost, input: InputStream): PreparedRestore {
        val parent = shop.imagesDir.parentFile ?: shop.imagesDir
        parent.mkdirs()
        val photos = Files.createTempDirectory(parent.toPath(), "images-restoring-").toFile()
        var data: ShopFileReader.Loaded? = null
        runCatching {
            ZipInputStream(input).use { z ->
                val names = HashSet<String>()
                var entries = 0
                var photoBytes = 0L
                val photoManifest = BackupPhotos()
                var e = z.nextEntry
                while (e != null) {
                    val n = e.name
                    require(++entries <= MAX_ZIP_ENTRIES && names.add(n)) { "Duplicate or excessive backup entries" }
                    if (n == DATA) {
                        data = shop.readBackup(reader(z))
                    } else if (n == BackupPhotos.NAME) {
                        photoManifest.read(z)
                    } else if (n == "cloud.json") {
                        val metadata = ByteArrayOutputStream()
                        copyPhoto(z, metadata)
                        JSONObject(metadata.toString(Charsets.UTF_8.name()))
                    } else if (n.startsWith(IMAGES) && !n.contains("..") && safePhoto(n)) {
                        // The folder and ".." are checked here as well as in safePhoto: CodeQL (java/zipslip) only
                        // sees that a name can't leave the photo folder when the check is next to the write.
                        File(photos, File(n).name).outputStream().use { photoBytes += photoManifest.copy(n, z, it) }
                        require(photoBytes <= MAX_TOTAL_PHOTO_BYTES) { "Backup photos are too large" }
                    } else {
                        error("Unexpected backup entry")
                    }
                    z.closeEntry()
                    e = z.nextEntry
                }
                drain(input)
                photoManifest.verify()
                requireNotNull(data) { "No data in this backup" }
            }
        }.onFailure {
            photos.deleteRecursively()
            throw it
        }
        return PreparedRestore(data ?: error("No data in this backup"), photos)
    }

    /** The folder in a full backup that holds the item photos, directly and nothing else. */
    private const val IMAGES = "images/"
    private const val MAX_ZIP_ENTRIES = 200_001
    private const val MAX_PHOTO_BYTES = 32L * 1024 * 1024
    private const val MAX_TOTAL_PHOTO_BYTES = 8L * 1024 * 1024 * 1024

    private fun drain(input: InputStream) {
        val buffer = ByteArray(8192)
        while (input.read(buffer) != -1) { /* Authenticate the complete remaining stream. */ }
    }

    private fun safePhoto(name: String): Boolean = name.startsWith(IMAGES) && name.endsWith(".jpg") &&
        name.removePrefix(IMAGES).none { it == '/' || it == '\\' } && !name.contains("..")

    internal fun copyPhoto(input: InputStream, output: OutputStream?): Long {
        val buffer = ByteArray(8192)
        var size = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return size
            size += n
            require(size <= MAX_PHOTO_BYTES) { "Backup photo is too large" }
            output?.write(buffer, 0, n)
        }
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
    fun list(ctx: Context): List<File> = dir(ctx).listFiles { f -> f.name.endsWith(".json") || f.name.endsWith(".zip") }
        ?.sortedByDescending { it.lastModified() } ?: emptyList()
}
