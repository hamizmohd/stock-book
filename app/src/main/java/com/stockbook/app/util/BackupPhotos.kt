package com.stockbook.app.util

import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest

/** New full backups declare every photo, so missing entries cannot silently pass verification. */
internal class BackupPhotos {
    private val observed = JSONObject()
    private var declared: JSONObject? = null

    fun copy(name: String, input: InputStream, output: OutputStream?): Long {
        val digest = MessageDigest.getInstance("SHA-256")
        val size = AutoBackup.copyPhoto(DigestInputStream(input, digest), output)
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        observed.put(name, JSONObject().put("bytes", size).put("sha256", hash))
        return size
    }

    fun json(): String = JSONObject().put("version", 1).put("photos", observed).toString()

    fun read(input: InputStream) {
        val out = java.io.ByteArrayOutputStream()
        AutoBackup.copyPhoto(input, out)
        val metadata = JSONObject(out.toString(Charsets.UTF_8.name()))
        require(metadata.getInt("version") == 1) { "Unsupported backup manifest" }
        declared = metadata.getJSONObject("photos")
    }

    fun verify() {
        val expected = declared ?: return // Older full backups had ZIP CRCs but no photo manifest.
        require(expected.keys().asSequence().toSet() == observed.keys().asSequence().toSet()) {
            "Photos are missing from this backup"
        }
        expected.keys().forEach { name ->
            val a = expected.getJSONObject(name)
            val b = observed.getJSONObject(name)
            require(a.getLong("bytes") == b.getLong("bytes") && a.getString("sha256") == b.getString("sha256")) {
                "A photo in this backup is damaged"
            }
        }
    }

    companion object {
        const val NAME = "backup-manifest.json"
    }
}
