package com.stockbook.app.data.cloud

import org.json.JSONObject
import java.io.File

/**
 * What this phone knows about one business's Drive backup: when the last good copy was made and of what, and what
 * went wrong since. Kept on the phone only (never in a backup), beside [CloudSetup].
 */
class CloudState(private val file: File) {
    /** When the last copy was uploaded and checked (0: never from this phone). */
    var lastCopy = 0L

    /** When the copy made at [lastCopy] was last seen in Drive (made, or found there since). */
    var lastSeen = 0L

    /** Which recovery file is in Drive ("backup key id:code id"): a new code is sent even for an unchanged shop. */
    var recoverySent = ""

    /** The shop as it was at [lastCopy] ([CloudBackup] fingerprint): unchanged, no new copy is needed. */
    var fingerprint = ""

    /** The last failure ([CloudRunner.problemOf]: a [CloudError.Kind] name, PASSWORD or PHONE), "" when none. */
    var problem = ""

    /** When the failures began (the first failed try since the last good copy). */
    var problemSince = 0L

    /** Photo hashes no longer in the shop, with when that was first seen ([CloudBackup.prune]). */
    val missingSince = HashMap<String, Long>()

    /** Hashes of photo files already worked out, by "name|size|modified", so unchanged photos aren't read again. */
    val photoHashes = HashMap<String, String>()

    init {
        runCatching { if (file.exists()) read(JSONObject(file.readText())) }
    }

    private fun read(o: JSONObject) {
        lastCopy = o.optLong("lastCopy")
        lastSeen = o.optLong("lastSeen")
        recoverySent = o.optString("recoverySent")
        fingerprint = o.optString("fingerprint")
        problem = o.optString("problem")
        problemSince = o.optLong("problemSince")
        o.optJSONObject("missingSince")?.let { m -> m.keys().forEach { missingSince[it] = m.optLong(it) } }
        o.optJSONObject("photoHashes")?.let { m -> m.keys().forEach { photoHashes[it] = m.optString(it) } }
    }

    fun failed(kind: String, now: Long) {
        if (problem.isEmpty() || problemSince == 0L) problemSince = now
        problem = kind
    }

    /** Working again: the problem is gone (an unchanged shop whose copy is still in Drive). */
    fun fine() {
        problem = ""
        problemSince = 0
    }

    fun succeeded(now: Long, print: String) {
        lastCopy = now
        lastSeen = now
        fingerprint = print
        problem = ""
        problemSince = 0
    }

    /** Written to a new file first, so a phone switched off half way never leaves a broken one. */
    fun save() {
        val o = JSONObject().put("lastCopy", lastCopy).put("lastSeen", lastSeen).put("fingerprint", fingerprint)
            .put("problem", problem).put("problemSince", problemSince).put("recoverySent", recoverySent)
            .put("missingSince", JSONObject(missingSince as Map<*, *>))
            .put("photoHashes", JSONObject(photoHashes as Map<*, *>))
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".new")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        const val FILE = "cloud-state.json"
    }
}
