package com.stockbook.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.data.Db
import com.stockbook.app.util.*

/** Set up same-Wi-Fi sync: this phone is the main phone, or it connects to the main phone. */
@Composable
fun SyncScreen(nav: NavController) {
    val ctx = LocalContext.current
    val s = Db.settings
    val isMain = s.syncCode.isNotBlank() && s.syncPeer.isBlank()
    val isOther = s.syncPeer.isNotBlank()
    var host by remember { mutableStateOf(s.syncPeer) }
    var code by remember { mutableStateOf(if (isOther && Sync.isValidCode(s.syncCode)) s.syncCode else "") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }

    fun syncNow(h: String, c: String) {
        busy = true
        msg = t("Syncing…")
        Thread {
            val r = runCatching { Sync.syncWith(Db, h, c) }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                busy = false
                r.onSuccess {
                    if (Db.settings.syncPeer != h || Db.settings.syncCode != c) {
                        Db.updateSettings { st -> st.copy(syncPeer = h, syncCode = c) }
                    }
                    Sync.startAuto(Db)
                    msg = t("Synced: sent {0}, received {1} changes", it.sent, it.received)
                }.onFailure {
                    msg =
                        t(
                            "Couldn't connect: {0}. Both phones must be on the same Wi-Fi and the main phone must have Stock Book open.",
                            it.message ?: "",
                        )
                }
            }
        }.start()
    }

    Scaffold(topBar = { BackBar(t("Sync shop phones"), { nav.back() }) }) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                t(
                    "Use Stock Book on 2 or more phones in the shop. Phones sync directly over the shop Wi-Fi – no internet or account needed. Bills made on any phone show on all of them.",
                ),
                fontSize = 13.sp,
                color = TextMuted,
            )
            InfoCard(Modifier.fillMaxWidth()) {
                Text(t(if (isMain) "This is the main phone" else "Main phone"), fontWeight = FontWeight.Bold)
                if (isMain) {
                    Text(
                        t("Address: {0}", Sync.localIp() ?: t("connect to Wi-Fi")),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        t("Pairing code: {0}", Sync.groupCode(s.syncCode)),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        t("Enter these on the other phones. Keep Stock Book open on this phone while others sync."),
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                    TextButton(onClick = {
                        Sync.stopServer()
                        Db.updateSettings { it.copy(syncCode = "", syncPeer = "") }
                    }) { Text(t("Stop syncing")) }
                } else {
                    Button(onClick = {
                        val c = Sync.newPairingCode()
                        Db.updateSettings { it.copy(syncCode = c, syncPeer = "", lastSync = 0, peerClock = 0) }
                        Sync.startServer(Db)
                    }, enabled = !isOther) { Text(t("Make this the main phone")) }
                }
            }
            InfoCard(Modifier.fillMaxWidth()) {
                Text(t("Connect to the main phone"), fontWeight = FontWeight.Bold)
                Field(host, { host = it.trim() }, t("Main phone address (e.g. 192.168.1.23)"))
                // Letters and digits; spaces, dashes and small letters are fine (they are tidied away).
                Field(code, { code = Sync.normaliseCode(it) }, t("Pairing code"))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { syncNow(host, code) },
                        enabled =
                        !busy && !isMain && host.isNotBlank() && Sync.isValidCode(code),
                    ) { Text(t("Sync now")) }
                    if (isOther) {
                        TextButton(onClick = {
                            Db.updateSettings { it.copy(syncCode = "", syncPeer = "") }
                            host = ""
                            code = ""
                        }) { Text(t("Disconnect")) }
                    }
                }
                if (isOther) {
                    Text(
                        t(
                            "Syncs every minute while the app is open. Last sync: {0}",
                            if (s.lastSync > 0) s.lastSync.dateTimeStr() else "-",
                        ),
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                }
            }
            Sync.clockSkewMs?.takeIf { kotlin.math.abs(it) > Sync.SKEW_WARN_MS }?.let { skew ->
                Text(
                    t(
                        "The two phones' clocks differ by about {0} minutes. Turn on automatic date and time on both phones; otherwise an older change can replace a newer one.",
                        (kotlin.math.abs(skew) + 30_000) / 60_000,
                    ),
                    fontSize = 13.sp,
                    color = OutRed,
                    fontWeight = FontWeight.Medium,
                )
            }
            Db.skippedFuture.takeIf { it > 0 }?.let { n ->
                Text(
                    tn(
                        n,
                        "{0} change from the other phone was ignored: it was dated more than two days ahead. Check the date and time on both phones.",
                        "{0} changes from the other phone were ignored: they were dated more than two days ahead. Check the date and time on both phones.",
                    ),
                    fontSize = 13.sp,
                    color = OutRed,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (msg.isNotBlank()) Text(msg, fontSize = 13.sp)
            Text(
                t(
                    "Works only inside the shop's Wi-Fi. To check the shop from home you still need a cloud service; this app keeps data on your phones only.",
                ),
                fontSize = 12.sp,
                color = TextMuted,
            )
        }
    }
}
