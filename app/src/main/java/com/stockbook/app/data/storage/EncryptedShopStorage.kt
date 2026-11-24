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
 */
class EncryptedShopStorage(override val dir: File, internal val dataKey: ByteArray) : ShopStorage {
    private val files = FileShopStorage(dir, SNAPSHOT, JOURNAL)

    override fun hasData() = files.hasData()

    override fun readSnapshot(): String? = files.readSnapshot()?.let {
        String(DataCrypto.open(dataKey, it, "snapshot") ?: error("The data file could not be decrypted"))
    }

    override fun readJournal(f: (String) -> Unit) = files.readJournal { line ->
        if (line.isNotBlank()) DataCrypto.open(dataKey, line, "journal")?.let { f(String(it)) }
    }

    override fun journalLineCount() = files.journalLineCount()

    override fun readBackupSnapshot(): String? = files.readBackupSnapshot()?.let {
        DataCrypto.open(dataKey, it, "snapshot")?.let { b -> String(b) }
    }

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

    override fun writeSnapshot(make: () -> String, onDone: (error: Throwable?) -> Unit) =
        files.writeSnapshot({ DataCrypto.seal(dataKey, make().toByteArray(), "snapshot") }, onDone)

    override fun flush() = files.flush()

    fun deleteFiles() = files.deleteFiles()

    companion object {
        const val SNAPSHOT = "stockbook.enc"
        const val JOURNAL = "stockbook.enc.log"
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

    /** Writes the key file for [dataKey]; [backupKey] is the settings' "salt:key" from BackupCrypto. */
    fun write(dataKey: ByteArray, device: DeviceKey, backupKey: String) {
        val (salt, pwKey) = BackupCrypto.keyParts(backupKey)
        val b64 = Base64.getEncoder()
        val json = JSONObject()
            .put("version", 1)
            .put("device", b64.encodeToString(device.wrap(dataKey)))
            .put("salt", b64.encodeToString(salt))
            .put("rounds", BackupCrypto.ROUNDS)
            .put("password", DataCrypto.seal(pwKey, dataKey, "data key"))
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
