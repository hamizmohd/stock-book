package com.stockbook.app.data.storage

import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.DataCrypto
import com.stockbook.app.util.DeviceKey
import org.json.JSONObject
import java.io.File
import java.util.Base64

/**
 * The shop's data encrypted on the phone (used while a backup password is set): `stockbook.enc` (snapshot) and
 * `stockbook.enc.log` (journal) hold the same text as the plain files, sealed with AES-256-GCM under [dataKey].
 * Each journal line is sealed on its own, so a line cut short by a power cut fails to open and is skipped, as a
 * torn plain line is.
 *
 * The snapshot is sealed in pieces of about [CHUNK] characters ([SealedSnapshot]), so a big shop is never one string
 * in memory. Each piece is tied to this snapshot and to its place, and a sealed end marker gives the number of pieces:
 * a piece moved, swapped in from another snapshot or cut off fails to open. Snapshots written before that (one sealed
 * piece) still open.
 */
class EncryptedShopStorage(override val dir: File, internal val dataKey: ByteArray) : ShopStorage {
    private val files = FileShopStorage(dir, SNAPSHOT, JOURNAL) { line ->
        DataCrypto.open(dataKey, line, "journal")?.let { isRecordLine(String(it)) } == true
    }

    override fun hasData() = files.hasData()

    override fun readSnapshot(line: (String) -> Unit): Boolean = SealedSnapshot.read(dataKey, files::readSnapshot, line)

    override fun readJournal(f: (String) -> Unit) = files.readJournal { line ->
        if (line.isNotBlank()) DataCrypto.open(dataKey, line, "journal")?.let { f(String(it)) }
    }

    override fun journalLineCount() = files.journalLineCount()

    override fun readBackupSnapshot(line: (String) -> Unit): Boolean =
        SealedSnapshot.read(dataKey, files::readBackupSnapshot, line)

    override fun keepUnreadable() = files.keepUnreadable()

    // The copies stay locked: each skipped record is sealed again before it is written.
    override fun keepSkipped(lines: List<String>) =
        files.keepSkipped(lines.map { DataCrypto.seal(dataKey, it.toByteArray(), "journal") })

    override fun append(text: String, onError: (Throwable) -> Unit) = files.append(
        text.split('\n').filter { it.isNotEmpty() }.joinToString("") {
            DataCrypto.seal(dataKey, it.toByteArray(), "journal") + "\n"
        },
        onError,
    )

    override fun writeSnapshot(write: (SnapshotWriter) -> Unit, onDone: (error: Throwable?) -> Unit) {
        // The journal's epoch line ([JournalEpoch]) comes from the plain header, before it is sealed.
        var header: String? = null
        val keepHeader: (SnapshotWriter) -> Unit = { out ->
            write { line ->
                if (header == null) header = line
                out.line(line)
            }
        }
        files.writeSnapshot({ out -> SealedSnapshot.write(dataKey, out, keepHeader) }, onDone) { _ ->
            JournalEpoch.ofHeader(header)?.let {
                DataCrypto.seal(dataKey, JournalEpoch.line(it).toByteArray(), "journal")
            }
        }
    }

    override fun flush() = files.flush()

    fun deleteFiles() = files.deleteFiles()

    companion object {
        const val SNAPSHOT = "stockbook.enc"
        const val JOURNAL = "stockbook.enc.log"

        /** About 256 KB of text per sealed piece. */
        const val CHUNK = 256 * 1024
    }
}

/**
 * A snapshot sealed in pieces, as lines of text: `SBENC2 <id>`, then one sealed piece per line (whole snapshot lines,
 * about [EncryptedShopStorage.CHUNK] characters), then a sealed end marker holding the number of pieces. Piece `n`
 * is sealed with the label `snapshot:<id>:n` and the end marker with `snapshot:<id>:end`, where `<id>` is random per
 * snapshot: pieces can't be reordered, dropped or mixed with another snapshot's, and a file cut short (no end marker)
 * is refused, so the previous snapshot is opened instead.
 */
internal object SealedSnapshot {
    private const val HEADER = "SBENC2"

    fun write(key: ByteArray, out: SnapshotWriter, write: (SnapshotWriter) -> Unit) {
        val id = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
            .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        out.line("$HEADER $id")
        val piece = StringBuilder(EncryptedShopStorage.CHUNK + 4096)
        var n = 0
        fun seal() {
            out.line(DataCrypto.seal(key, piece.toString().toByteArray(), "snapshot:$id:${n++}"))
            piece.setLength(0)
        }
        write { text ->
            piece.append(text).append('\n')
            if (piece.length >= EncryptedShopStorage.CHUNK) seal()
        }
        if (piece.isNotEmpty()) seal()
        out.line(DataCrypto.seal(key, n.toString().toByteArray(), "snapshot:$id:end"))
    }

    /**
     * Reads the sealed snapshot that [source] passes line by line and gives [line] its plain lines. False if
     * [source] has none. Throws if a piece doesn't open, is out of place or the file ends early.
     */
    fun read(key: ByteArray, source: ((String) -> Unit) -> Boolean, line: (String) -> Unit): Boolean {
        var id: String? = null
        var old = false
        var n = 0
        var ended = false
        val found = source { raw ->
            when {
                // The first line says which kind of file this is.
                id == null && !old -> if (raw.startsWith("$HEADER ")) {
                    id = raw.removePrefix("$HEADER ").trim()
                } else {
                    // Written before pieces: the whole snapshot sealed as one line.
                    old = true
                    val plain = DataCrypto.open(key, raw, "snapshot") ?: error("The data file could not be decrypted")
                    String(plain).lineSequence().forEach(line)
                }

                old -> check(raw.isBlank()) { "The data file has more than expected" }

                ended -> check(raw.isBlank()) { "The data file has more than expected" }

                raw.isBlank() -> Unit

                else -> {
                    val piece = DataCrypto.open(key, raw, "snapshot:$id:$n")
                    if (piece != null) {
                        n++
                        String(piece).lineSequence().forEach(line)
                    } else {
                        val count = DataCrypto.open(key, raw, "snapshot:$id:end")?.let { String(it).toIntOrNull() }
                        check(count == n) { "The data file could not be decrypted" }
                        ended = true
                    }
                }
            }
        }
        if (found) check(old || (id != null && ended)) { "The data file is cut short" }
        return found
    }
}

/**
 * `stockbook.key`: the data key, locked twice. Once by this phone's [DeviceKey], so the app opens without asking;
 * once by the backup password, so a new phone (Google restore, phone transfer) can open the data after the owner
 * types it. Google backup carries this file with the encrypted data; the device-locked copy is useless elsewhere.
 */
class DataKeyFile(dir: File) {
    private val file = File(dir, NAME)

    fun exists() = file.exists()

    /** Writes the key file for [dataKey]; [backupKey] is the settings' stored key from BackupCrypto. */
    fun write(dataKey: ByteArray, device: DeviceKey, backupKey: String) {
        val (salt, pwKey) = BackupCrypto.keyParts(backupKey)
        val b64 = Base64.getEncoder()
        val json = JSONObject()
            .put("version", 1)
            .put("device", b64.encodeToString(device.wrap(dataKey)))
            .put("salt", b64.encodeToString(salt))
            .put("rounds", BackupCrypto.roundsOf(backupKey))
            .put("password", DataCrypto.seal(pwKey, dataKey, "data key"))
        DiskWrite.replace(file, json.toString())
    }

    /**
     * Writes the key file for [dataKey] locked to this phone only (T9, a linked staff phone): no backup password, so
     * no other phone can ever open it; the staff phone gets its copy of the shop again from the owner phone instead.
     */
    fun writeDeviceOnly(dataKey: ByteArray, device: DeviceKey) {
        val json = JSONObject()
            .put("version", 1)
            .put("device", Base64.getEncoder().encodeToString(device.wrap(dataKey)))
        DiskWrite.replace(file, json.toString())
    }

    /** The data key on the phone that wrote the file, or null on any other phone. */
    fun openOnThisPhone(device: DeviceKey): ByteArray? = runCatching {
        device.unwrap(Base64.getDecoder().decode(JSONObject(file.readText()).getString("device")))
    }.getOrNull()

    /** The data key from the backup password, or null if the password is wrong. */
    fun openWithPassword(password: String): ByteArray? = runCatching {
        val o = JSONObject(file.readText())
        val key = BackupCrypto.derive(password, Base64.getDecoder().decode(o.getString("salt")), o.getInt("rounds"))
        DataCrypto.open(key, o.getString("password"), "data key")
    }.getOrNull()

    /** After the password opened it on a new phone: lock the data key to this phone as well, so it opens silently. */
    fun lockToThisPhone(dataKey: ByteArray, device: DeviceKey) {
        val o = JSONObject(file.readText()).put("device", Base64.getEncoder().encodeToString(device.wrap(dataKey)))
        DiskWrite.replace(file, o.toString())
    }

    fun delete() = file.delete()

    companion object {
        const val NAME = "stockbook.key"
    }
}
