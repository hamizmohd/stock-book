package com.stockbook.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.container
import com.stockbook.app.data.LinkedDevice
import com.stockbook.app.data.sync.StaffInvite
import com.stockbook.app.util.Sync
import com.stockbook.app.util.dateTimeStr
import com.stockbook.app.util.qrBitmap
import com.stockbook.app.util.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owner: link a staff member's own phone (docs/STAFF_PHONES.md). The phone stays linked until it is removed here,
 * and shows only what the staff member's role allows.
 */
@Composable
fun StaffDevicesScreen(nav: NavController) {
    val app = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val gate = rememberOwnerGate()
    var message by remember { mutableStateOf("") }
    var device by remember { mutableStateOf("") }
    var invitation by remember { mutableStateOf("") }
    var showManualCode by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<LinkedDevice?>(null) }
    val linked = app.shop.settings.linkedDevices.filter { it.linked }.sortedByDescending { it.linkedAt }
    val address = remember { Sync.localIp() }
    Scaffold(topBar = { BackBar(t("Staff phones"), { nav.back() }) }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(t("Link a staff member's own phone. It stays linked until you remove it."))
            Text(t("Their phone shows only what their role allows."))
            Text(t("Keep both phones on the same Wi-Fi to share changes."), fontSize = 13.sp, color = TextMuted)
            if (app.shop.settings.pin.isBlank()) {
                Text(t("Set an Owner PIN in Settings → App Lock before linking a staff phone."), color = OutRed)
            }
            if (app.shop.staff.isEmpty()) {
                Text(t("Add a staff member in Staff & Roles before linking a phone."), color = OutRed)
            }
            Text(t("This phone's address: {0}", address ?: t("Connect to Wi-Fi")))
            Field(device, { device = it }, t("Staff phone name"))
            app.shop.staff.forEach { staff ->
                Button(
                    enabled = !busy && device.isNotBlank() && app.shop.settings.pin.isNotBlank(),
                    onClick = {
                        gate.then {
                            scope.launch {
                                busy = true
                                runCatching {
                                    withContext(Dispatchers.IO) { app.staffLinks.start() }
                                    app.staffLinks.approve(staff.id, device)
                                }.onSuccess {
                                    invitation = it.text
                                    showManualCode = false
                                    message = t("Scan this on {0}'s phone within 5 minutes.", staff.name)
                                }.onFailure { message = t(it.message ?: "Could not make an invitation") }
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(t("Link a phone for {0}", staff.name)) }
            }
            if (invitation.isNotBlank()) {
                StaffInvitationCard(address, invitation, showManualCode) { showManualCode = !showManualCode }
            }
            if (message.isNotBlank()) Text(message, color = TextMuted)
            Text(t("Linked phones"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (linked.isEmpty()) Text(t("No phones linked yet"), color = TextMuted)
            linked.forEach { d ->
                val staff = app.shop.staff.firstOrNull { it.id == d.staffId }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${d.name} — ${staff?.name ?: t("removed staff")}", fontWeight = FontWeight.Medium)
                        Text(
                            listOfNotNull(
                                staff?.role?.label,
                                if (d.lastSeen > d.linkedAt) {
                                    t("Last synced {0}", d.lastSeen.dateTimeStr())
                                } else {
                                    t("Not synced yet")
                                },
                            ).joinToString(" · "),
                            fontSize = 12.sp,
                            color = TextMuted,
                        )
                    }
                    TextButton(onClick = { removing = d }) { Text(t("Remove")) }
                }
            }
        }
    }
    removing?.let { d ->
        ConfirmDialog(
            t("Remove this phone?"),
            t("It can't be used for the shop any more. The shop's data is wiped from it the next time it connects."),
            confirm = t("Remove"),
            onDismiss = { removing = null },
        ) {
            gate.then {
                runCatching { app.staffLinks.remove(d.id) }
                    .onSuccess { message = t("Phone removed.") }
                    .onFailure { message = t(it.message ?: "Could not remove the phone") }
            }
            removing = null
        }
    }
}

@Composable
private fun StaffInvitationCard(address: String?, invitation: String, showManualCode: Boolean, toggleCode: () -> Unit) {
    InfoCard(Modifier.fillMaxWidth()) {
        Text(t("Scan on the staff phone"), style = MaterialTheme.typography.titleMedium)
        Text(t("On the staff phone: Settings → Sync shop phones → Use this as a staff phone."), fontSize = 13.sp)
        if (address != null) {
            val qr = remember(address, invitation) {
                qrBitmap(StaffInvite.encode(address, invitation)).asImageBitmap()
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                Image(qr, t("Staff phone invitation QR code"), Modifier.size(220.dp))
            }
        }
        TextButton(onClick = toggleCode) {
            Text(if (showManualCode) t("Hide manual code") else t("Show manual code"))
        }
        if (showManualCode) SelectionContainer { Text(invitation) }
    }
}
