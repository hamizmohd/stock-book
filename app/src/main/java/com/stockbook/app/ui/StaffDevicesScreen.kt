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
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.stockbook.app.container
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.sync.StaffInvite
import com.stockbook.app.data.sync.StaffWorkspace
import com.stockbook.app.util.Sync
import com.stockbook.app.util.qrBitmap
import kotlinx.coroutines.launch

@Composable
fun StaffDevicesScreen(nav: NavController) {
    val app = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val gate = rememberOwnerGate()
    var grants by remember { mutableStateOf(emptyList<StaffWorkspace.Grant>()) }
    var message by remember { mutableStateOf("") }
    var device by remember { mutableStateOf("") }
    var invitation by remember { mutableStateOf("") }
    var showManualCode by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Scaffold(topBar = { BackBar("Staff phones", { nav.back() }) }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StaffPhoneIntro()
            if (app.shop.settings.pin.isBlank()) {
                Text("Set an Owner PIN in Settings → App Lock before approving a staff phone.")
            }
            if (app.shop.staff.isEmpty()) {
                Text("Add a staff member in Staff & Roles before approving a phone.")
            }
            val address = Sync.localIp()
            Text("Address: ${address ?: "Connect to Wi-Fi"}")
            Field(device, { device = it }, "Staff phone name")
            app.shop.staff.forEach { staff ->
                Button(enabled = !busy && device.isNotBlank() && app.shop.settings.pin.isNotBlank(), onClick = {
                    gate.then {
                        scope.launch {
                            busy = true
                            runCatching {
                                app.staffConnection.start()
                                app.staffWorkspace.approve(staff.id, device)
                            }.onSuccess {
                                invitation = "${it.id}:${it.code}"
                                showManualCode = false
                                grants = app.staffWorkspace.list()
                                message = "Give this invitation only to ${staff.name}'s phone."
                            }.onFailure { message = it.message ?: "Could not approve device" }
                            busy = false
                        }
                    }
                }) { Text("Approve for ${staff.name}") }
            }
            if (invitation.isNotBlank()) {
                StaffInvitationCard(address, invitation, showManualCode) { showManualCode = !showManualCode }
            }
            Text(message)
            TextButton(onClick = {
                gate.then { grants = app.staffWorkspace.list() }
            }) { Text("Refresh approved devices") }
            grants.forEach { grant ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("${grant.deviceName} — ${grant.staff.name}")
                        Text(
                            "${grant.staff.role.label} · " +
                                if (AccessPolicy(grant.staff.role).canCreate(EntryType.SALE)) {
                                    "Stock and cash sales"
                                } else {
                                    "Stock viewing only"
                                },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = {
                        gate.then {
                            app.staffWorkspace.revoke(grant.id)
                            grants = app.staffWorkspace.list()
                            invitation = ""
                            message = "Device access revoked."
                        }
                    }) { Text("Revoke") }
                }
            }
        }
    }
}

@Composable
private fun StaffPhoneIntro() {
    Text(
        "Approve a phone for stock viewing and cash sales in the selected store. Sales require a role that allows sales. Bank records, costs, reports and staff PINs are never sent.",
    )
    Text(
        "Keep this phone and StockBook open on the same Wi-Fi. Invitations expire in 5 minutes; access lasts up to 8 hours and ends when this app restarts. Changing or removing staff invalidates access.",
    )
}

@Composable
private fun StaffInvitationCard(address: String?, invitation: String, showManualCode: Boolean, toggleCode: () -> Unit) {
    InfoCard(Modifier.fillMaxWidth()) {
        Text("Scan on the staff phone", style = MaterialTheme.typography.titleMedium)
        Text("This invitation expires in 5 minutes. Keep both phones on the same Wi-Fi.")
        if (address != null) {
            val qr = remember(address, invitation) {
                qrBitmap(StaffInvite.encode(address, invitation)).asImageBitmap()
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                Image(qr, "Staff phone invitation QR code", Modifier.size(220.dp))
            }
        }
        TextButton(onClick = toggleCode) {
            Text(if (showManualCode) "Hide manual code" else "Show manual code")
        }
        if (showManualCode) SelectionContainer { Text(invitation) }
    }
}
