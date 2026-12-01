package com.stockbook.app.data.storage

import com.stockbook.app.data.Settings
import com.stockbook.app.util.DeviceKey
import org.json.JSONObject
import java.io.File
import java.util.Base64

/**
 * The linked staff phones' secrets (T4, SECURITY.md), kept out of the data file and so out of every backup, export and
 * crash report: a backup shared on WhatsApp must never be enough to join the shop's phones. They live in their own
 * small file, locked with this phone's Android Keystore key and left out of Google's backup ([forDataDir]); on another
 * phone it can't be opened, so after a restore there the staff phones are linked again.
 *
 * In memory the secrets stay in the settings as before ([with]); the settings' JSON never has them.
 */
internal class LinkSecrets(private val file: File, private val key: () -> DeviceKey?) {
    /** The secrets last written (or read), so an unchanged set isn't written again. */
    private var written: Map<String, String>? = null

    /** The secrets in the file, or none (no file yet, or written on another phone). */
    fun read(): Map<String, String> {
        val o = runCatching { JSONObject(plainText() ?: return emptyMap()) }.getOrNull() ?: return emptyMap()
        return o.keys().asSequence().associateWith { o.optString(it) }.also { written = it }
    }

    /** The file's JSON, opened with this phone's key; null without a file or on another phone. */
    private fun plainText(): String? {
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        return when {
            text.startsWith(LOCKED) ->
                key()?.unwrap(Base64.getDecoder().decode(text.removePrefix(LOCKED).trim()))?.let { String(it) }

            // Tests run without the Keystore: the file then holds the secrets as they are.
            text.startsWith(PLAIN) -> text.removePrefix(PLAIN)

            else -> null
        }
    }

    /** Writes the secrets of [s] if they changed since the last write. */
    fun keep(s: Settings) {
        val now = of(s)
        // A shop without linked phones never needs the file (nor the phone's key).
        if (now == written || (now.isEmpty() && !file.exists())) {
            written = now
            return
        }
        val json = JSONObject(now as Map<*, *>).toString()
        // Locked with the phone's key; where there is none (tests without the Keystore) the file is plain, still
        // apart from the data file and every backup.
        val locked = key()?.let { k -> runCatching { k.wrap(json.toByteArray()) }.getOrNull() }
        val text = if (locked != null) LOCKED + Base64.getEncoder().encodeToString(locked) else PLAIN + json
        DiskWrite.replace(file, text)
        written = now
    }

    companion object {
        private const val LOCKED = "K1 "
        private const val PLAIN = "P1 "
        const val NAME = "stockbook.links"

        /**
         * The file for the shop whose data is in [dataDir]: next to the first business's data (Google's backup takes
         * only the files it names), and in `business_links/` for the others (their whole folder is backed up).
         */
        fun forDataDir(dataDir: File): File {
            val parent = dataDir.parentFile
            return if (parent?.name == "businesses") {
                File(parent.parentFile, "business_links/${dataDir.name}.links").also { it.parentFile?.mkdirs() }
            } else {
                File(dataDir, NAME)
            }
        }

        /** The secrets in [s]: "device/<id>" for each linked phone (owner phone), "staff" for this staff phone. */
        fun of(s: Settings): Map<String, String> {
            val out = HashMap<String, String>()
            s.linkedDevices.forEach { if (it.secret.isNotEmpty()) out["device/${it.id}"] = it.secret }
            s.staffLink?.secret?.takeIf { it.isNotEmpty() }?.let { out["staff"] = it }
            return out
        }

        /** [s] with the secrets from [m] put back where the settings have none. */
        fun with(s: Settings, m: Map<String, String>): Settings {
            if (m.isEmpty()) return s
            return s.copy(
                linkedDevices = s.linkedDevices.map { d ->
                    if (d.secret.isNotEmpty()) d else m["device/${d.id}"]?.let { d.copy(secret = it) } ?: d
                },
                staffLink = s.staffLink?.let { l ->
                    if (l.secret.isNotEmpty()) l else m["staff"]?.let { l.copy(secret = it) } ?: l
                },
            )
        }
    }
}
