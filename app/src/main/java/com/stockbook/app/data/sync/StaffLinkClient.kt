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

    private suspend fun <T> onMain(f: () -> T): T = checkedSyncMain(host, f)

    /**
     * Joins the shop at [address] with [invitation] ("id:code"): this phone's records are replaced by the shop's.
     * The copy arrives in pieces and is swapped in only when all of it is here.
     */
    suspend fun join(address: String, invitation: String, port: Int = StaffLinkServer.PORT) =
        withContext(Dispatchers.IO + SyncSession(host.syncGeneration)) {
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
    suspend fun syncNow(port: Int = StaffLinkServer.PORT): Int =
        withContext(Dispatchers.IO + SyncSession(host.syncGeneration)) {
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
