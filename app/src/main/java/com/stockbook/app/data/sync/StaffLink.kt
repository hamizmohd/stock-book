package com.stockbook.app.data.sync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.stockbook.app.data.BillNumbers
import com.stockbook.app.data.LinkedDevice
import com.stockbook.app.data.Role
import com.stockbook.app.data.Staff
import com.stockbook.app.data.StaffLink
import com.stockbook.app.data.newId
import com.stockbook.app.util.Sync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** What linked staff phones need from the shop, on top of shop sync ([ShopData] provides it). Main thread. */
interface StaffLinkHost : SyncHost {
    /** The shop's staff members. */
    val staffMembers: List<Staff>

    /** The record [id] of [table] on this phone, or null. */
    fun recordOf(table: String, id: String): Any?

    /** The newest stamp this phone has for that record (edit or delete), or -1. */
    fun localStamp(table: String, id: String): Long

    /** Moves this phone's clock past [at]. */
    fun observeStamp(at: Long)

    /** Stamps the record as changed now and returns it as a change to send (a put, or a delete if missing). */
    fun restamp(table: String, id: String): JSONObject?

    /** Staff phone: replaces every record with [changes] from the owner phone, keeping this phone's settings. */
    fun replaceAllWith(changes: JSONObject)

    /** Staff phone: an empty copy of the shop to fill piece by piece off the main thread ([IncomingCopy]). */
    fun newCopy(): IncomingCopy

    /** Staff phone: replaces every record with the complete [copy], keeping this phone's settings. Main thread. */
    fun replaceAllWith(copy: IncomingCopy)

    /** Saves to storage now and throws if the write failed (the staff phone is told only after a safe save). */
    fun saveNow()
}

/**
 * Linked staff phones (docs/STAFF_PHONES.md), owner side: approving a phone with a short-lived invitation, the list
 * of linked phones, and the server staff phones sync with (port [PORT]). Every change a staff phone sends is checked
 * against its staff member's role ([StaffLinkRules]); what it gets back is filtered the same way.
 */
class StaffLinkServer(
    private val host: StaffLinkHost,
    /** The owner is signed in and has just confirmed it is them ("Confirm it's you"). */
    private val ownerAllowed: () -> Boolean,
    /** Uptime clock for invitation expiry (a changed date can't stretch an invitation). */
    private val uptime: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    /** [PORT]; tests use their own. */
    private val port: Int = PORT,
    /** The whole handshake must finish within this ([Sync.handshakeDeadline]); tests use a shorter one. */
    private val handshakeMs: Long = Sync.HANDSHAKE_TIMEOUT_MS.toLong(),
) {
    /** An invitation shown as a QR code: one staff member, one phone, [INVITE_MS] to use it. */
    class Invite(val id: String, val code: String, val staffId: String, val deviceName: String, val issuedAt: Long) {
        /** What the staff phone scans or types: "id:code". */
        val text: String get() = "$id:$code"
    }

    private val invites = ConcurrentHashMap<String, Invite>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: ServerSocket? = null
    private val slots = Semaphore(Sync.MAX_CONNECTIONS)

    /** Wrong codes in a row per Wi-Fi address; after 5 that address waits 10 minutes (as shop sync, [Sync.Guard]). */
    private val guards = ConcurrentHashMap<String, Sync.Guard>()

    val running: Boolean get() = server?.isClosed == false

    /** Linked phones (not removed), newest first. */
    val devices: List<LinkedDevice> get() = host.settings.linkedDevices.filter {
        it.linked
    }.sortedByDescending { it.linkedAt }

    /** Makes an invitation for [staffId]'s phone. Needs the owner (just confirmed) and an owner PIN. */
    fun approve(staffId: String, deviceName: String): Invite {
        check(ownerAllowed() && host.settings.pin.isNotEmpty()) { "Owner confirmation required" }
        val name = deviceName.trim()
        require(name.length in 1..60) { "Enter a device name" }
        val staff = host.staffMembers.firstOrNull { it.id == staffId } ?: error("Staff member no longer exists")
        require(staff.role != Role.OWNER) { "Choose a staff member" }
        require(devices.size < MAX_DEVICES) { "Remove an old device first" }
        val now = uptime()
        invites.values.removeAll { now - it.issuedAt > INVITE_MS }
        return Invite(newId(), Sync.newPairingCode() + Sync.newPairingCode(), staff.id, name, now)
            .also { invites[it.id] = it }
    }

    /** Removes a linked phone: it can't sync again and wipes its copy the next time it connects. */
    fun remove(deviceId: String, at: Long = host.wallClock()) {
        check(ownerAllowed()) { "Owner confirmation required" }
        host.updateSettings { s ->
            s.copy(
                linkedDevices = s.linkedDevices.map {
                    if (it.id == deviceId && it.linked) it.copy(removedAt = at) else it
                },
            )
        }
    }

    /**
     * Starts listening for staff phones (call off the main thread). A port just closed can stay busy for a moment
     * (on some phones until the old listener has finished), so binding is tried for up to two seconds; after that
     * this throws [PORT_BUSY] instead of failing silently, which would only show up later as "couldn't reach".
     */
    suspend fun start() = withContext(Dispatchers.IO) {
        if (running) return@withContext
        var bound: ServerSocket? = null
        repeat(BIND_ATTEMPTS) {
            if (bound == null) {
                bound = runCatching {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(port))
                    }
                }.getOrNull()
                if (bound == null) delay(BIND_WAIT_MS)
            }
        }
        val ss = checkNotNull(bound) { PORT_BUSY }
        server = ss
        scope.launch {
            while (!ss.isClosed) {
                val s = runCatching { ss.accept() }.getOrNull() ?: break
                if (slots.tryAcquire()) {
                    launch {
                        try {
                            s.use { runCatching { serve(it) } }
                        } finally {
                            slots.release()
                        }
                    }
                } else {
                    // Already serving the most phones at once.
                    runCatching { s.close() }
                }
            }
        }
    }

    fun stop() {
        val s = server
        server = null
        runCatching { s?.close() }
    }

    private suspend fun <T> onMain(f: () -> T): T = withTimeout(60_000) { withContext(Dispatchers.Main) { f() } }

    private suspend fun serve(s: Socket) {
        s.soTimeout = Sync.HANDSHAKE_TIMEOUT_MS
        val deadline = Sync.handshakeDeadline(scope, s, handshakeMs)
        val guard = Sync.guardFor(guards, s.inetAddress?.hostAddress ?: "?")
        val inp = DataInputStream(s.getInputStream())
        val out = DataOutputStream(s.getOutputStream())
        val hello = JSONObject(Sync.readPlain(inp))
        if (hello.optString("magic") != MAGIC) {
            Sync.writePlain(out, JSONObject().put("error", Sync.UPDATE_BOTH).toString())
            return
        }
        if (System.currentTimeMillis() < synchronized(guard) { guard.lockedUntil }) {
            Sync.writePlain(out, JSONObject().put("error", "Too many wrong codes, try again in 10 minutes").toString())
            return
        }
        val inviteId = hello.optString("join")
        val deviceId = hello.optString("device")
        // The code both sides must prove: the invitation's for a new phone, the device secret for a linked one.
        val code: String? = onMain {
            if (inviteId.isNotBlank()) {
                invites[inviteId]?.takeIf { uptime() - it.issuedAt in 0..INVITE_MS }?.code
            } else {
                host.settings.linkedDevices.firstOrNull { it.id == deviceId }?.secret
            }
        }
        if (code == null) {
            val why = if (inviteId.isNotBlank()) EXPIRED else NOT_LINKED
            Sync.writePlain(out, JSONObject().put("error", why).toString())
            return
        }
        val pair = Sync.newKeyPair()
        val mine = Base64.getEncoder().encodeToString(pair.public.encoded)
        Sync.writePlain(out, JSONObject().put("pub", mine).toString())
        val ch = Sync.Channel(inp, out, pair, Base64.getDecoder().decode(hello.optString("pub")), client = false)
        val proof = JSONObject(ch.read(Sync.HANDSHAKE_BYTES, Sync.HANDSHAKE_TEXT)).optString("proof")
        if (!ch.proves("client", code, proof)) {
            delay(1_000)
            synchronized(guard) {
                if (++guard.failures >= 5) {
                    guard.lockedUntil = System.currentTimeMillis() + 10 * 60_000L
                    guard.failures = 0
                }
            }
            ch.write(JSONObject().put("error", "Wrong code").toString())
            return
        }
        synchronized(guard) { guard.failures = 0 }
        deadline.cancel()
        s.soTimeout = Sync.DATA_TIMEOUT_MS
        ch.write(JSONObject().put("ok", true).put("proof", ch.proof("server", code)).toString())
        val head = JSONObject(ch.read())
        val reply = runCatching {
            if (inviteId.isNotBlank()) {
                // A new phone has nothing to send yet: whatever comes is left out.
                Sync.readChanges(ch) {}
                join(inviteId, code)
            } else {
                sync(deviceId, head, ch)
            }
        }.getOrElse { Reply(JSONObject().put("error", it.message ?: "Refused")) }
        ch.write(reply.head.toString())
        val changes = reply.changes
        if (changes != null && reply.staff != null) {
            val shown = StaffLinkRules.Outgoing(reply.staff)
            Sync.sendChanges(ch, changes, shown::put, shown::del)
        }
    }

    /** The answer to a staff phone: [head], then (unless it is refused or removed) [changes] as [staff] may see them. */
    private class Reply(val head: JSONObject, val changes: ChangeSource? = null, val staff: Staff? = null)

    /** A new phone proved the invitation: link it, and send its secret and its copy of the shop. */
    private suspend fun join(inviteId: String, code: String): Reply = onMain {
        val invite = invites.remove(inviteId)?.takeIf {
            it.code == code
        } ?: error("This invitation was already used")
        val staff = host.staffMembers.firstOrNull {
            it.id == invite.staffId
        } ?: error("Staff member no longer exists")
        val wall = host.wallClock()
        val s = host.settings
        // The staff phone numbers bills with the owner's prefix and its own code: refuse a prefix that would make
        // those numbers longer than GST allows, and say what to shorten.
        if (BillNumbers.tooLong(s.salePrefix, s.yearlyNumbers, withCode = true)) error(Sync.PREFIX_TOO_LONG)
        val device = LinkedDevice(
            id = newId(), staffId = staff.id, name = invite.deviceName, secret = newSecret(), role = staff.role,
            linkedAt = wall, lastSeen = wall,
            series = seriesCode(s) ?: error("This shop has no free phone codes left (34 phones)"),
        )
        host.updateSettings { it.copy(linkedDevices = it.linkedDevices + device) }
        host.saveNow()
        val head = JSONObject().put("ok", true).put("deviceId", device.id).put("secret", device.secret)
            .put("staffId", staff.id).put("series", device.series)
            .put("shop", StaffLinkRules.shopSettings(host.settings))
        Reply(head, host.changesSource(0), staff)
    }

    /**
     * A linked phone syncs: take what its role allows, undo the rest, and send what changed for it. Its changes
     * arrive in pieces, each checked and merged as it comes; they are read to the end even when nothing is taken, so
     * the phone always gets the answer.
     */
    private suspend fun sync(deviceId: String, head: JSONObject, ch: Sync.Channel): Reply {
        val (device, staff) = onMain {
            val device = host.settings.linkedDevices.firstOrNull { it.id == deviceId }
            device to device?.let { d -> host.staffMembers.firstOrNull { it.id == d.staffId } }
        }
        if (device == null) {
            Sync.readChanges(ch) {}
            return Reply(JSONObject().put("error", NOT_LINKED))
        }
        // Removed, or the staff member was deleted: the phone wipes its copy. Nothing it sends is taken.
        if (!device.linked || staff == null) {
            Sync.readChanges(ch) {}
            return Reply(JSONObject().put("removed", true))
        }
        val undo = JSONObject().put("now", 0).put("puts", JSONArray()).put("dels", JSONArray())
        var merged = false
        var skipped = 0
        Sync.readChanges(ch) { piece ->
            val prepared = host.prepareChanges(piece)
            onMain {
                // Edits no newer than this phone's copy change nothing here (including records the staff phone just
                // received and offers back): leave them out, so they aren't refused and bounced back for ever.
                val fresh = newerThanMine(piece)
                val checked = StaffLinkRules.incoming(fresh, staff) { t, id -> host.recordOf(t, id) }
                host.observeStamp(checked.newestRefused)
                val accepted = checked.accepted
                if (accepted.getJSONArray("puts").length() + accepted.getJSONArray("dels").length() > 0) {
                    skipped += host.applyPiece(accepted, false, prepared).skipped
                    merged = true
                }
                checked.refused.distinct().forEach { (t, id) ->
                    val c = host.restamp(t, id) ?: return@forEach
                    (if (c.has("v")) undo.getJSONArray("puts") else undo.getJSONArray("dels")).put(c)
                }
            }
        }
        return onMain {
            if (merged) host.finishMerge(skipped)
            // The phone's copy was made for another role (the staff member's role changed): send a whole new copy.
            val replace = head.optString("role") != staff.role.name
            val wall = host.wallClock()
            // A phone linked before bill numbers had a 16-character limit has a longer code ("RED"): it gets a
            // one-character one now. Its old bills keep their numbers.
            val series = device.series.takeIf { it.length <= 2 } ?: seriesCode(host.settings) ?: device.series
            host.updateSettings { s ->
                s.copy(
                    linkedDevices = s.linkedDevices.map {
                        if (it.id == device.id) it.copy(lastSeen = wall, role = staff.role, series = series) else it
                    },
                )
            }
            host.saveNow()
            val changes = host.changesSource(if (replace) 0 else head.optLong("since", 0)).plus(undo)
            val answer = JSONObject().put("ok", true).put("replace", replace).put("series", series)
                .put("shop", StaffLinkRules.shopSettings(host.settings))
            Reply(answer, changes, staff)
        }
    }

    private fun newerThanMine(o: JSONObject): JSONObject {
        fun keep(a: JSONArray?, id: (JSONObject) -> String): JSONArray {
            val out = JSONArray()
            a ?: return out
            for (i in 0 until a.length()) {
                val c = a.optJSONObject(i) ?: continue
                if (c.optLong("at") > host.localStamp(c.optString("t"), id(c))) out.put(c)
            }
            return out
        }
        return JSONObject().put("now", o.optLong("now"))
            .put("puts", keep(o.optJSONArray("puts")) { it.optJSONObject("v")?.optString("id") ?: "" })
            .put("dels", keep(o.optJSONArray("dels")) { it.optString("id") })
    }

    companion object {
        const val PORT = 47_652

        /**
         * Protocol version. 3: changes sent in pieces ([Sync.sendChanges]); 4: the owner phone may give a staff
         * phone a shorter bill-number code ([BillNumbers.PHONE_CODES]).
         */
        const val MAGIC = "SB-STAFF-4"
        const val INVITE_MS = 5 * 60_000L
        const val MAX_DEVICES = 20
        const val NOT_LINKED = "This phone is not linked to the shop. Ask the owner for a new invitation."
        const val EXPIRED = "This invitation has expired. Ask the owner for a new one."
        const val PORT_BUSY = "Couldn't start the staff connection on this phone. Close and reopen Stock Book."
        private const val BIND_ATTEMPTS = 20
        private const val BIND_WAIT_MS = 100L

        /**
         * The next free one-character code for a phone's bill numbers ([BillNumbers.PHONE_CODES]): never one a
         * phone ever linked (removed ones too) or a phone paired by full sync has, so old bill numbers never clash.
         * Null when all are used.
         */
        fun seriesCode(s: com.stockbook.app.data.Settings): String? =
            BillNumbers.nextPhoneCode(s.linkedDevices.map { it.series } + s.syncPhones.values)

        /** 30 characters from the pairing-code alphabet (about 150 bits); never shown on a screen. */
        fun newSecret(): String = Sync.newPairingCode() + Sync.newPairingCode() + Sync.newPairingCode()
    }
}

/**
 * Linked staff phones, staff side: joining a shop with the owner's invitation, then syncing with the owner phone
 * every minute while the app is open. A phone the owner removed wipes its copy of the shop.
 */
class StaffLinkClient(private val host: StaffLinkHost, private val onRemoved: () -> Unit = {}) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The last automatic sync's problem, or null while it works. */
    var lastError by mutableStateOf<String?>(null)
        private set

    /** Set once the owner removed this phone (its copy was wiped). */
    var removed by mutableStateOf(false)
        private set

    private suspend fun <T> onMain(f: () -> T): T = withTimeout(60_000) { withContext(Dispatchers.Main) { f() } }

    /**
     * Joins the shop at [address] with [invitation] ("id:code"): this phone's records are replaced by the shop's.
     * The copy arrives in pieces and is swapped in only when all of it is here.
     */
    suspend fun join(address: String, invitation: String, port: Int = StaffLinkServer.PORT) =
        withContext(Dispatchers.IO) {
            val parts = invitation.trim().split(':')
            require(parts.size == 2 && parts[1].length == 20) { "Paste the owner's complete invitation" }
            val nothing = ChangeSource.of(JSONObject())
            val owner = Owner(address, port, JSONObject().put("join", parts[0]), parts[1])
            exchange(owner, JSONObject(), nothing) { reply, ch ->
                val copy = onMain { host.newCopy() }
                val ownerNow = Sync.readChanges(ch) { copy.add(it) }
                onMain {
                    host.replaceAllWith(copy)
                    val wall = host.wallClock()
                    host.updateSettings { s ->
                        StaffLinkRules.withShopSettings(s, reply.getJSONObject("shop")).copy(
                            // This phone's own bill-number series, its own (staff) PIN only, no full shop sync.
                            deviceId = java.util.UUID.randomUUID().toString(), pin = "", syncPeer = "", syncCode = "",
                            lastSync = 0, peerClock = 0, autoBackup = false,
                            staffLink = StaffLink(
                                deviceId = reply.getString("deviceId"), secret = reply.getString("secret"),
                                staffId = reply.getString("staffId"), series = reply.optString("series"),
                                ownerAddress = address.trim(),
                                shopName = reply.getJSONObject("shop").optString("businessName"), linkedAt = wall,
                                since = ownerNow, lastOkAt = wall, sent = host.noChanges().optLong("now"),
                            ),
                        )
                    }
                    host.saveNow()
                }
            }
            removed = false
        }

    /** One two-way sync with the owner phone. Returns how many records changed here (-1: a whole new copy). */
    suspend fun syncNow(port: Int = StaffLinkServer.PORT): Int = withContext(Dispatchers.IO) {
        val (link, mine, role) = onMain {
            val link = host.settings.staffLink ?: error("This phone is not linked to a shop")
            // The role this phone's copy was made for: the owner sends a whole new copy when it has changed.
            val role = host.staffMembers.firstOrNull { it.id == link.staffId }?.role?.name ?: ""
            Triple(link, host.changesSource(link.sent), role)
        }
        val head = JSONObject().put("since", link.since).put("role", role)
        val owner = Owner(link.ownerAddress, port, JSONObject().put("device", link.deviceId), link.secret)
        exchange(owner, head, mine) { reply, ch ->
            if (reply.optBoolean("removed")) {
                onMain { wipe() }
                return@exchange 0
            }
            val shop = reply.getJSONObject("shop")
            if (reply.optBoolean("replace")) {
                // A whole new copy (this phone's role changed): kept aside until all of it is here.
                val copy = onMain { host.newCopy() }
                val ownerNow = Sync.readChanges(ch) { copy.add(it) }
                onMain {
                    host.replaceAllWith(copy)
                    synced(shop, ownerNow, mine.now, reply.optString("series"))
                    -1
                }
            } else {
                var n = 0
                var skipped = 0
                val ownerNow = Sync.readChanges(ch) { piece ->
                    val prepared = host.prepareChanges(piece)
                    val merged = onMain { host.applyPiece(piece, false, prepared) }
                    n += merged.changed
                    skipped += merged.skipped
                }
                onMain {
                    host.finishMerge(skipped)
                    synced(shop, ownerNow, mine.now, reply.optString("series"))
                    n
                }
            }
        }
    }

    /**
     * After a sync: the owner's shop settings, the marks for the next one and this phone's bill-number code (the
     * owner phone may have given it a shorter one). Saved before returning.
     */
    private fun synced(shop: JSONObject, ownerNow: Long, sentUpTo: Long, series: String = "") {
        host.updateSettings { s ->
            StaffLinkRules.withShopSettings(s, shop).copy(
                staffLink = s.staffLink?.copy(
                    since = ownerNow,
                    sent = sentUpTo,
                    lastOkAt = host.wallClock(),
                    series = series.ifBlank { s.staffLink?.series.orEmpty() },
                ),
            )
        }
        host.saveNow()
    }

    /** The owner removed this phone: forget the shop and the link. */
    private fun wipe() {
        host.replaceAllWith(JSONObject().put("puts", JSONArray()).put("dels", JSONArray()))
        host.updateSettings { com.stockbook.app.data.Settings(language = it.language, deviceId = it.deviceId) }
        host.saveNow()
        removed = true
        onRemoved()
    }

    private var auto: Job? = null

    /** Stops syncing with the owner phone (another business is being opened). */
    fun stopAuto() {
        auto?.cancel()
        auto = null
    }

    /** Syncs while the app is open and this phone is linked: every minute, and within seconds of a change here. */
    fun startAuto() {
        if (auto?.isActive == true) return
        auto = scope.launch {
            var last = 0L
            while (isActive) {
                val (linked, waiting) = runCatching {
                    onMain {
                        val link = host.settings.staffLink
                        (link != null) to (link != null && host.pendingCount(link.sent) > 0)
                    }
                }.getOrDefault(false to false)
                if (!linked) break
                val now = System.currentTimeMillis()
                // While the owner phone is out of reach, try once a minute rather than every few seconds.
                if ((waiting && lastError == null) || now - last >= 60_000) {
                    last = now
                    runCatching { syncNow() }
                        .onSuccess { lastError = null }
                        .onFailure { lastError = it.message ?: "Couldn't reach the owner phone" }
                }
                delay(10_000)
            }
        }
    }

    /** The owner phone at [address]:[port]; [hello] says who this phone is, and both sides prove [code]. */
    private class Owner(val address: String, val port: Int, val hello: JSONObject, val code: String)

    /**
     * One connection to [owner]: hello, both sides prove the code, send [head] and then [mine] in pieces, read the
     * owner's answer; [answer] reads the rest (the owner's changes in pieces) while the connection is open.
     */
    private suspend fun <T> exchange(
        owner: Owner,
        head: JSONObject,
        mine: ChangeSource,
        answer: suspend (reply: JSONObject, ch: Sync.Channel) -> T,
    ): T {
        val code = owner.code
        Socket().use { sock ->
            sock.connect(InetSocketAddress(owner.address.trim(), owner.port), 5_000)
            sock.soTimeout = 120_000
            val out = DataOutputStream(sock.getOutputStream())
            val inp = DataInputStream(sock.getInputStream())
            val pair = Sync.newKeyPair()
            Sync.writePlain(
                out,
                owner.hello.put("magic", StaffLinkServer.MAGIC)
                    .put("pub", Base64.getEncoder().encodeToString(pair.public.encoded)).toString(),
            )
            val first = runCatching { JSONObject(Sync.readPlain(inp)) }.getOrElse { error(Sync.UPDATE_BOTH) }
            first.optString("error").takeIf { it.isNotBlank() }?.let { error(it) }
            val ch = Sync.Channel(inp, out, pair, Base64.getDecoder().decode(first.optString("pub")), client = true)
            ch.write(JSONObject().put("proof", ch.proof("client", code)).toString())
            val welcome = JSONObject(ch.read(Sync.HANDSHAKE_BYTES, Sync.HANDSHAKE_TEXT))
            welcome.optString("error").takeIf { it.isNotBlank() }?.let { error(it) }
            check(ch.proves("server", code, welcome.optString("proof"))) { "The owner phone could not be verified" }
            ch.write(head.toString())
            Sync.sendChanges(ch, mine)
            val reply = JSONObject(ch.read())
            reply.optString("error").takeIf { it.isNotBlank() }?.let { error(it) }
            return answer(reply, ch)
        }
    }
}
