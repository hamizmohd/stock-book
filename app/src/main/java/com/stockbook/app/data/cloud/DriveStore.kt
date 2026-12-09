package com.stockbook.app.data.cloud

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpRetryException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant

/** The access token for Drive calls. [refresh] is asked once when Google says [expired] no longer works. */
interface TokenSource {
    fun token(): String

    fun refresh(expired: String): String
}

/** A token Google gave on its consent screen, used as it is (it lasts about an hour; it isn't renewed). */
class FixedToken(private val token: String) : TokenSource {
    override fun token() = token

    override fun refresh(expired: String): String = throw CloudError(CloudError.Kind.SIGN_IN, "Sign in again")
}

/**
 * Google Drive's app data folder over its REST API (v3), with plain HTTPS: no Google client library. Only the app's
 * hidden folder is used (scope `drive.appdata`).
 *
 * Google asks apps to wait and try again on "too many requests" and server errors; this does, up to [TRIES] times with
 * growing pauses. An expired token is renewed once per call. Uploads are resumable: sent in [chunk]-byte pieces, and
 * after a dropped connection the upload continues from what Google has.
 */
class DriveStore(
    private val tokens: TokenSource,
    private val api: String = "https://www.googleapis.com",
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val chunk: Int = CHUNK,
) : CloudStore {
    /** A request body that can be written again if the request is retried. */
    private class Body(val length: Long, val type: String?, val write: (OutputStream) -> Unit)

    private class Reply(val code: Int, val location: String?, val range: String?, val text: String)

    override fun list(prefix: String): List<CloudFile> {
        val files = ArrayList<CloudFile>()
        var page: String? = null
        do {
            val url = "$api/drive/v3/files?spaces=appDataFolder&pageSize=1000&q=${enc("trashed = false")}" +
                "&fields=${enc("nextPageToken,files($FIELDS)")}" + (page?.let { "&pageToken=${enc(it)}" } ?: "")
            val json = JSONObject(text("GET", url))
            json.optJSONArray("files")?.let { a -> for (i in 0 until a.length()) files += file(a.getJSONObject(i)) }
            page = json.optString("nextPageToken").ifBlank { null }
        } while (page != null)
        return files.filter { it.name.startsWith(prefix) }
    }

    override fun upload(
        name: String,
        props: Map<String, String>,
        file: File,
        progress: (sent: Long, total: Long) -> Unit,
    ): CloudFile {
        val total = file.length()
        var session = startUpload(name, props, total)
        var sent = 0L
        var drops = 0
        var restarted = false
        while (true) {
            val step = try {
                sendPiece(session, file, sent, total)
            } catch (e: CloudError) {
                when {
                    // Google forgot the upload (it expires after a week, or the server lost it): start once more.
                    e.kind == CloudError.Kind.DAMAGED && !restarted -> {
                        restarted = true
                        session = startUpload(name, props, total)
                        sent = 0
                        continue
                    }

                    e.kind == CloudError.Kind.OFFLINE && drops++ < DROPS -> {
                        pause(wait(drops))
                        askProgress(session, total)
                    }

                    else -> throw e
                }
            }
            if (step.done != null) return step.done.also { progress(total, total) }
            sent = step.next
            progress(sent, total)
        }
    }

    override fun download(id: String, out: OutputStream) {
        exchange(Request("GET", "$api/drive/v3/files/${enc(id)}?alt=media")) { c ->
            try {
                c.inputStream.use { it.copyTo(out) }
            } catch (e: IOException) {
                throw CloudError(CloudError.Kind.OFFLINE, "The download was cut off", e)
            }
        }
    }

    override fun delete(id: String) {
        exchange(Request("DELETE", "$api/drive/v3/files/${enc(id)}", gone = true)) { }
    }

    override fun account(): CloudAccount {
        val json = JSONObject(text("GET", "$api/drive/v3/about?fields=${enc("user(emailAddress),storageQuota")}"))
        val quota = json.optJSONObject("storageQuota")
        return CloudAccount(
            json.optJSONObject("user")?.optString("emailAddress").orEmpty(),
            quota?.optString("usage")?.toLongOrNull() ?: 0,
            quota?.optString("limit")?.toLongOrNull() ?: 0,
        )
    }

    // ---------- resumable upload ----------

    /** One step of an upload: the file when Google has all of it, else the next byte to send. */
    private class Step(val done: CloudFile?, val next: Long)

    private fun startUpload(name: String, props: Map<String, String>, total: Long): String {
        val meta = JSONObject().put("name", name).put("parents", org.json.JSONArray().put("appDataFolder"))
            .put("appProperties", JSONObject(props as Map<*, *>)).toString().toByteArray()
        val reply = call(
            Request(
                "POST",
                "$api/upload/drive/v3/files?uploadType=resumable&fields=${enc(FIELDS)}",
                Body(meta.size.toLong(), "application/json; charset=UTF-8") { it.write(meta) },
                mapOf("X-Upload-Content-Type" to "application/octet-stream", "X-Upload-Content-Length" to "$total"),
            ),
        )
        return reply.location ?: throw CloudError(CloudError.Kind.SERVER, "Google didn't start the upload")
    }

    private fun sendPiece(session: String, file: File, from: Long, total: Long): Step {
        val len = minOf(chunk.toLong(), total - from)
        val range = if (total == 0L) "bytes */0" else "bytes $from-${from + len - 1}/$total"
        val body = Body(len, "application/octet-stream") { out ->
            RandomAccessFile(file, "r").use { f ->
                f.seek(from)
                val buf = ByteArray(BUFFER)
                var left = len
                while (left > 0) {
                    val r = f.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (r < 0) throw IOException("The file got shorter while it was sent")
                    out.write(buf, 0, r)
                    left -= r
                }
            }
        }
        // Not resent on a dropped connection: the upload asks Google what arrived and goes on from there.
        return step(call(Request("PUT", session, body, mapOf("Content-Range" to range), resend = false)))
    }

    /** After a dropped connection: how much of the upload Google has. */
    private fun askProgress(session: String, total: Long): Step =
        step(call(Request("PUT", session, Body(0, null) { }, mapOf("Content-Range" to "bytes */$total"))))

    private fun step(reply: Reply): Step = if (reply.code == RESUME) {
        // "bytes=0-N": Google has bytes up to N. No Range: it has nothing yet.
        Step(null, reply.range?.substringAfterLast('-')?.toLongOrNull()?.plus(1) ?: 0)
    } else {
        Step(file(JSONObject(reply.text)), 0)
    }

    // ---------- requests ----------

    /**
     * One request. With [gone], "not found" counts as done (deleting what is already gone). Unless [resend] is false,
     * a dropped connection or a busy Google is tried again; an upload piece isn't, the upload asks what arrived first.
     */
    private class Request(
        val method: String,
        val url: String,
        val body: Body? = null,
        val headers: Map<String, String> = emptyMap(),
        val gone: Boolean = false,
        val resend: Boolean = true,
    )

    private fun text(method: String, url: String): String = call(Request(method, url)).text

    private fun call(req: Request): Reply = exchange(req) { c ->
        val code = codeOf(c)
        val text = if (code == RESUME) "" else c.inputStream.bufferedReader().use { it.readText() }
        Reply(code, c.getHeaderField("Location"), c.getHeaderField("Range"), text)
    }

    /**
     * Sends [req], retrying as Google asks, and gives the connection to [read] when it succeeded (2xx, or 308 in an
     * upload). Anything else becomes a [CloudError].
     */
    private fun <T> exchange(req: Request, read: (HttpURLConnection) -> T): T {
        var token = tokens.token()
        var renewed = false
        var attempt = 0
        while (true) {
            val c = connection(req, token)
            try {
                req.body?.let { send(c, it) }
                val code = codeOf(c)
                if (succeeded(code, req.gone)) return read(c)
                val reason = reasonOf(c)
                when {
                    code == 401 && !renewed -> {
                        renewed = true
                        token = tokens.refresh(token)
                    }

                    retryable(code, reason) -> waitForBusyGoogle(req, ++attempt, code, reason)

                    else -> throw errorFor(code, reason)
                }
            } catch (e: CloudError) {
                throw e
            } catch (e: IOException) {
                waitForConnection(req, ++attempt, e)
            } finally {
                c.disconnect()
            }
        }
    }

    private fun send(c: HttpURLConnection, body: Body) = c.outputStream.use { body.write(it) }

    private fun succeeded(code: Int, gone: Boolean) = when (code) {
        in 200..299, RESUME -> true
        404 -> gone
        else -> false
    }

    /** Google is busy or had a hiccup: pause before [attempt], or give up. */
    private fun waitForBusyGoogle(req: Request, attempt: Int, code: Int, reason: String) {
        if (!req.resend) throw CloudError(CloudError.Kind.OFFLINE, "Upload interrupted")
        if (attempt >= TRIES) throw errorFor(code, reason)
        pause(wait(attempt))
    }

    /** The connection failed or dropped: pause before trying once more, or say there is no connection. */
    private fun waitForConnection(req: Request, attempt: Int, e: IOException) {
        if (!req.resend || attempt >= OFFLINE_TRIES) {
            throw CloudError(CloudError.Kind.OFFLINE, "No connection to Google", e)
        }
        pause(wait(attempt))
    }

    /** A connection ready to send (nothing goes out until its body is written or its answer read). */
    private fun connection(req: Request, token: String) = (URL(req.url).openConnection() as HttpURLConnection).apply {
        requestMethod = req.method
        instanceFollowRedirects = false
        connectTimeout = CONNECT_MS
        readTimeout = READ_MS
        setRequestProperty("Authorization", "Bearer $token")
        req.headers.forEach { (k, v) -> setRequestProperty(k, v) }
        req.body?.let { body ->
            doOutput = true
            body.type?.let { setRequestProperty("Content-Type", it) }
            setFixedLengthStreamingMode(body.length)
        }
    }

    /**
     * The status code. Java's own connection refuses to read a 401 for a request whose body was streamed (an upload);
     * that is still "sign-in expired", not a lost connection.
     */
    private fun codeOf(c: HttpURLConnection): Int = try {
        c.responseCode
    } catch (e: HttpRetryException) {
        e.responseCode()
    }

    private fun reasonOf(c: HttpURLConnection): String = runCatching {
        val text = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
        JSONObject(text).optJSONObject("error")?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason")
    }.getOrNull().orEmpty()

    private fun retryable(code: Int, reason: String) =
        code == 429 || code in 500..599 || (code == 403 && reason in SLOW_DOWN)

    private fun errorFor(code: Int, reason: String): CloudError = when {
        code == 403 && reason in FULL -> CloudError(CloudError.Kind.FULL, "Google Drive is full")
        code == 401 || code == 403 -> CloudError(CloudError.Kind.SIGN_IN, "Google refused access ($code $reason)")
        code == 404 || code == 410 -> CloudError(CloudError.Kind.DAMAGED, "Not found in Google Drive")
        else -> CloudError(CloudError.Kind.SERVER, "Google Drive error $code $reason")
    }

    private fun wait(attempt: Int): Long = BASE_WAIT_MS shl minOf(attempt - 1, MAX_SHIFT)

    private fun file(o: JSONObject): CloudFile {
        val props = o.optJSONObject("appProperties")
        return CloudFile(
            id = o.getString("id"),
            name = o.optString("name"),
            size = o.optString("size").toLongOrNull() ?: 0,
            md5 = o.optString("md5Checksum").ifBlank { null },
            created = runCatching { Instant.parse(o.optString("createdTime")).toEpochMilli() }.getOrDefault(0),
            props = props?.keys()?.asSequence()?.associateWith { props.optString(it) }.orEmpty(),
        )
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    companion object {
        /** Upload pieces: a multiple of 256 KB, as Google requires. */
        const val CHUNK = 8 shl 20
        private const val BUFFER = 64 shl 10
        private const val RESUME = 308
        private const val TRIES = 6
        private const val OFFLINE_TRIES = 2
        private const val DROPS = 5
        private const val BASE_WAIT_MS = 1_000L
        private const val MAX_SHIFT = 5
        private const val CONNECT_MS = 20_000
        private const val READ_MS = 60_000
        private const val FIELDS = "id,name,size,md5Checksum,createdTime,appProperties"
        private val SLOW_DOWN = setOf("rateLimitExceeded", "userRateLimitExceeded", "backendError")
        private val FULL = setOf("storageQuotaExceeded", "quotaExceeded")
    }
}
