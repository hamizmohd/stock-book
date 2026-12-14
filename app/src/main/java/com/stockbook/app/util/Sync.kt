package com.stockbook.app.util

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.stockbook.app.data.BillNumbers
import com.stockbook.app.data.sync.ChangeSource
import com.stockbook.app.data.sync.SyncHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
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
     * Protocol version. 2: encrypted. 3: 10-character pairing codes. 4: changes sent in pieces ([sendChanges]).
     * Phones on another version are refused with a clear message (update both phones).
     */
    // 5: the main phone gives each paired phone a short code for its bill numbers (docs/SYNC.md).
    internal const val MAGIC = "SB-SYNC-5"

    /** Shown to a phone running a different Stock Book version. */
    const val UPDATE_BOTH = "The other phone has a different version of Stock Book. Update Stock Book on both phones."

    /** Shown when this phone's sale prefix would make its bill numbers (with its phone code) too long for GST. */
    const val PREFIX_TOO_LONG =
        "Bill numbers on this phone would be longer than 16 characters. Shorten the sale bill prefix to 4 " +
            "characters, or turn off yearly numbering, in Bill Settings."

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

    /** This phone's Wi-Fi address, e.g. 192.168.1.23. */
    fun localIp(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap {
                it.inetAddresses.toList()
            }.filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    const val SKEW_WARN_MS = 60_000L

    /** The other phone's clock minus ours; [sentAt]..[receivedAt] is our clock around the exchange (their reading is taken as the middle). */
    fun skew(theirWall: Long, sentAt: Long, receivedAt: Long): Long = theirWall - (sentAt + receivedAt) / 2

    // ---------- main phone ----------

    /**
     * Size limits for one message. Before the other phone has proved it knows the pairing code only small messages
     * are read (a stranger can't make this phone hold hundreds of MB). After that a message is a head or one piece
     * of changes ([PIECE_TEXT] and the record that went over it), so a few MB is plenty, whatever the shop's size.
     */
    const val HANDSHAKE_BYTES = 16 * 1024
    const val HANDSHAKE_TEXT = 64L * 1024
    const val DATA_BYTES = 8 * 1024 * 1024
    const val DATA_TEXT = 16L * 1024 * 1024

    /** About this much JSON text goes in one piece of changes: a piece is all a phone holds of the set at a time. */
    const val PIECE_TEXT = 1 shl 20

    /** Records in one change set at most (four years of a busy shop is under 200,000): stops a set that never ends. */
    const val MAX_RECORDS = 5_000_000

    /** Phones served at the same time; more connections are closed at once. */
    const val MAX_CONNECTIONS = 2

    /** Time allowed to finish the handshake and prove the code; the data exchange after it gets a minute. */
    const val HANDSHAKE_TIMEOUT_MS = 10_000
    const val DATA_TIMEOUT_MS = 60_000

    // ---------- other phones ----------

    /** [skipped]: records from the other phone ignored because they were dated too far ahead ([com.stockbook.app.data.sync.HybridClock.MAX_AHEAD_MS]). */
    data class Outcome(val sent: Int, val received: Int, val skewMs: Long? = null, val skipped: Int = 0)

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

    internal fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    internal fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").apply {
        init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach { update(it) }
    }.doFinal()

    /** One encrypted connection. [client] says which end this phone is. */
    internal class Channel(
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
            val stretched = Pbkdf2.sha256(code, salt, 10_000)
            return Base64.getEncoder().encodeToString(hmac(authKey, role.toByteArray(), stretched))
        }

        fun proves(role: String, code: String, given: String): Boolean =
            MessageDigest.isEqual(proof(role, code).toByteArray(), given.toByteArray())

        /** Message number and direction are part of what is authenticated, so a message can't be replayed or sent back. */
        private fun aad(n: Int, fromClient: Boolean) = byteArrayOf(
            if (fromClient) 1 else 2,
            (n shr 24).toByte(),
            (n shr 16).toByte(),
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

        /** Reads one message of at most [maxBytes] on the wire and [maxText] unpacked; a bigger one ends the connection. */
        fun read(maxBytes: Int = DATA_BYTES, maxText: Long = DATA_TEXT): String {
            val n = inp.readInt()
            require(n in 29..maxBytes) { "bad size" }
            val b = ByteArray(n)
            inp.readFully(b)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, readKey, GCMParameterSpec(128, b, 0, 12))
                updateAAD(aad(received++, !client))
            }
            return gunzip(c.doFinal(b, 12, n - 12), maxText)
        }
    }

    /** The two short unencrypted "hello" messages (public keys only). Small on purpose: nothing big is read before the keys are agreed. */
    internal fun writePlain(out: DataOutputStream, text: String) {
        val bytes = text.toByteArray()
        out.writeInt(bytes.size)
        out.write(bytes)
        out.flush()
    }

    internal fun readPlain(inp: DataInputStream): String {
        val n = inp.readInt()
        require(n in 1..8_192) { "bad size" }
        val b = ByteArray(n)
        inp.readFully(b)
        return String(b, Charsets.UTF_8)
    }

    /**
     * Sends a change set in pieces, never whole: `{"puts":[…]}` and then `{"dels":[…]}` messages of about
     * [PIECE_TEXT] characters each, then `{"end":true,"now":…,"count":…}`. [put] and [del] say what of each change
     * the other phone may see (a staff phone's role); [put] returns the change as sent, or null to leave it out.
     * The records are turned into JSON one by one as they go. Returns how many changes were sent.
     */
    internal fun sendChanges(
        ch: Channel,
        changes: ChangeSource,
        put: (JSONObject) -> JSONObject? = { it },
        del: (JSONObject) -> Boolean = { true },
    ): Int {
        var count = 0
        val piece = StringBuilder()
        var kind = ""
        fun flush() {
            if (piece.isEmpty()) return
            ch.write(piece.append("]}").toString())
            piece.setLength(0)
        }
        fun add(k: String, c: JSONObject) {
            if (k != kind || piece.length >= PIECE_TEXT) {
                flush()
                kind = k
            }
            piece.append(if (piece.isEmpty()) "{\"$k\":[" else ",").append(c.toString())
            count++
        }
        changes.forEach({ c -> put(c)?.let { add("puts", it) } }, { c -> if (del(c)) add("dels", c) })
        flush()
        ch.write(JSONObject().put("end", true).put("now", changes.now).put("count", count).toString())
        return count
    }

    /**
     * Wrong pairing codes in a row from one Wi-Fi address; after 5 that address is turned away for 10 minutes (stops
     * code guessing). Other phones keep syncing, so one stranger can't block the whole shop. [seen] is when the
     * address last connected, so the oldest can go when there are many ([guardFor]).
     */
    class Guard(var failures: Int = 0, var lockedUntil: Long = 0, @Volatile var seen: Long = 0)

    /** At most this many addresses are remembered; the oldest without a lockout go first. */
    const val MAX_GUARDS = 256

    /**
     * The [Guard] of [address] (T5): made when new, after dropping the addresses with nothing to remember (no wrong
     * codes, no lockout running) and, if there are still [MAX_GUARDS], the ones seen longest ago. A stranger trying
     * thousands of addresses can't grow the map without end.
     */
    fun guardFor(guards: MutableMap<String, Guard>, address: String, now: Long = System.currentTimeMillis()): Guard {
        if (address !in guards && guards.size >= MAX_GUARDS) {
            guards.entries.removeIf { (_, g) -> synchronized(g) { g.failures == 0 && g.lockedUntil <= now } }
            if (guards.size >= MAX_GUARDS) {
                guards.entries.sortedBy { it.value.seen }.take(guards.size - MAX_GUARDS + 1).forEach {
                    guards.remove(it.key)
                }
            }
        }
        return guards.getOrPut(address) { Guard() }.also { it.seen = now }
    }

    /**
     * One deadline for the whole handshake (T5). A socket's read timeout limits each read, not the handshake, so a
     * connection sending a byte every few seconds could hold one of the two connection slots for hours; two such
     * connections would stop every phone syncing. The job closes [s] after [ms] (ending any read still waiting)
     * unless it is cancelled once the other phone has proved the code.
     */
    fun handshakeDeadline(scope: CoroutineScope, s: Socket, ms: Long = HANDSHAKE_TIMEOUT_MS.toLong()): Job =
        scope.launch {
            delay(ms)
            runCatching { s.close() }
        }

    /**
     * Reads a change set sent by [sendChanges]: [piece] gets each piece (`{"puts":[…]}` or `{"dels":[…]}`) as it
     * arrives, in order. Returns the sender's `now`. Messages are numbered and sealed ([Channel]), so none can be
     * left out or swapped; the end message makes sure the set wasn't cut short.
     */
    internal suspend fun readChanges(ch: Channel, piece: suspend (JSONObject) -> Unit): Long {
        var count = 0L
        while (true) {
            val m = JSONObject(ch.read())
            if (m.optBoolean("end")) {
                check(m.optLong("count", -1) == count) { "Not all changes arrived. Sync again." }
                return m.optLong("now")
            }
            count += (m.optJSONArray("puts")?.length() ?: 0) + (m.optJSONArray("dels")?.length() ?: 0)
            check(count <= MAX_RECORDS) { "data too large" }
            piece(m)
        }
    }

    internal fun gunzip(b: ByteArray, limit: Long): String {
        // Unpack at most [limit] bytes: a tiny "zip bomb" can't exhaust memory.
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
}

/**
 * Sync for one shop: the main phone's server (connections, wrong-code lockouts), syncing with a main phone, and
 * automatic sync every minute. Made once by the app container; [Sync] holds the parts that don't change (codes,
 * limits, encryption).
 */
class SyncService(
    private val shop: SyncHost,
    /** [Sync.PORT]; tests use their own. */
    private val port: Int = Sync.PORT,
    /** The whole handshake must finish within this ([Sync.handshakeDeadline]); tests use a shorter one. */
    private val handshakeMs: Long = Sync.HANDSHAKE_TIMEOUT_MS.toLong(),
) {
    private var server: ServerSocket? = null

    /** Sockets: the server, each connection and auto-sync run here, off the main thread. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Runs [f] on the main thread (where the data lives) and returns its result. */
    private suspend fun <T> onMain(f: () -> T): T = com.stockbook.app.data.sync.checkedSyncMain(shop, f)

    val serverRunning: Boolean get() = server?.isClosed == false

    /**
     * How far the other phone's clock was from this phone's at the last sync, in milliseconds (positive = theirs is
     * ahead), or null before the first sync. When two phones edit the same record between syncs the later stamp wins,
     * so a clock that is minutes off can let the older edit win; the sync screen warns above [SKEW_WARN_MS].
     */
    var clockSkewMs by mutableStateOf<Long?>(null)
        private set

    var lastAutoError by mutableStateOf<String?>(null)
        private set

    /** Wrong codes per Wi-Fi address ([Sync.Guard]). */
    private val guards = ConcurrentHashMap<String, Sync.Guard>()

    private val slots = Semaphore(Sync.MAX_CONNECTIONS)

    fun startServer() {
        val host = shop
        if (serverRunning || starting) return
        starting = true
        guards.clear() // a (new) pairing code starts with a clean slate
        // A main phone set up by an older version still has a 6-digit code: it gets a new, longer one.
        if (!Sync.isValidCode(host.settings.syncCode)) host.updateSettings { it.copy(syncCode = Sync.newPairingCode()) }
        // Opening a network port is not allowed on the screen thread.
        scope.launch {
            val ss = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
            }.getOrNull()
            starting = false
            if (ss == null) return@launch
            server = ss
            while (!ss.isClosed) {
                val s = runCatching { ss.accept() }.getOrNull() ?: break
                if (!slots.tryAcquire()) {
                    runCatching { s.close() } // already serving the most phones at once
                } else {
                    launch {
                        try {
                            runCatching {
                                withContext(com.stockbook.app.data.sync.SyncSession(host.syncGeneration)) {
                                    serve(host, s)
                                }
                            }
                        } finally {
                            runCatching { s.close() }
                            slots.release()
                        }
                    }
                }
            }
        }
    }

    @Volatile private var starting = false

    fun stopServer() {
        val s = server
        server = null
        scope.launch { runCatching { s?.close() } }
    }

    private suspend fun serve(host: SyncHost, s: Socket) {
        s.soTimeout = Sync.HANDSHAKE_TIMEOUT_MS
        val deadline = Sync.handshakeDeadline(scope, s, handshakeMs)
        val guard = Sync.guardFor(guards, s.inetAddress?.hostAddress ?: "?")
        val inp = DataInputStream(s.getInputStream())
        val out = DataOutputStream(s.getOutputStream())
        val hello = JSONObject(Sync.readPlain(inp))
        val magic = hello.optString("magic")
        if (magic != Sync.MAGIC) {
            // An older (or newer) Stock Book: tell it plainly instead of just hanging up.
            if (magic.startsWith("SB-SYNC-")) {
                Sync.writePlain(out, JSONObject().put("error", Sync.UPDATE_BOTH).toString())
            }
            return
        }
        if (System.currentTimeMillis() < synchronized(guard) { guard.lockedUntil }) {
            Sync.writePlain(out, JSONObject().put("error", "too many wrong codes, try again in 10 minutes").toString())
            return
        }
        val pair = Sync.newKeyPair()
        val theirPub = Base64.getDecoder().decode(hello.optString("pub"))
        Sync.writePlain(
            out,
            JSONObject().put("pub", Base64.getEncoder().encodeToString(pair.public.encoded)).toString(),
        )
        val ch = Sync.Channel(inp, out, pair, theirPub, client = false)

        val code = onMain { host.settings.syncCode }
        val proof = JSONObject(ch.read(Sync.HANDSHAKE_BYTES, Sync.HANDSHAKE_TEXT)).optString("proof")
        if (code.isBlank() || !ch.proves("client", code, proof)) {
            delay(1_000) // slow down guessing
            synchronized(guard) {
                if (++guard.failures >= 5) {
                    guard.lockedUntil = System.currentTimeMillis() + 10 * 60_000L
                    guard.failures = 0
                }
            }
            ch.write(JSONObject().put("error", "wrong code").toString())
            return
        }
        synchronized(guard) { guard.failures = 0 }
        // Proved: the data exchange has its own, longer limits.
        deadline.cancel()
        s.soTimeout = Sync.DATA_TIMEOUT_MS
        ch.write(JSONObject().put("ok", true).put("proof", ch.proof("server", code)).toString())

        val req = JSONObject(ch.read())
        val received = host.wallClock()
        val phoneCode = onMain { host.phoneCodeFor(req.optString("device")) }
        onMain { if (req.has("wall")) clockSkewMs = Sync.skew(req.optLong("wall"), received, received) }
        // The other phone's changes arrive in pieces. Each is read into app records here, off the main thread; the
        // main thread only merges it. The tidy-up (clashing bill numbers, orphan bank lines) waits for the last one.
        var skipped = 0
        Sync.readChanges(ch) { piece ->
            val prepared = host.prepareChanges(piece)
            skipped += onMain { host.applyPiece(piece, false, prepared) }.skipped
        }
        val reply = onMain {
            host.finishMerge(skipped)
            host.changesSource(req.optLong("since", 0))
        }
        ch.write(JSONObject().put("ok", true).put("wall", host.wallClock()).put("phoneCode", phoneCode).toString())
        Sync.sendChanges(ch, reply)
    }

    /** Two-way sync with the main phone at [host]. The network part runs on [Dispatchers.IO]. */
    suspend fun syncWith(host: String, code: String): Sync.Outcome = syncVia(host, Sync.PORT, code)

    /** [syncWith] on another port (tests put a listener between the two phones). */
    suspend fun syncVia(host: String, port: Int, code: String): Sync.Outcome =
        withContext(Dispatchers.IO + com.stockbook.app.data.sync.SyncSession(shop.syncGeneration)) {
            val pin = code.trim()
            val device = onMain { ownDeviceId(host.trim()) }
            val fresh = onMain { shop.settings.lastSync == 0L && shop.isEmptyShop() }
            val (mine, since) = onMain {
                val s = shop.settings
                (if (fresh) ChangeSource.of(shop.noChanges()) else shop.changesSource(s.lastSync)) to s.peerClock
            }
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host.trim(), port), 5_000)
                sock.soTimeout = 120_000
                val out = DataOutputStream(sock.getOutputStream())
                val inp = DataInputStream(sock.getInputStream())
                val pair = Sync.newKeyPair()
                Sync.writePlain(
                    out,
                    JSONObject().put(
                        "magic",
                        Sync.MAGIC,
                    ).put("pub", Base64.getEncoder().encodeToString(pair.public.encoded)).toString(),
                )
                // A main phone on an older version hangs up without a word.
                val hello = runCatching { JSONObject(Sync.readPlain(inp)) }.getOrElse { error(Sync.UPDATE_BOTH) }
                hello.optString("error").takeIf { it.isNotBlank() }?.let { error(it) }
                val ch = Sync.Channel(inp, out, pair, Base64.getDecoder().decode(hello.optString("pub")), client = true)

                // Both sides show they know the pairing code before any shop data is sent.
                ch.write(JSONObject().put("proof", ch.proof("client", pin)).toString())
                val welcome = JSONObject(ch.read(Sync.HANDSHAKE_BYTES, Sync.HANDSHAKE_TEXT))
                welcome.optString("error").takeIf { it.isNotBlank() }?.let { error(it) }
                if (!ch.proves("server", pin, welcome.optString("proof"))) {
                    error("the other phone does not know the pairing code")
                }

                ch.write(
                    JSONObject().put("since", since).put("wall", shop.wallClock()).put("device", device).toString(),
                )
                val sent = Sync.sendChanges(ch, mine)
                val sentAt = shop.wallClock()
                val reply = JSONObject(ch.read())
                reply.optString("error").takeIf { it.isNotBlank() }?.let { error(it) }
                val skewMs = if (reply.has("wall")) Sync.skew(reply.optLong("wall"), sentAt, shop.wallClock()) else null
                // The main phone's changes arrive in pieces, each merged as it comes. If the connection breaks half way,
                // what arrived stays (every record is merged on its own) and the next sync starts from the same mark.
                var got = 0
                var skipped = 0
                val theirNow = runCatching {
                    Sync.readChanges(ch) { piece ->
                        val prepared = shop.prepareChanges(piece)
                        val merged = onMain { shop.applyPiece(piece, fresh, prepared) }
                        got += merged.changed
                        skipped += merged.skipped
                    }
                }.getOrElse { e ->
                    // A first sync cut short: this phone is no longer empty, so the next sync is an ordinary two-way one.
                    // Its own blank store must not go to the main phone then; it goes now, once the main phone's stores
                    // (sent first) are here. The rest of the tidy-up waits for a complete sync.
                    if (fresh && got > 0) withContext(NonCancellable) { onMain { shop.dropEmptyLocalStores() } }
                    throw e
                }
                onMain {
                    clockSkewMs = skewMs
                    keepPhoneCode(reply.optString("phoneCode"))
                    shop.finishMerge(skipped)
                    if (fresh) shop.dropEmptyLocalStores()
                    // Only what was packed at [mine.now] has been sent. A bill saved while the sync was on the wire is
                    // newer than that and must go in the next round, so the mark stays there (the records just received
                    // are offered back once and ignored by the main phone, which already has them).
                    shop.updateSettings { it.copy(lastSync = mine.now, peerClock = theirNow) }
                }
                Sync.Outcome(sent, got, skewMs, skipped)
            }
        }

    /**
     * Main thread: this phone's id for the main phone, made before the first sync with [peer] (a new pairing gets a
     * new id, so a phone restored from another phone's backup never shares its bill numbers). Refuses a sale prefix
     * that would make bill numbers with a phone code longer than 16 characters.
     */
    private fun ownDeviceId(peer: String): String {
        val s = shop.settings
        if (BillNumbers.tooLong(s.salePrefix, s.yearlyNumbers, withCode = true)) error(Sync.PREFIX_TOO_LONG)
        if (s.deviceId.isNotBlank() && s.syncPeer.trim() == peer) return s.deviceId
        val id = java.util.UUID.randomUUID().toString()
        shop.updateSettings { it.copy(deviceId = id) }
        return id
    }

    /** Main thread: keeps the bill-number code the main phone gave this phone (an older main phone sends none). */
    private fun keepPhoneCode(code: String) {
        if (code.isNotBlank() && code != shop.settings.phoneCode) shop.updateSettings { it.copy(phoneCode = code) }
    }

    /** Background auto-sync every minute while the app is open (other phones only). */
    private var auto: Job? = null

    /** Stops the automatic sync (another business is being opened). */
    fun stopAuto() {
        auto?.cancel()
        auto = null
    }

    fun startAuto() {
        if (auto?.isActive == true) return
        auto = scope.launch {
            while (isActive) {
                runCatching {
                    val s = onMain { shop.settings }
                    if (s.syncPeer.isNotBlank() && Sync.isValidCode(s.syncCode)) syncWith(s.syncPeer, s.syncCode)
                }.onSuccess { lastAutoError = null }
                    .onFailure { lastAutoError = it.message ?: "Automatic sync failed" }
                delay(60_000)
            }
        }
    }
}
