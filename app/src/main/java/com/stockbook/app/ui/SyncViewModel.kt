package com.stockbook.app.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.sync.SyncHost
import com.stockbook.app.util.Sync
import com.stockbook.app.util.dateTimeStr
import com.stockbook.app.util.t

/** What the sync screen shows. */
data class SyncUiState(
    /** This phone is the main phone (others connect to it). */
    val isMain: Boolean,
    /** This phone syncs with a main phone. */
    val isOther: Boolean,
    val host: String,
    val code: String,
    val busy: Boolean,
    val message: String,
    /** On the main phone: its Wi-Fi address and the pairing code to give the other phones. */
    val address: String?,
    val pairingCode: String,
    /** When this phone last synced, or "-". */
    val lastSync: String,
    /** How far apart the two phones' clocks are (minutes), when it is enough to matter; null otherwise. */
    val clockOffMinutes: Long?,
    /** Changes from the other phone ignored because they were dated too far ahead. */
    val skipped: Int,
) {
    val canSync: Boolean get() = !busy && !isMain && host.isNotBlank() && Sync.isValidCode(code)
}

sealed interface SyncEvent {
    data class HostChanged(val text: String) : SyncEvent

    data class CodeChanged(val text: String) : SyncEvent

    data object SyncNow : SyncEvent

    data object MakeMain : SyncEvent

    data object StopMain : SyncEvent

    data object Disconnect : SyncEvent
}

/** The network side of sync, so tests can stand in for it. */
interface SyncNetwork {
    fun syncWith(host: String, code: String): Sync.Outcome

    fun startServer()

    fun stopServer()

    fun startAuto()

    fun localIp(): String?

    fun newPairingCode(): String

    /** The other phone's clock minus ours, from the last sync, or null. */
    fun clockSkewMs(): Long?

    companion object {
        /** The real sync over the shop Wi-Fi. */
        fun real(shop: SyncHost) = object : SyncNetwork {
            override fun syncWith(host: String, code: String) = Sync.syncWith(shop, host, code)

            override fun startServer() = Sync.startServer(shop)

            override fun stopServer() = Sync.stopServer()

            override fun startAuto() = Sync.startAuto(shop)

            override fun localIp() = Sync.localIp()

            override fun newPairingCode() = Sync.newPairingCode()

            override fun clockSkewMs() = Sync.clockSkewMs
        }
    }
}

/**
 * Setting up same-Wi-Fi sync: make this phone the main phone, or connect to one and sync. The network work runs off
 * the main thread ([background]) and its result comes back on it ([onMain]).
 */
class SyncViewModel(
    private val shop: SyncHost,
    private val net: SyncNetwork = SyncNetwork.real(shop),
    private val background: (() -> Unit) -> Unit = { Thread(it).start() },
    private val onMain: (() -> Unit) -> Unit = { Handler(Looper.getMainLooper()).post(it) },
) : ViewModel() {
    private val start = shop.settings
    private var host by mutableStateOf(start.syncPeer)
    private var code by mutableStateOf(
        if (start.syncPeer.isNotBlank() && Sync.isValidCode(start.syncCode)) start.syncCode else "",
    )
    private var busy by mutableStateOf(false)
    private var message by mutableStateOf("")

    val state: SyncUiState
        get() {
            val s = shop.settings
            val isMain = s.syncCode.isNotBlank() && s.syncPeer.isBlank()
            return SyncUiState(
                isMain = isMain,
                isOther = s.syncPeer.isNotBlank(),
                host = host,
                code = code,
                busy = busy,
                message = message,
                address = if (isMain) net.localIp() else null,
                pairingCode = if (isMain) Sync.groupCode(s.syncCode) else "",
                lastSync = if (s.lastSync > 0) s.lastSync.dateTimeStr() else "-",
                clockOffMinutes = net.clockSkewMs()?.takeIf { kotlin.math.abs(it) > Sync.SKEW_WARN_MS }
                    ?.let { (kotlin.math.abs(it) + 30_000) / 60_000 },
                skipped = shop.skippedFuture,
            )
        }

    fun onEvent(e: SyncEvent) {
        when (e) {
            is SyncEvent.HostChanged -> host = e.text.trim()

            // Letters and digits; spaces, dashes and small letters are fine (they are tidied away).
            is SyncEvent.CodeChanged -> code = Sync.normaliseCode(e.text)

            SyncEvent.SyncNow -> syncNow(host, code)

            SyncEvent.MakeMain -> {
                val c = net.newPairingCode()
                shop.updateSettings { it.copy(syncCode = c, syncPeer = "", lastSync = 0, peerClock = 0) }
                net.startServer()
            }

            SyncEvent.StopMain -> {
                net.stopServer()
                shop.updateSettings { it.copy(syncCode = "", syncPeer = "") }
            }

            SyncEvent.Disconnect -> {
                shop.updateSettings { it.copy(syncCode = "", syncPeer = "") }
                host = ""
                code = ""
            }
        }
    }

    private fun syncNow(h: String, c: String) {
        busy = true
        message = t("Syncing…")
        background {
            val r = runCatching { net.syncWith(h, c) }
            onMain {
                busy = false
                r.onSuccess {
                    if (shop.settings.syncPeer != h || shop.settings.syncCode != c) {
                        shop.updateSettings { st -> st.copy(syncPeer = h, syncCode = c) }
                    }
                    net.startAuto()
                    message = t("Synced: sent {0}, received {1} changes", it.sent, it.received)
                }.onFailure {
                    message = t(
                        "Couldn't connect: {0}. Both phones must be on the same Wi-Fi and the main phone must have Stock Book open.",
                        it.message ?: "",
                    )
                }
            }
        }
    }
}
