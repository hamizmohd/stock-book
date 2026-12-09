package com.stockbook.app.data.cloud

import java.io.File
import java.io.IOException
import java.io.OutputStream

/** A file in the cloud folder: Drive's id, the name the app gave it, its size and MD5, and its labels. */
data class CloudFile(
    val id: String,
    val name: String,
    val size: Long,
    val md5: String?,
    /** When it was uploaded (milliseconds). */
    val created: Long,
    /** Short labels kept beside the file (Drive's appProperties): what it is, which business, which key. */
    val props: Map<String, String>,
)

/** The signed-in account: its address and how full its storage is (bytes; [limit] 0 when unlimited). */
data class CloudAccount(val email: String, val used: Long, val limit: Long)

/**
 * Why a cloud call failed, in terms the owner can act on. Anything else (a bug, a damaged reply) is [SERVER].
 */
class CloudError(val kind: Kind, message: String, cause: Throwable? = null) : IOException(message, cause) {
    enum class Kind {
        /** No internet, or the connection dropped: try again later. */
        OFFLINE,

        /** The account was removed from the phone or access was withdrawn: sign in again. */
        SIGN_IN,

        /** The Google account's storage is full. */
        FULL,

        /** A file isn't there, or doesn't match what was sent. */
        DAMAGED,

        /** Google answered with an error that trying again later may fix. */
        SERVER,
    }
}

/**
 * The app's own hidden folder in the owner's cloud storage (Google Drive's app data folder). Every call may block on
 * the network: call off the main thread. Failures are [CloudError]s.
 */
interface CloudStore {
    /** Every file in the folder whose name starts with [prefix]. */
    fun list(prefix: String): List<CloudFile>

    /**
     * Uploads [file] as [name] with [props], reporting bytes sent of the total. Returns the stored file, whose MD5 the
     * caller compares with what it sent.
     */
    fun upload(
        name: String,
        props: Map<String, String>,
        file: File,
        progress: (sent: Long, total: Long) -> Unit = { _, _ -> },
    ): CloudFile

    /** Writes the file's bytes to [out] (left open). */
    fun download(id: String, out: OutputStream)

    /** Deletes the file; one already gone is not an error. */
    fun delete(id: String)

    /** Who is signed in, and their storage. */
    fun account(): CloudAccount
}
