package com.stockbook.app.data.sync

import com.stockbook.app.util.Sync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64

/** A separate protocol and port: a staff invitation can never authenticate to full shop sync. */
class StaffConnection(private val workspace: StaffWorkspace, private val flush: () -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: ServerSocket? = null
    private val slots = Semaphore(2)

    suspend fun stop() = withContext(Dispatchers.IO) {
        server?.close()
        server = null
    }

    suspend fun start() = withContext(Dispatchers.IO) {
        if (server?.isClosed == false) return@withContext
        val listener = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(PORT))
        }
        server = listener
        scope.launch {
            while (!listener.isClosed) {
                val socket = runCatching { listener.accept() }.getOrNull() ?: break
                if (!slots.tryAcquire()) {
                    socket.close()
                } else {
                    launch {
                        try {
                            socket.use { runCatching { serve(it) } }
                        } finally {
                            slots.release()
                        }
                    }
                }
            }
        }
    }

    private suspend fun serve(socket: Socket) {
        socket.soTimeout = 10_000
        val input = DataInputStream(socket.getInputStream())
        val output = DataOutputStream(socket.getOutputStream())
        val hello = JSONObject(Sync.readPlain(input))
        require(hello.getString("magic") == MAGIC)
        val id = hello.getString("id")
        val publicKey = hello.getString("pub")
        val code = withContext(Dispatchers.Main) { workspace.current(id).code }
        val pair = Sync.newKeyPair()
        Sync.writePlain(
            output,
            JSONObject().put("pub", Base64.getEncoder().encodeToString(pair.public.encoded)).toString(),
        )
        val channel = Sync.Channel(input, output, pair, Base64.getDecoder().decode(publicKey), false)
        val auth = JSONObject(channel.read(16 * 1024, 64L * 1024))
        if (!channel.proves("client", code, auth.optString("proof"))) {
            delay(1_000)
            channel.write(JSONObject().put("error", "Invalid invitation").toString())
            return
        }
        val bound = runCatching { withContext(Dispatchers.Main) { workspace.bind(id, publicKey) } }
        if (bound.isFailure) {
            channel.write(JSONObject().put("error", "Device access denied").toString())
            return
        }
        channel.write(JSONObject().put("proof", channel.proof("server", code)).toString())
        val request = JSONObject(channel.read(64 * 1024, 256L * 1024))
        var accepted = false
        val response = runCatching {
            val result = withContext(Dispatchers.Main) { workspace.handle(id, publicKey, request) }
            accepted = true
            if (request.optString("op") == "sale") flush()
            result
        }.getOrElse { JSONObject().put("error", it.message ?: "Request refused").put("retry", accepted) }
        channel.write(response.toString())
    }

    companion object {
        const val PORT = 47_652
        const val MAGIC = "SB-STAFF-1"
    }
}

/** Session credentials and approved data stay in memory; closing this client forgets both. */
class StaffClient {
    private val key = Sync.newKeyPair()

    suspend fun request(address: String, invitation: String, request: JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
            val parts = invitation.trim().split(':')
            require(parts.size == 2 && parts[1].length == 20) { "Paste the owner's complete invitation" }
            Socket().use { socket ->
                socket.connect(InetSocketAddress(address.trim(), StaffConnection.PORT), 5_000)
                socket.soTimeout = 10_000
                val input = DataInputStream(socket.getInputStream())
                val output = DataOutputStream(socket.getOutputStream())
                Sync.writePlain(
                    output,
                    JSONObject().put("magic", StaffConnection.MAGIC).put("id", parts[0])
                        .put("pub", Base64.getEncoder().encodeToString(key.public.encoded)).toString(),
                )
                val hello = JSONObject(Sync.readPlain(input))
                val channel = Sync.Channel(input, output, key, Base64.getDecoder().decode(hello.getString("pub")), true)
                channel.write(JSONObject().put("proof", channel.proof("client", parts[1])).toString())
                val auth = JSONObject(channel.read(16 * 1024, 64L * 1024))
                require(!auth.has("error")) { auth.optString("error") }
                require(channel.proves("server", parts[1], auth.optString("proof"))) {
                    "Owner phone could not be verified"
                }
                channel.write(request.toString())
                // Saving and flushing the owner's journal can take longer than a catalogue request.
                // Keep the same requestId on retry if the reply is lost.
                if (request.optString("op") == "sale") socket.soTimeout = 30_000
                val response = JSONObject(channel.read(2 * 1024 * 1024, 8L * 1024 * 1024))
                if (response.has("error")) {
                    if (response.optBoolean("retry")) error(response.getString("error"))
                    throw StaffRequestRejected(response.getString("error"))
                }
                response
            }
        }
}

class StaffRequestRejected(message: String) : IllegalArgumentException(message)
