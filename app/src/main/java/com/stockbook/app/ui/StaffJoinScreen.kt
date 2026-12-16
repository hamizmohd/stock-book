package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.stockbook.app.container
import com.stockbook.app.data.sync.StaffInvite
import com.stockbook.app.data.sync.StaffLinkServer
import com.stockbook.app.util.dateTimeStr
import com.stockbook.app.util.t
import kotlinx.coroutines.launch

/**
 * Staff phone: link this phone to the shop with the owner's invitation (docs/STAFF_PHONES.md). Afterwards the app is
 * the normal app for the staff member's role, opened with their own PIN.
 */
@Composable
fun StaffJoinScreen(onExit: () -> Unit) {
    SecureScreen()
    val app = LocalContext.current.container
    val shop = app.shop
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var invitation by remember { mutableStateOf("") }
    var showManual by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    fun join(host: String, code: String) {
        scope.launch {
            busy = true
            message = ""
            runCatching { app.staffLink.join(host, code) }
                .onSuccess {
                    // The shop's copy on this phone is encrypted from the start (T9).
                    app.secureStaffPhone()
                    app.staffLink.startAuto()
                    // The app now opens on the staff member's own PIN.
                    app.lock()
                }.onFailure { message = staffLinkMessage(it) }
            busy = false
        }
    }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { text ->
            runCatching { StaffInvite.decode(text) }
                .onSuccess { (host, code) ->
                    address = host
                    invitation = code
                    join(host, code)
                }.onFailure { message = staffLinkMessage(it) }
        }
    }
    val hasShopRecords = hasOwnShop(shop)
    Scaffold(topBar = { BackBar(t("Use this as a staff phone"), onExit) }) { pad ->
        Column(
            Modifier.padding(pad).padding(Space.L).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Space.M),
        ) {
            if (hasShopRecords) {
                // Linking replaces this phone's records with the shop's: never on a phone that has its own shop.
                Text(
                    t("This phone already has shop data. Use a freshly installed Stock Book as a staff phone."),
                )
                return@Column
            }
            InfoCard(Modifier.fillMaxWidth()) {
                Text(t("Link to your shop"), fontWeight = FontWeight.Bold, style = SbType.Title)
                Spacer(Modifier.height(Space.Xs))
                Text(
                    t("Ask the owner for a staff phone QR code (Staff & roles → Staff phones), then scan it."),
                    color = TextMuted,
                )
                Spacer(Modifier.height(Space.M))
                Button(onClick = {
                    scanner.launch(
                        ScanOptions().setPrompt(t("Scan the owner's staff QR code")).setBeepEnabled(true)
                            .setOrientationLocked(false),
                    )
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(t("Scan owner's QR code")) }
                TextButton(onClick = { showManual = !showManual }) {
                    Text(if (showManual) t("Hide manual entry") else t("Enter details manually"))
                }
                if (showManual) {
                    Field(address, { address = it }, t("Owner phone address"))
                    Spacer(Modifier.height(Space.S))
                    Field(invitation, { invitation = it }, t("Invitation"))
                    Spacer(Modifier.height(Space.S))
                    Button(
                        onClick = { join(address, invitation) },
                        enabled = !busy && address.isNotBlank() && invitation.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(t("Link this phone")) }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message.isNotBlank()) Text(message, color = OutRed)
        }
    }
}

/**
 * What to show for a staff-phone problem: the reason the app gave (in the app's language), or, for anything else
 * (no Wi-Fi, the owner phone switched off or out of the app), that the owner phone couldn't be reached.
 */
internal fun staffLinkMessage(e: Throwable): String {
    val known = mapOf(
        "Owner confirmation required" to t("Owner confirmation required"),
        "Enter a device name" to t("Enter a device name"),
        "Staff member no longer exists" to t("Staff member no longer exists"),
        "Choose a staff member" to t("Choose a staff member"),
        "Remove an old device first" to t("Remove an old device first"),
        StaffLinkServer.EXPIRED to t("This invitation has expired. Ask the owner for a new one."),
        StaffLinkServer.PORT_BUSY to
            t("Couldn't start the staff connection on this phone. Close and reopen Stock Book."),
        StaffLinkServer.NOT_LINKED to t("This phone is not linked to the shop. Ask the owner for a new invitation."),
        "This invitation was already used" to t("This invitation was already used"),
        "Too many wrong codes, try again in 10 minutes" to t("Too many wrong codes, try again in 10 minutes"),
        "Wrong code" to t("Wrong code"),
        "This phone is not linked to a shop" to t("This phone is not linked to a shop"),
        "Paste the owner's complete invitation" to t("Paste the owner's complete invitation"),
        "The owner phone could not be verified" to t("The owner phone could not be verified"),
        "Scan a StockBook staff invitation QR code" to t("Scan a StockBook staff invitation QR code"),
        "Invalid owner phone address" to t("Invalid owner phone address"),
        "Invalid staff invitation" to t("Invalid staff invitation"),
        com.stockbook.app.util.Sync.UPDATE_BOTH to
            t("The other phone has a different version of Stock Book. Update Stock Book on both phones."),
    )
    return known[e.message] ?: t("Couldn't reach the owner phone. Keep both phones on the shop Wi-Fi.")
}

/** This phone already has a shop of its own (records, full shop sync or linked staff phones): never link it. */
private fun hasOwnShop(shop: com.stockbook.app.data.ledger.ShopQueries): Boolean =
    shop.items.isNotEmpty() || shop.entries.isNotEmpty() || shop.parties.isNotEmpty() || shop.staff.isNotEmpty() ||
        shop.settings.syncPeer.isNotBlank() || shop.settings.linkedDevices.isNotEmpty()

/** Staff phone, Settings tab: which shop this phone is linked to, the last sync, and syncing now. */
@Composable
fun LinkedShopCard() {
    val app = LocalContext.current.container
    val link = app.shop.settings.staffLink ?: return
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    InfoCard(Modifier.fillMaxWidth()) {
        Text(
            t(
                "Linked to {0}",
                link.shopName.ifBlank {
                    t("the shop")
                },
            ),
            fontWeight = FontWeight.Bold, style = SbType.Title,
        )
        Text(
            if (link.lastOkAt > 0) t("Last synced {0}", link.lastOkAt.dateTimeStr()) else t("Not synced yet"),
            style = SbType.BodySmall,
            color = TextMuted,
        )
        val problem = message ?: app.staffLink.lastError?.let { staffLinkMessage(IllegalStateException(it)) }
        if (problem != null) Text(problem, style = SbType.BodySmall, color = OutRed)
        Spacer(Modifier.height(Space.S))
        OutlinedButton(onClick = {
            scope.launch {
                busy = true
                message = runCatching { app.staffLink.syncNow() }.exceptionOrNull()?.let(::staffLinkMessage)
                busy = false
            }
        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) t("Syncing…") else t("Sync now")) }
    }
}

/** Shown once on a staff phone the owner removed: its copy of the shop was wiped. */
@Composable
fun RemovedPhoneNotice() {
    val app = LocalContext.current.container
    var shown by remember { mutableStateOf(true) }
    if (!app.staffLink.removed || !shown) return
    AlertDialog(
        onDismissRequest = { shown = false },
        title = { Text(t("This phone was removed")) },
        text = { Text(t("The owner removed this phone from the shop, so the shop's data was wiped from it.")) },
        confirmButton = { TextButton(onClick = { shown = false }) { Text(t("OK")) } },
    )
}
