package com.stockbook.app.data.storage

import org.json.JSONObject
import java.security.SecureRandom

/**
 * Ties a journal to the snapshot it belongs to (T2, docs/DATA_FORMAT.md). Every snapshot gets a random epoch in its
 * header; when the journal is emptied after that snapshot, its first line says the same epoch. A power cut after the
 * new snapshot was moved in but before the journal was emptied leaves the old journal behind: its epoch doesn't match,
 * so it is set aside instead of being played over the newer snapshot (which would bring back old versions and
 * deleted records). A journal without an epoch line (an older app) is read as before.
 */
internal object JournalEpoch {
    private val random = SecureRandom()

    /** A new epoch: 16 hex characters. */
    fun new(): String = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    /** The journal's first line for [epoch]. */
    fun line(epoch: String): String = JSONObject().put("op", "epoch").put("id", epoch).toString()

    /** The epoch in a snapshot's header line, or null (older snapshot, or not a header). */
    fun ofHeader(header: String?): String? =
        header?.let { runCatching { JSONObject(it).optString("epoch") }.getOrNull() }?.ifBlank { null }
}
