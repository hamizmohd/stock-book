package com.stockbook.app.util

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.stockbook.app.data.sync.SyncHost
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Sync between shop phones on the same Wi-Fi, phone to phone (no internet, no server, no account).
 * One phone is the main phone; others connect to it with its address and a 10-character pairing code.
 * Each side sends what changed since the last sync; for every record the newer edit wins, and deletes carry over.
 * The connection is encrypted (see "encryption" below); the pairing code itself never travels over the Wi-Fi.
 */
object Sync {
    const val PORT = 47_651

    /**
     * Protocol version. 2: encrypted. 3: 10-character pairing codes. Phones on another version are refused with a
     * clear message (update both phones).
     */
    private const val MAGIC = "SB-SYNC-3"

    /** Shown to a phone running a different Stock Book version. */
    const val UPDATE_BOTH = "The other phone has a different version of Stock Book. Update Stock Book on both phones."

    /**
     * Pairing codes: 10 characters from 32 that can't be mixed up when read out or typed (no 0/O, no 1/I), about
     * 50 bits. Someone sitting between the two phones can catch one proof and then try codes on their own computer;
     * with 2^50 codes and 10,000 PBKDF2 rounds each that is about 10^19 hash computations, which is out of reach
     * (a 6-digit code fell in seconds).
     */
    const val CODE_LENGTH = 10
    private const val CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"

    fun newPairingCode(): String {
        val r = java.security.SecureRandom()
        return String(CharArray(CODE_LENGTH) { CODE_ALPHABET[r.nextInt(CODE_ALPHABET.length)] })
    }

    /** What the user typed, as a code: capitals, without spaces or dashes, only characters a code can contain. */
    fun normaliseCode(typed: String): String = typed.uppercase().filter { it in CODE_ALPHABET }.take(CODE_LENGTH)

    fun isValidCode(c: String): Boolean = c.length == CODE_LENGTH && c.all { it in CODE_ALPHABET }

    /** For showing: two groups of five, "K7M2Q 9XW4R". */
    fun groupCode(c: String): String = c.chunked(5).joinToString(" ")
    private var server: ServerSocket? = null

    // Made on first use, so the pure helpers above (codes) work without Android, e.g. in plain JUnit tests.
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** Runs [f] on the main thread (where the data lives) and waits for its result. */
    private fun <T> onMain(f: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return f()
        var r: Result<T>? = null
        val latch = CountDownLatch(1)
        main.post {
            r = runCatching(f)
            latch.countDown()
        }
        if (!latch.await(60, TimeUnit.SECONDS)) error("timed out")
        return checkNotNull(r) { "no result" }.getOrThrow()
    }

    /** This phone's Wi-Fi address, e.g. 192.168.1.23. */
    fun localIp(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap {
                it.inetAddresses.toList()
            }.filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    val serverRunning: Boolean get() = server?.isClosed == false

    /**
     * How far the other phone's clock was from this phone's at the last sync, in milliseconds (positive = theirs is
     * ahead), or null before the first sync. When two phones edit the same record between syncs the later stamp wins,
     * so a clock that is minutes off can let the older edit win; the sync screen warns above [SKEW_WARN_MS].
     */
    var clockSkewMs by mutableStateOf<Long?>(null)
        private set
    const val SKEW_WARN_MS = 60_000L

    /** The other phone's clock minus ours; [sentAt]..[receivedAt] is our clock around the exchange (their reading is taken as the middle). */
    fun skew(theirWall: Long, sentAt: Long, receivedAt: Long): Long = theirWall - (sentAt + receivedAt) / 2

    // ---------- main phone ----------

    /** Wrong pairing codes in a row; after 5 the main phone stops answering for a while (stops code guessing). */
    private val failures = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile private var lockedUntil = 0L

    fun startServer(host: SyncHost) {
        if (serverRunning || starting) return
        starting = true
        failures.set(0)
        lockedUntil = 0 // a (new) pairing code starts with a clean slate
        // A main phone set up by an older version still has a 6-digit code: it gets a new, longer one.
        if (!isValidCode(host.settings.syncCode)) host.updateSettings { it.copy(syncCode = newPairingCode()) }
        // Opening a network port is not allowed on the screen thread.
        Thread({
            val ss = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(PORT))
                }
            }.getOrNull()
            starting = false
            if (ss == null) return@Thread
            server = ss
            while (!ss.isClosed) {
                val s = runCatching { ss.accept() }.getOrNull() ?: break
                Thread({
                    runCatching { serve(host, s) }
                    runCatching { s.close() }
                }, "sync-client").start()
            }
        }, "sync-server").apply { isDaemon = true }.start()
    }

    @Volatile private var starting = false

    fun stopServer() {
        val s = server
        server = null
        Thread { runCatching { s?.close() } }.start()
    }

    private fun serve(host: SyncHost, s: Socket) {
        s.soTimeout = 60_000
        val inp = DataInputStream(s.getInputStream())
        val out = DataOutputStream(s.getOutputStream())
        val hello = JSONObject(readPlain(inp))
        val magic = hello.optString("magic")
        if (magic != MAGIC) {
            // An older (or newer) Stock Book: tell it plainly instead of just hanging up.
            if (magic.startsWith("SB-SYNC-")) writePlain(out, JSONObject().put("error", UPDATE_BOTH).toString())
            return
        }
        if (System.currentTimeMillis() < lockedUntil) {
            writePlain(out, JSONObject().put("error", "too many wrong codes, try again in 10 minutes").toString())
            return
        }
        val pair = newKeyPair()
        val theirPub = Base64.getDecoder().decode(hello.optString("pub"))
        writePlain(out, JSONObject().put("pub", Base64.getEncoder().encodeToString(pair.public.encoded)).toString())
        val ch = Channel(inp, out, pair, theirPub, client = false)

        val code = onMain { host.settings.syncCode }
        val proof = JSONObject(ch.read()).optString("proof")
        if (code.isBlank() || !ch.proves("client", code, proof)) {
            Thread.sleep(1_000) // slow down guessing
            if (failures.incrementAndGet() >= 5) {
                lockedUntil = System.currentTimeMillis() + 10 * 60_000L
                failures.set(0)
            }
            ch.write(JSONObject().put("error", "wrong code").toString())
            return
        }
        failures.set(0)
        ch.write(JSONObject().put("ok", true).put("proof", ch.proof("server", code)).toString())

        val req = JSONObject(ch.read())
        val received = host.wallClock()
        val reply = onMain {
            if (req.has("wall")) clockSkewMs = skew(req.optLong("wall"), received, received)
            req.optJSONObject("changes")?.let { host.applyChanges(it) }
            host.changesSince(req.optLong("since", 0))
        }
        ch.write(JSONObject().put("ok", true).put("changes", reply).put("wall", host.wallClock()).toString())
    }

    // ---------- other phones ----------

    /** [skipped]: records from the other phone ignored because they were dated too far ahead ([com.stockbook.app.data.sync.HybridClock.MAX_AHEAD_MS]). */
    data class Outcome(val sent: Int, val received: Int, val skewMs: Long? = null, val skipped: Int = 0)

    /** Two-way sync with the main phone at [host]. Call off the main thread. */
    fun syncWith(shop: SyncHost, host: String, code: String): Outcome = syncVia(shop, host, PORT, code)

    /** [syncWith] on another port (tests put a listener between the two phones). */
    fun syncVia(shop: SyncHost, host: String, port: Int, code: String): Outcome {
        val pin = code.trim()
        val fresh = onMain { shop.settings.lastSync == 0L && shop.isEmptyShop() }
        val (mine, since, myNow) = onMain {
            val s = shop.settings
            val c = if (fresh) shop.noChanges() else shop.changesSince(s.lastSync)
            Triple(c, s.peerClock, c.optLong("now"))
        }
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host.trim(), port), 5_000)
            sock.soTimeout = 120_000
            val out = DataOutputStream(sock.getOutputStream())
            val inp = DataInputStream(sock.getInputStream())
            val pair = newKeyPair()
            writePlain(
                out,
                JSONObject().put(
                    "magic",
                    MAGIC,
                ).put("pub", Base64.getEncoder().encodeToString(pair.public.encoded)).toString(),
            )
            // A main phone on an older version hangs up without a word.
            val hello = runCatching { JSONObject(readPlain(inp)) }.getOrElse { error(UPDATE_BOTH) }
            hello.optString("error").takeIf { it.isNotBlank() }?.let { error(it) }
            val ch = Channel(inp, out, pair, Base64.getDecoder().decode(hello.optString("pub")), client = true)

            // Both sides show they know the pairing code before any shop data is sent.
            ch.write(JSONObject().put("proof", ch.proof("client", pin)).toString())
            val welcome = JSONObject(ch.read())
            welcome.optString("error").takeIf { it.isNotBlank() }?.let { error(it) }
            if (!ch.proves(
                    "server",
                    pin,
                    welcome.optString("proof"),
                )
            ) {
                error("the other phone does not know the pairing code")
            }

            val sentAt = shop.wallClock()
            ch.write(JSONObject().put("since", since).put("changes", mine).put("wall", sentAt).toString())
            val reply = JSONObject(ch.read())
            reply.optString("error").takeIf { it.isNotBlank() }?.let { error(it) }
            val theirs = reply.getJSONObject("changes")
            val skewMs = if (reply.has("wall")) skew(reply.optLong("wall"), sentAt, shop.wallClock()) else null
            val got = onMain {
                clockSkewMs = skewMs
                val n = shop.applyChanges(theirs, force = fresh)
                if (fresh) shop.dropEmptyLocalStores()
                // Only what was packed at [myNow] has been sent. A bill saved while the sync was on the wire is newer
                // than that and must go in the next round, so the mark stays at myNow (the records just received are
                // offered back once and ignored by the main phone, which already has them).
                shop.updateSettings { it.copy(lastSync = myNow, peerClock = theirs.optLong("now")) }
                n
            }
            return Outcome(
                mine.getJSONArray("puts").length() + mine.getJSONArray("dels").length(),
                got,
                skewMs,
                onMain {
                    shop.skippedFuture
                },
            )
        }
    }

    // ---------- encryption ----------
    //
    // Everything after the first two short "hello" messages is encrypted, so nobody else on the Wi-Fi can read the
    // shop's bills, parties or staff records as they pass. Each connection makes a fresh key pair on both phones
    // (ECDH on P-256); the shared secret gives one AES-256-GCM key per direction. The pairing code is never sent:
    // each phone proves it knows the code with an HMAC tied to this connection's keys.
    //
    // Someone who actively sits between the two phones (not just listening) can catch one proof and try codes
    // offline. With 10 characters from 32 (about 10^15 codes, 10,000 PBKDF2 rounds each) that is out of reach; with
    // the 6-digit code of protocol 2 it was not.

    private fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").apply {
        init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach { update(it) }
    }.doFinal()

    /** One encrypted connection. [client] says which end this phone is. */
    private class Channel(
        val inp: DataInputStream,
        val out: DataOutputStream,
        pair: KeyPair,
        theirPub: ByteArray,
        val client: Boolean,
    ) {
        private val sendKey: SecretKeySpec
        private val readKey: SecretKeySpec
        private val authKey: ByteArray
        private val salt: ByteArray
        private var sent = 0
        private var received = 0
        private val random = SecureRandom()

        init {
            val peer = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(theirPub)) as ECPublicKey
            val mine = pair.public as ECPublicKey
            // Only the curve this app uses: no weak or unexpected curve chosen by the other end.
            require(peer.params.order == mine.params.order && peer.params.curve == mine.params.curve) {
                "unexpected key"
            }
            val shared = KeyAgreement.getInstance("ECDH").apply {
                init(pair.private)
                doPhase(peer, true)
            }.generateSecret()
            val clientPub = if (client) pair.public.encoded else theirPub
            val serverPub = if (client) theirPub else pair.public.encoded
            val c2s = SecretKeySpec(hmac(shared, "SB-SYNC-2 client".toByteArray(), clientPub, serverPub), "AES")
            val s2c = SecretKeySpec(hmac(shared, "SB-SYNC-2 server".toByteArray(), clientPub, serverPub), "AES")
            sendKey = if (client) c2s else s2c
            readKey = if (client) s2c else c2s
            authKey = hmac(shared, "SB-SYNC-2 auth".toByteArray(), clientPub, serverPub)
            salt = MessageDigest.getInstance("SHA-256").digest(clientPub + serverPub).copyOf(16)
        }

        /** Proof that this end knows the pairing code, valid for this connection only. */
        fun proof(role: String, code: String): String {
            val stretched = SecretKeyFactory.getInstance(
                "PBKDF2WithHmacSHA256",
            ).generateSecret(PBEKeySpec(code.toCharArray(), salt, 10_000, 256)).encoded
            return Base64.getEncoder().encodeToString(hmac(authKey, role.toByteArray(), stretched))
        }

        fun proves(role: String, code: String, given: String): Boolean =
            MessageDigest.isEqual(proof(role, code).toByteArray(), given.toByteArray())

        /** Message number and direction are part of what is authenticated, so a message can't be replayed or sent back. */
        private fun aad(n: Int, fromClient: Boolean) = byteArrayOf(
            if (fromClient) 1 else 2,
            (n shr 24).toByte(),
            (
                n shr
                    16
                ).toByte(),
            (n shr 8).toByte(),
            n.toByte(),
        )

        fun write(text: String) {
            val plain = ByteArrayOutputStream().also { b ->
                GZIPOutputStream(b).use { it.write(text.toByteArray()) }
            }.toByteArray()
            val nonce = ByteArray(12).also { random.nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, nonce))
                updateAAD(aad(sent++, client))
            }
            val sealed = c.doFinal(plain)
            out.writeInt(nonce.size + sealed.size)
            out.write(nonce)
            out.write(sealed)
            out.flush()
        }

        fun read(): String {
            val n = inp.readInt()
            require(n in 29..200_000_000) { "bad size" }
            val b = ByteArray(n)
            inp.readFully(b)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, readKey, GCMParameterSpec(128, b, 0, 12))
                updateAAD(aad(received++, !client))
            }
            return gunzip(c.doFinal(b, 12, n - 12))
        }
    }

    /** The two short unencrypted "hello" messages (public keys only). Small on purpose: nothing big is read before the keys are agreed. */
    private fun writePlain(out: DataOutputStream, text: String) {
        val bytes = text.toByteArray()
        out.writeInt(bytes.size)
        out.write(bytes)
        out.flush()
    }

    private fun readPlain(inp: DataInputStream): String {
        val n = inp.readInt()
        require(n in 1..8_192) { "bad size" }
        val b = ByteArray(n)
        inp.readFully(b)
        return String(b, Charsets.UTF_8)
    }

    private fun gunzip(b: ByteArray): String {
        // Read at most 400 MB of unpacked data: a tiny "zip bomb" can't exhaust memory.
        val limit = 400L * 1024 * 1024
        val out = ByteArrayOutputStream()
        GZIPInputStream(b.inputStream()).use { z ->
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val r = z.read(buf)
                if (r < 0) {
                    break
                }
                total += r
                require(total <= limit) { "data too large" }
                out.write(buf, 0, r)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /** Background auto-sync every minute while the app is open (other phones only). */
    private var auto: Thread? = null
    fun startAuto(shop: SyncHost) {
        if (auto?.isAlive == true) return
        auto = Thread({
            while (true) {
                runCatching {
                    val s = onMain { shop.settings }
                    if (s.syncPeer.isNotBlank() && isValidCode(s.syncCode)) syncWith(shop, s.syncPeer, s.syncCode)
                }
                Thread.sleep(60_000)
            }
        }, "sync-auto").apply {
            isDaemon = true
            start()
        }
    }
}
