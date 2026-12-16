@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import com.stockbook.app.util.Period

internal fun gettingStartedSteps(
    progress: SetupProgress,
    nav: NavController,
    openSheet: (String) -> Unit,
    onLock: () -> Unit,
    onBackup: () -> Unit,
) = listOf(
    SetupStep(t("Add your shop details"), t("Name, address, GSTIN and UPI for your bills"), progress.shopDetails) {
        nav.navigate(Routes.BUSINESS)
    },
    SetupStep(t("Add your first item"), t("Or import your item list from Excel"), progress.item) {
        nav.navigate(Routes.itemEdit())
    },
    SetupStep(t("Add a customer or supplier"), t("To track who owes you and whom you owe"), progress.party) {
        nav.navigate(Routes.partyEdit())
    },
    SetupStep(t("Make your first bill"), t("Stock Out → Sale"), progress.sale) { openSheet("out") },
    SetupStep(t("Lock the app with a PIN"), t("So no one else can open your shop on this phone"), progress.lock) {
        onLock()
    },
    SetupStep(t("Keep a copy off this phone"), t("In case the phone is lost or broken"), progress.backup, onBackup),
)

/**
 * The checklist for the owner of a new shop, with what its last two steps open: setting the app's PIN, and the ways
 * to keep a copy off the phone (Google Drive first).
 */
@Composable
internal fun GettingStarted(
    progress: SetupProgress,
    nav: NavController,
    openSheet: (String) -> Unit,
    onHide: () -> Unit,
) {
    val gate = rememberOwnerGate()
    val backup = rememberBackupActions()
    var lockDialog by rememberSaveable { mutableStateOf(false) }
    var safeDialog by rememberSaveable { mutableStateOf(false) }
    if (lockDialog) PinSetupDialog { lockDialog = false }
    if (safeDialog) KeepShopSafeDialog(backup, gate, { nav.navigate(Routes.CLOUD_BACKUP) }) { safeDialog = false }
    GettingStartedCard(
        gettingStartedSteps(progress, nav, openSheet, onLock = { lockDialog = true }, onBackup = { safeDialog = true }),
        onHide,
    )
}

/** Short checklist for a new shop. Disappears once every step is done, or when the owner hides it. */
@Composable
internal fun GettingStartedCard(steps: List<SetupStep>, onHide: () -> Unit) {
    val done = steps.count { it.done }
    // Half done: shrinks to one line (tap to see the steps), so the home screen's numbers come first.
    var open by rememberSaveable { mutableStateOf(done * 2 < steps.size) }
    if (!open) {
        Row(
            Modifier.padding(start = Space.L, end = Space.L, top = Space.S).fillMaxWidth().clip(Corners.Panel)
                .background(BrandSoft).clickable { open = true }.padding(horizontal = Space.L, vertical = Space.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The count under the title: side by side they don't fit in Tamil or Malayalam with large text.
            Column(Modifier.weight(1f)) {
                Text(t("Get started"), fontWeight = FontWeight.Bold, color = Ink)
                Text(t("{0} of {1} done", done, steps.size), style = SbType.BodySmall, color = TextMuted)
            }
            Icon(Icons.Default.ExpandMore, null, tint = TextMuted)
            TextButton(onClick = onHide, modifier = Modifier.heightIn(min = 48.dp)) { Text(t("Hide")) }
        }
        return
    }
    Column(
        Modifier.padding(start = Space.L, end = Space.L, top = Space.S).fillMaxWidth().clip(Corners.Panel)
            .background(BrandSoft).padding(Space.L),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t("Get started"), fontWeight = FontWeight.Bold, style = SbType.Title, color = Ink)
                Text(t("{0} of {1} done", done, steps.size), style = SbType.BodySmall, color = TextMuted)
            }
            TextButton(onClick = onHide) { Text(t("Hide")) }
        }
        LinearProgressIndicator(
            progress = { done / steps.size.toFloat() },
            color = Brand,
            trackColor = Surface2,
            modifier = Modifier.fillMaxWidth().padding(vertical = Space.S).height(6.dp).clip(CircleShape),
        )
        steps.forEach { s ->
            Row(
                Modifier.fillMaxWidth().clip(
                    Corners.Small,
                ).clickable(enabled = !s.done, onClick = s.open).padding(vertical = Space.S),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (s.done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    null,
                    tint = if (s.done) InGreen else TextMuted,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(Space.M))
                Column(Modifier.weight(1f)) {
                    Text(
                        s.title,
                        fontWeight = FontWeight.Medium,
                        color = if (s.done) TextMuted else Ink,
                        textDecoration = if (s.done) TextDecoration.LineThrough else null,
                    )
                    if (!s.done) Text(s.hint, style = SbType.Caption, color = TextMuted)
                }
                if (!s.done) Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
            }
        }
    }
}
