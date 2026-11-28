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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.container
import com.stockbook.app.util.*

/** Set up same-Wi-Fi sync: this phone is the main phone, or it connects to the main phone. */
@Composable
fun SyncScreen(nav: NavController) {
    val ctx = LocalContext.current
    val vm = viewModel { SyncViewModel(ctx.container.sync, SyncNetwork.real(ctx.container.syncService)) }
    val ui = vm.state

    Scaffold(topBar = { BackBar(t("Sync shop phones"), { nav.back() }) }) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                t(
                    "Full shop sync is for owner-controlled phones. It shares all shop records and trusts incoming changes.",
                ),
            )
            Button(onClick = { nav.navigate("staffWorkspace") }) { Text(t("Use this as a staff phone")) }
            Text(
                t(
                    "Use Stock Book on 2 or more phones in the shop. Phones sync directly over the shop Wi-Fi – no internet or account needed. Bills made on any phone show on all of them.",
                ),
                fontSize = 13.sp,
                color = TextMuted,
            )
            InfoCard(Modifier.fillMaxWidth()) {
                Text(t(if (ui.isMain) "This is the main phone" else "Main phone"), fontWeight = FontWeight.Bold)
                if (ui.isMain) {
                    Text(
                        t("Address: {0}", ui.address ?: t("connect to Wi-Fi")),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(t("Pairing code: {0}", ui.pairingCode), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        t("Enter these on the other phones. Keep Stock Book open on this phone while others sync."),
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                    TextButton(onClick = { vm.onEvent(SyncEvent.StopMain) }) { Text(t("Stop syncing")) }
                } else {
                    Button(
                        onClick = { vm.onEvent(SyncEvent.MakeMain) },
                        enabled = !ui.isOther,
                    ) { Text(t("Make this the main phone")) }
                }
            }
            InfoCard(Modifier.fillMaxWidth()) {
                Text(t("Connect to the main phone"), fontWeight = FontWeight.Bold)
                Field(ui.host, { vm.onEvent(SyncEvent.HostChanged(it)) }, t("Main phone address (e.g. 192.168.1.23)"))
                Field(ui.code, { vm.onEvent(SyncEvent.CodeChanged(it)) }, t("Pairing code"))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { vm.onEvent(SyncEvent.SyncNow) }, enabled = ui.canSync) { Text(t("Sync now")) }
                    if (ui.isOther) {
                        TextButton(onClick = { vm.onEvent(SyncEvent.Disconnect) }) { Text(t("Disconnect")) }
                    }
                }
                if (ui.isOther) {
                    Text(
                        t("Syncs every minute while the app is open. Last sync: {0}", ui.lastSync),
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                }
            }
            ui.clockOffMinutes?.let { minutes ->
                Text(
                    t(
                        "The two phones' clocks differ by about {0} minutes. Turn on automatic date and time on both phones; otherwise an older change can replace a newer one.",
                        minutes,
                    ),
                    fontSize = 13.sp,
                    color = OutRed,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (ui.isOther) {
                Text(t("Changes waiting to sync: {0}", ui.pending))
                ui.autoError?.let { Text(t("Automatic sync failed: {0}", it), color = OutRed) }
            }
            ui.skipped.takeIf { it > 0 }?.let { n ->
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
            if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (ui.message.isNotBlank()) Text(ui.message, fontSize = 13.sp)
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
