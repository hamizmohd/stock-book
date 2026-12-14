package com.stockbook.app.data.cloud

import com.stockbook.app.data.storage.BackupHost
import com.stockbook.app.data.storage.ShopFileReader
import com.stockbook.app.data.storage.SnapshotWriter
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupCrypto
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.IsoFields
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One copy of a business in the cloud: its file, which business, when it was made, its bills and its key's id. */
data class CloudCopy(val file: CloudFile, val biz: String, val at: Long, val bills: Int, val keyId: String)

/**
 * The shop's copies in the owner's Google Drive (docs/CLOUD_BACKUP.md): backing up, keeping older copies, and getting
 * a copy back on a new phone. Every file is locked with the backup password's key before it leaves the phone.
 *
 * Files: `sb1.<business>.snap.<time>.sbk` (a .zip of the shop's data and a list of its photos),
 * `sb1.<business>.photo.<key id>.<hash>.sbk` (one item photo, sent once) and `sb1.<business>.recovery.sbk` (the backup
 * key, locked with the recovery code). Call off the main thread; failures are [CloudError]s.
 */
class CloudBackup(
    private val store: CloudStore,
    /** A folder on the phone for files being sent or received (emptied of each file after use). */
    private val temp: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    enum class Stage { CHECKING, PHOTOS, DATA, TIDYING }

    class Progress(val stage: Stage, val done: Long = 0, val total: Long = 0)

    sealed interface Outcome {
        /** A new copy is in Drive and was checked; [photosSent] photos and [bytesSent] bytes went up. */
        class Saved(val copy: CloudCopy, val photosSent: Int, val bytesSent: Long) : Outcome

        /** Nothing changed since the last copy. */
        data object Unchanged : Outcome
    }

    /** The shop has no backup password, so nothing may be sent. */
    class NoPassword : Exception("Set a backup password first")

    /** No recovery file for this copy's key: the recovery code can't open it. */
    class NoRecovery : Exception("This copy can't be opened with a recovery code")

    // ---------- backing up ----------

    /**
     * Sends a copy of [shop] (business [biz]) if it changed since the last one ([force]: even if not). [recoveryKey] is
     * the recovery code's stored key, if this phone has it: the backup key is then kept in Drive locked with it.
     * [state] is updated and saved on success; on failure the caller records the error. The app hands in a [shop]
     * whose lines were copied on the main thread ([BackupHost.backupLines]).
     */
    fun backup(
        shop: BackupHost,
        biz: String,
        state: CloudState,
        recoveryKey: String? = null,
        force: Boolean = false,
        progress: (Progress) -> Unit = {},
    ): Outcome {
        val key = shop.settings.backupKey.ifBlank { throw NoPassword() }
        progress(Progress(Stage.CHECKING))
        val lines = shop.backupLines()
        val photos = photoHashes(shop.imagesDir, state)
        val print = fingerprint(lines, photos, keyId(key))
        val recoveryDue = recoveryKey != null && state.recoverySent != "${keyId(key)}:${keyId(recoveryKey)}"
        val unchanged = !force && !recoveryDue && state.lastCopy > 0 && print == state.fingerprint
        if (unchanged && stillThere(biz, state)) return Outcome.Unchanged
        temp.mkdirs()
        val run = Run(biz, key, keyId(key), photos, progress)
        val inCloud = store.list("$PREFIX$biz.")
        val (sent, bytes) = sendPhotos(run, shop.imagesDir, inCloud)
        val copy = sendSnapshot(run, shop.settings.businessName, lines)
        recoveryKey?.let { sendRecovery(run, it, inCloud, state) }
        state.succeeded(now(), print)
        progress(Progress(Stage.TIDYING))
        // Tidying up is best done now, but a copy is safe without it: a failure here waits for the next copy.
        runCatching { prune(biz, photos.values.toSet(), state, inCloud + copy.file) }
        state.save()
        return Outcome.Saved(copy, sent, bytes + copy.file.size)
    }

    /**
     * The last copy is still in Drive: trusted for a day after it was last seen, then looked for (the owner may have
     * deleted the app's files from Drive), so "safe" is never only this phone's memory.
     */
    private fun stillThere(biz: String, state: CloudState): Boolean {
        if (now() - state.lastSeen < RECHECK_MS) return true
        if (copiesIn(store.list("$PREFIX$biz.")).none { it.at == state.lastCopy }) return false
        state.lastSeen = now()
        state.save()
        return true
    }

    /** One backup run: the business, its backup key and that key's id, its photos (name to hash), progress. */
    private data class Run(
        val biz: String,
        val key: String,
        val id: String,
        val photos: Map<String, String>,
        val progress: (Progress) -> Unit,
    )

    /** Every photo in [dir] by file name, with its hash (worked out once per file version, kept in [state]). */
    private fun photoHashes(dir: File, state: CloudState): Map<String, String> {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }.orEmpty()
        val seen = HashSet<String>()
        val hashes = files.associate { f ->
            val k = "${f.name}|${f.length()}|${f.lastModified()}"
            seen += k
            f.name to state.photoHashes.getOrPut(k) { hex(digest("SHA-256", f.inputStream())) }
        }
        state.photoHashes.keys.retainAll(seen)
        return hashes.toSortedMap()
    }

    /** Sends the photos Drive doesn't have under this key yet; returns how many and their bytes. */
    private fun sendPhotos(run: Run, dir: File, inCloud: List<CloudFile>): Pair<Int, Long> {
        val (biz, key, id) = run
        val have = inCloud.filter { it.props[KIND] == PHOTO && it.props[KEY] == id }
            .mapNotNull { it.props[HASH] }
            .toSet()
        val byHash = run.photos.entries.associate { (name, hash) -> hash to name }
        val need = byHash.keys.filter { it !in have }
        var bytes = 0L
        need.forEachIndexed { i, hash ->
            run.progress(Progress(Stage.PHOTOS, i.toLong(), need.size.toLong()))
            val sealed = File(temp, "photo.sbk")
            try {
                BackupCrypto.locking(sealed.outputStream().buffered(), key).use { out ->
                    File(dir, byHash.getValue(hash)).inputStream().use { it.copyTo(out) }
                }
                val props = mapOf(KIND to PHOTO, BIZ to biz, KEY to id, HASH to hash)
                bytes += checked(sealed, store.upload("$PREFIX$biz.photo.$id.$hash.sbk", props, sealed)).size
            } finally {
                sealed.delete()
            }
        }
        if (need.isNotEmpty()) run.progress(Progress(Stage.PHOTOS, need.size.toLong(), need.size.toLong()))
        return need.size to bytes
    }

    /** Makes the copy, opens it like a restore would, sends it and checks what Drive got. */
    private fun sendSnapshot(run: Run, business: String, lines: (SnapshotWriter) -> Unit): CloudCopy {
        val (biz, key, id) = run
        val sealed = File(temp, "snapshot.sbk")
        try {
            val bills = writeSnapshot(sealed, key, business, lines, run.photos)
            // Opened like a restore would: only a copy that can be restored is sent.
            check(AutoBackup.verify({ sealed.inputStream() }, key) == bills) { "The copy didn't read back the same" }
            val at = now()
            val props = mapOf(KIND to SNAP, BIZ to biz, KEY to id, AT to "$at", BILLS to "$bills", VERSION to "1")
            val file = store.upload("$PREFIX$biz.snap.${stamp(at)}.sbk", props, sealed) { done, total ->
                run.progress(Progress(Stage.DATA, done, total))
            }
            return CloudCopy(checked(sealed, file), biz, at, bills, id)
        } finally {
            sealed.delete()
        }
    }

    /** Writes the locked .zip of a copy to [to]; returns its number of bills. */
    private fun writeSnapshot(
        to: File,
        key: String,
        business: String,
        lines: (SnapshotWriter) -> Unit,
        photos: Map<String, String>,
    ): Int {
        var bills = 0
        ZipOutputStream(BackupCrypto.locking(to.outputStream().buffered(), key)).use { z ->
            z.putNextEntry(ZipEntry(DATA))
            val w = z.writer(Charsets.UTF_8)
            lines { text ->
                if (text.startsWith("entries\t")) bills++
                w.write(text)
                w.write('\n'.code)
            }
            w.flush()
            z.closeEntry()
            z.putNextEntry(ZipEntry(INFO))
            val info = JSONObject().put("business", business).put("bills", bills).put("made", now())
                .put("photos", JSONObject(photos as Map<*, *>))
            z.write(info.toString().toByteArray())
            z.closeEntry()
        }
        return bills
    }

    /** Keeps the backup key in Drive locked with the recovery code, replacing older recovery files of [biz]. */
    private fun sendRecovery(run: Run, recoveryKey: String, inCloud: List<CloudFile>, state: CloudState) {
        val (biz, key, id) = run
        val code = keyId(recoveryKey)
        state.recoverySent = "$id:$code"
        val old = inCloud.filter { it.props[KIND] == RECOVERY }
        if (old.any { it.props[KEY] == id && it.props[CODE] == code }) return
        val sealed = File(temp, "recovery.sbk")
        try {
            sealed.writeBytes(BackupCrypto.lock(key.toByteArray(), recoveryKey))
            val props = mapOf(KIND to RECOVERY, BIZ to biz, KEY to id, CODE to code)
            checked(sealed, store.upload("$PREFIX$biz.recovery.sbk", props, sealed))
        } finally {
            sealed.delete()
        }
        old.forEach { runCatching { store.delete(it.id) } }
    }

    /** [uploaded] if Drive holds exactly the bytes of [sent]; otherwise it is deleted and the copy fails. */
    private fun checked(sent: File, uploaded: CloudFile): CloudFile {
        if (uploaded.md5 == null || !uploaded.md5.equals(md5(sent), ignoreCase = true)) {
            runCatching { store.delete(uploaded.id) }
            throw CloudError(CloudError.Kind.DAMAGED, "The copy in Google Drive doesn't match what was sent")
        }
        return uploaded
    }

    // ---------- keeping older copies ----------

    /**
     * Deletes copies of [biz] no longer kept ([kept]), photos only older copies' keys can open, and photos out of the
     * shop for more than [PHOTO_DAYS] days ([current] are the shop's photos now).
     */
    fun prune(biz: String, current: Set<String>, state: CloudState, inCloud: List<CloudFile>) {
        val copies = copiesIn(inCloud).filter { it.biz == biz }
        val keep = kept(copies)
        copies.filter { it !in keep }.forEach { store.delete(it.file.id) }
        val keys = keep.map { it.keyId }.toSet()
        val photos = inCloud.filter { it.props[KIND] == PHOTO && it.props[BIZ] == biz }
        val t = now()
        photos.forEach { p ->
            val hash = p.props[HASH].orEmpty()
            when {
                p.props[KEY] !in keys -> store.delete(p.id)

                hash in current -> state.missingSince.remove(hash)

                t - state.missingSince.getOrPut(hash) { t } > PHOTO_DAYS * DAY_MS -> {
                    store.delete(p.id)
                    state.missingSince.remove(hash)
                }
            }
        }
        state.missingSince.keys.retainAll(photos.mapNotNull { it.props[HASH] }.toSet())
    }

    /** The copies to keep: the newest few, and the newest of each recent day, week and month. */
    fun kept(copies: List<CloudCopy>): Set<CloudCopy> {
        val newest = copies.sortedByDescending { it.at }
        val t = now()
        fun newestPer(days: Long, period: (CloudCopy) -> Any) =
            newest.filter { t - it.at <= days * DAY_MS }.groupBy(period).values.map { it.first() }
        val date = { c: CloudCopy -> Instant.ofEpochMilli(c.at).atZone(zone).toLocalDate() }
        val week = { c: CloudCopy ->
            date(c).let { d -> d.get(IsoFields.WEEK_BASED_YEAR) to d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }
        }
        return (
            newest.take(KEEP_NEWEST) +
                newestPer(KEEP_DAYS) { date(it) } +
                newestPer(KEEP_WEEKS * 7L) { week(it) } +
                newestPer(KEEP_MONTHS * 31L) { date(it).let { d -> d.year to d.monthValue } }
            ).toSet()
    }

    // ---------- getting a copy back ----------

    /** Every copy in Drive, newest first. */
    fun copies(): List<CloudCopy> = copiesIn(store.list(PREFIX)).sortedByDescending { it.at }

    private fun copiesIn(files: List<CloudFile>): List<CloudCopy> = files.filter { it.props[KIND] == SNAP }.map { f ->
        CloudCopy(
            f,
            f.props[BIZ].orEmpty(),
            f.props[AT]?.toLongOrNull() ?: f.created,
            f.props[BILLS]?.toIntOrNull() ?: 0,
            f.props[KEY].orEmpty(),
        )
    }

    /**
     * The key [password] gives for [copy]. Throws [BackupCrypto.WrongPassword] if it is not the password the copy was
     * made with.
     */
    fun keyFor(copy: CloudCopy, password: String): String {
        val f = fetched(copy)
        val head = ByteArray(HEAD).also { b -> DataInputStream(f.inputStream()).use { it.readFully(b) } }
        val key = BackupCrypto.storedKeyFor(head, password)
        f.inputStream().use { BackupCrypto.unlockingWithKey(it, key).read() }
        return key
    }

    /**
     * The key behind [copy], from its recovery file opened with the recovery [code]. Throws [NoRecovery] if there is
     * none for that copy's key, [BackupCrypto.WrongPassword] if the code is wrong.
     */
    fun keyFromRecovery(copy: CloudCopy, code: String): String {
        val file = store.list("$PREFIX${copy.biz}.recovery").filter { it.props[KEY] == copy.keyId }
            .maxByOrNull { it.created } ?: throw NoRecovery()
        val bytes = ByteArrayOutputStream().also { store.download(file.id, it) }.toByteArray()
        return String(BackupCrypto.unlock(bytes, RecoveryCode.normalize(code)), Charsets.UTF_8)
    }

    /** A copy read and checked in full, its photos fetched: ready for [AutoBackup.applyRestore]. */
    class Restoring(val prepared: AutoBackup.PreparedRestore, val business: String, val missingPhotos: Int)

    /**
     * Downloads [copy], opens it with [key] ([keyFor], [keyFromRecovery]), reads every record into [shop]'s format and
     * fetches its photos. Nothing in the shop changes until the result is applied. A photo missing from Drive is
     * counted, not fatal.
     */
    fun prepare(shop: BackupHost, copy: CloudCopy, key: String, progress: (Progress) -> Unit = {}): Restoring {
        progress(Progress(Stage.DATA))
        val (loaded, info) = read(shop, copy, key)
        val parent = (shop.imagesDir.parentFile ?: shop.imagesDir).apply { mkdirs() }
        val photos = java.nio.file.Files.createTempDirectory(parent.toPath(), "cloud-restoring-").toFile()
        val missing = runCatching { fetchPhotos(copy, key, info.optJSONObject("photos"), photos, progress) }
            .onFailure { photos.deleteRecursively() }.getOrThrow()
        return Restoring(AutoBackup.PreparedRestore(loaded, photos), info.optString("business"), missing)
    }

    /** The copy's shop data, read into [shop]'s format, and its list of photos. */
    private fun read(shop: BackupHost, copy: CloudCopy, key: String): Pair<ShopFileReader.Loaded, JSONObject> {
        var data: ShopFileReader.Loaded? = null
        var info = JSONObject()
        val input = BufferedInputStream(BackupCrypto.unlockingWithKey(fetched(copy).inputStream(), key))
        ZipInputStream(input).use { z ->
            generateSequence { z.nextEntry }.forEach { e ->
                when (e.name) {
                    DATA -> data = shop.readBackup(lineReader(z))

                    INFO -> {
                        val metadata = ByteArrayOutputStream()
                        AutoBackup.copyPhoto(z, metadata)
                        info = JSONObject(metadata.toString(Charsets.UTF_8.name()))
                    }
                }
            }
            val buffer = ByteArray(8192)
            while (input.read(buffer) != -1) { /* Authenticate the encrypted end marker. */ }
        }
        return (data ?: throw CloudError(CloudError.Kind.DAMAGED, "This copy has no shop data")) to info
    }

    /** Downloads and unlocks the copy's photos into [into]; returns how many Drive didn't have. */
    private fun fetchPhotos(
        copy: CloudCopy,
        key: String,
        list: JSONObject?,
        into: File,
        progress: (Progress) -> Unit,
    ): Int {
        val wanted = list?.keys()?.asSequence()?.associateWith { list.optString(it) }.orEmpty()
            .filterKeys { it.endsWith(".jpg") && !it.contains('/') && !it.contains("..") }
        val inCloud = store.list("$PREFIX${copy.biz}.photo.${copy.keyId}.").associateBy { it.props[HASH] }
        var missing = 0
        wanted.entries.forEachIndexed { i, (name, hash) ->
            progress(Progress(Stage.PHOTOS, i.toLong(), wanted.size.toLong()))
            val file = inCloud[hash]
            if (file == null) {
                missing++
            } else {
                val sealed = File(into, ".$i.download")
                try {
                    sealed.outputStream().use { store.download(file.id, it) }
                    File(into, name).outputStream().use { out ->
                        BackupCrypto.unlockingWithKey(sealed.inputStream(), key).use {
                            com.stockbook.app.util.AutoBackup.copyPhoto(it, out)
                        }
                    }
                    check(hex(digest("SHA-256", File(into, name).inputStream())) == hash) {
                        "Backup photo doesn't match"
                    }
                } finally {
                    sealed.delete()
                }
            }
        }
        return missing
    }

    /** [copy] downloaded to the phone (once: kept for the password check and the restore), its MD5 checked. */
    private fun fetched(copy: CloudCopy): File {
        temp.mkdirs()
        val f = File(temp, "copy-${copy.file.id.filter(Char::isLetterOrDigit)}.sbk")
        if (f.exists() && f.length() == copy.file.size) return f
        val part = File(f.path + ".part")
        part.outputStream().use { store.download(copy.file.id, it) }
        if (copy.file.md5 != null && !copy.file.md5.equals(md5(part), ignoreCase = true)) {
            part.delete()
            throw CloudError(CloudError.Kind.DAMAGED, "The copy downloaded from Google Drive is damaged")
        }
        f.delete()
        part.renameTo(f)
        return f
    }

    /** Deletes downloaded copies kept for a restore (after it, or when the owner leaves the screen). */
    fun clearDownloads() {
        temp.listFiles { f -> f.name.startsWith("copy-") }?.forEach { it.delete() }
        if (temp.name.startsWith("restore-") && temp.list().isNullOrEmpty()) temp.delete()
    }

    private fun lineReader(input: InputStream): ((String) -> Unit) -> Boolean = { line ->
        val r = BufferedReader(InputStreamReader(input, Charsets.UTF_8))
        while (true) line(r.readLine() ?: break)
        true
    }

    // ---------- what counts as a change ----------

    /**
     * A fingerprint of the shop as a copy would hold it, leaving out what changes on its own (the snapshot's random
     * epoch, and settings that record times and counters): a shop nobody touched gets the same one.
     */
    private fun fingerprint(lines: (SnapshotWriter) -> Unit, photos: Map<String, String>, keyId: String): String {
        val d = MessageDigest.getInstance("SHA-256")
        var first = true
        lines { text ->
            val line = if (first) steady(text) else text
            first = false
            d.update(line.toByteArray())
            d.update('\n'.code.toByte())
        }
        photos.forEach { (name, hash) -> d.update("$name=$hash\n".toByteArray()) }
        d.update(keyId.toByteArray())
        return hex(d.digest())
    }

    private fun steady(header: String): String = runCatching {
        val o = JSONObject(header)
        o.remove("epoch")
        o.optJSONObject("settings")?.let { s -> VOLATILE.forEach { s.remove(it) } }
        o.toString()
    }.getOrDefault(header)

    private fun stamp(at: Long) = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(at))

    companion object {
        const val PREFIX = "sb1."
        private const val DATA = "stockbook.json"
        private const val INFO = "cloud.json"
        private const val KIND = "kind"
        private const val SNAP = "snap"
        private const val PHOTO = "photo"
        private const val RECOVERY = "recovery"
        private const val BIZ = "biz"
        private const val KEY = "key"
        private const val HASH = "hash"
        private const val CODE = "code"
        private const val AT = "at"
        private const val BILLS = "bills"
        private const val VERSION = "v"
        private const val HEAD = 24
        const val KEEP_NEWEST = 3
        const val KEEP_DAYS = 7L
        const val KEEP_WEEKS = 4L
        const val KEEP_MONTHS = 12L
        const val PHOTO_DAYS = 400L
        private const val DAY_MS = 86_400_000L
        private const val RECHECK_MS = DAY_MS

        /** Settings the app changes by itself (times and counters): not a reason for a new copy. */
        private val VOLATILE = listOf(
            "lastAutoBackup", "lastSafeBackup", "backupProblemAt", "phoneBackupFailedAt", "lastSync", "peerClock",
            "pinFails", "pinLockUntil", "pinLockMs", "pinLockStart", "pinLockBoot",
        )

        /** A short id of a stored key: which key locked a file, without saying anything about the key. */
        fun keyId(storedKey: String): String = hex(digest("SHA-256", storedKey.toByteArray().inputStream())).take(8)

        fun md5(file: File): String = hex(digest("MD5", file.inputStream()))

        private fun digest(algorithm: String, input: InputStream): ByteArray = input.use { s ->
            val d = MessageDigest.getInstance(algorithm)
            val buf = ByteArray(64 shl 10)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                d.update(buf, 0, n)
            }
            d.digest()
        }

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}
