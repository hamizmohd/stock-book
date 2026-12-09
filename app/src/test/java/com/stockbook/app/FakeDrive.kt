package com.stockbook.app

import com.stockbook.app.data.cloud.TokenSource
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.MessageDigest
import java.time.Instant

/**
 * A local web server that answers like Google Drive's REST API for the app data folder (list with pages, resumable
 * upload, download, delete, about), so [com.stockbook.app.data.cloud.DriveStore] is tested over real HTTP.
 * Faults can be queued: an error status, or a connection dropped after part of an upload piece arrived.
 */
class FakeDrive : AutoCloseable {
    class Stored(
        val id: String,
        val name: String,
        val bytes: ByteArray,
        val props: Map<String, String>,
        val created: Long,
    )

    /** A fault for the first request starting with [match], after [skip] such requests went through. */
    sealed class Fault(val match: String, var skip: Int) {
        /** Answers [code] with Google's error [reason]. */
        class Status(match: String, val code: Int, val reason: String = "", skip: Int = 0) : Fault(match, skip)

        /** Keeps the first [keep] bytes of an upload piece, then drops the connection. */
        class Drop(match: String, val keep: Int = 0, skip: Int = 0) : Fault(match, skip)
    }

    private class Session(val name: String, val props: Map<String, String>, val total: Long) {
        val data = ByteArrayOutputStream()
    }

    val files = LinkedHashMap<String, Stored>()
    val faults = ArrayDeque<Fault>()
    val requests = mutableListOf<String>()

    /** The token Google accepts now; the app's token source hands out "t1", then "t2"... on each renewal. */
    var valid = "t1"
    var refreshes = 0
    var pageSize = 2
    var full = false
    var badMd5 = false
    var now = 1_765_000_000_000L
    var uploadedBytes = 0L
    private var issued = "t1"
    private var nextId = 1
    private val sessions = HashMap<String, Session>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val url: String get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.createContext("/") { ex ->
            try {
                handle(ex)
            } finally {
                ex.close()
            }
        }
        server.start()
    }

    val tokens = object : TokenSource {
        override fun token() = issued

        override fun refresh(expired: String): String {
            refreshes++
            issued = "t${refreshes + 1}"
            return issued
        }
    }

    fun named(prefix: String) = files.values.filter { it.name.startsWith(prefix) }

    override fun close() = server.stop(0)

    private fun handle(ex: HttpExchange) {
        val call = "${ex.requestMethod} ${ex.requestURI.path}"
        requests += call
        val body = ex.requestBody.readBytes()
        faults.firstOrNull { call.startsWith(it.match) }?.takeIf { f -> f.skip-- <= 0 }?.let { f ->
            faults.remove(f)
            when (f) {
                is Fault.Status -> return error(ex, f.code, f.reason)

                is Fault.Drop -> {
                    sessionOf(ex)?.let { s -> append(s, ex, body.copyOf(minOf(f.keep, body.size))) }
                    throw IOException("dropped")
                }
            }
        }
        if (ex.requestHeaders.getFirst("Authorization") != "Bearer $valid") return error(ex, 401, "authError")
        route(ex, call, body)
    }

    private fun route(ex: HttpExchange, call: String, body: ByteArray) {
        val q = query(ex)
        val id = ex.requestURI.path.substringAfterLast('/')
        when {
            call == "GET /drive/v3/files" -> list(ex, q)

            call == "POST /upload/drive/v3/files" -> start(ex, body)

            call.startsWith("PUT /upload/session/") -> piece(ex, body)

            call.startsWith("GET /drive/v3/files/") && q["alt"] == "media" ->
                files[id]?.let { send(ex, 200, it.bytes) } ?: error(ex, 404, "notFound")

            call.startsWith("DELETE /drive/v3/files/") ->
                if (files.remove(id) != null) ex.sendResponseHeaders(204, -1) else error(ex, 404, "notFound")

            call == "GET /drive/v3/about" -> {
                val used = files.values.sumOf { it.bytes.size }
                val quota = JSONObject().put("usage", "$used").put("limit", "15000000000")
                val user = JSONObject().put("emailAddress", "shop@example.com")
                json(ex, JSONObject().put("user", user).put("storageQuota", quota))
            }

            else -> error(ex, 400, "badRequest")
        }
    }

    private fun list(ex: HttpExchange, q: Map<String, String>) {
        val all = files.values.toList()
        val from = q["pageToken"]?.toInt() ?: 0
        val page = all.drop(from).take(pageSize)
        val o = JSONObject().put("files", JSONArray(page.map { meta(it) }))
        if (from + pageSize < all.size) o.put("nextPageToken", "${from + pageSize}")
        json(ex, o)
    }

    private fun start(ex: HttpExchange, body: ByteArray) {
        if (full) return error(ex, 403, "storageQuotaExceeded")
        val meta = JSONObject(String(body))
        val props = meta.optJSONObject("appProperties")
            ?.let { p -> p.keys().asSequence().associateWith { p.getString(it) } }
        val total = ex.requestHeaders.getFirst("X-Upload-Content-Length").toLong()
        val sid = "s${nextId++}"
        sessions[sid] = Session(meta.getString("name"), props.orEmpty(), total)
        ex.responseHeaders.add("Location", "$url/upload/session/$sid")
        ex.sendResponseHeaders(200, -1)
    }

    private fun sessionOf(ex: HttpExchange) = sessions[ex.requestURI.path.substringAfterLast('/')]

    private fun append(s: Session, ex: HttpExchange, bytes: ByteArray) {
        val range = ex.requestHeaders.getFirst("Content-Range").orEmpty()
        if (range.startsWith("bytes */")) return
        val from = range.removePrefix("bytes ").substringBefore('-').toLong()
        check(from == s.data.size().toLong()) { "piece starts at $from, Google has ${s.data.size()}" }
        s.data.write(bytes)
        uploadedBytes += bytes.size
    }

    private fun piece(ex: HttpExchange, body: ByteArray) {
        val s = sessionOf(ex) ?: return error(ex, 404, "notFound")
        val range = ex.requestHeaders.getFirst("Content-Range").orEmpty()
        if (!range.startsWith("bytes */") &&
            range.removePrefix("bytes ").substringBefore('-').toLong() != s.data.size().toLong()
        ) {
            return error(ex, 400, "badContentRange")
        }
        append(s, ex, body)
        if (s.data.size().toLong() == s.total) {
            val f = Stored("f${nextId++}", s.name, s.data.toByteArray(), s.props, now)
            files[f.id] = f
            json(ex, meta(f))
        } else {
            if (s.data.size() > 0) ex.responseHeaders.add("Range", "bytes=0-${s.data.size() - 1}")
            ex.sendResponseHeaders(308, -1)
        }
    }

    private fun meta(f: Stored) = JSONObject().put("id", f.id).put("name", f.name).put("size", "${f.bytes.size}")
        .put("md5Checksum", if (badMd5) "0".repeat(32) else md5(f.bytes))
        .put("createdTime", Instant.ofEpochMilli(f.created).toString())
        .put("appProperties", JSONObject(f.props as Map<*, *>))

    private fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }

    private fun query(ex: HttpExchange): Map<String, String> = ex.requestURI.rawQuery.orEmpty().split('&')
        .filter { '=' in it }
        .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    private fun error(ex: HttpExchange, code: Int, reason: String) {
        val errors = JSONArray().put(JSONObject().put("reason", reason))
        json(ex, JSONObject().put("error", JSONObject().put("code", code).put("errors", errors)), code)
    }

    private fun json(ex: HttpExchange, o: JSONObject, code: Int = 200) {
        ex.responseHeaders.add("Content-Type", "application/json")
        send(ex, code, o.toString().toByteArray())
    }

    private fun send(ex: HttpExchange, code: Int, bytes: ByteArray) {
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
