@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.stockbook.app.ui

import android.app.Activity
import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlin.math.abs

// One party's page: what they owe or are owed, their bills and payments, a statement PDF, and call / SMS /
// WhatsApp reminder buttons.

@Composable
fun PartyDetailScreen(nav: NavController, id: String) {
    val ctx = LocalContext.current
    val vm = viewModel(key = "party-$id") { PartyDetailViewModel(ctx.container.shop, ctx.container.policy, id) }
    val ui = vm.state ?: run {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val p = ui.party
    val balance = ui.balance
    val list = ui.entries
    var addOldBill by remember { mutableStateOf(false) }
    val oldBillType = if (p.type == PartyType.SUPPLIER) EntryType.OLD_PAYABLE else EntryType.OLD_RECEIVABLE

    fun statement() {
        val r = vm.statement() ?: return
        openFile(ctx, "application/pdf") { reportPdf(ctx.container.shop, ctx, r) }
    }

    Scaffold(
        topBar = {
            val sub = listOf(p.phone.ifBlank { p.type.label }, p.group).filter { it.isNotBlank() }.joinToString(" · ")
            BackBar(p.name, { nav.back() }, subtitle = sub) {
                if (!ctx.container.policy().hidesBalance(p)) {
                    IconButton(onClick = { statement() }) { Icon(Icons.Default.PictureAsPdf, t("Statement PDF")) }
                }
                if (ui.canManage) {
                    IconButton(onClick = {
                        nav.navigate(Routes.partyEdit(p.id))
                    }) { Icon(Icons.Default.Edit, t("Edit")) }
                }
            }
        },
        containerColor = Surface2,
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(vertical = Space.S)) {
            // The bill rows below bring their own 16 dp edge (listCard); the cards above them line up with it.
            fun LazyListScope.edge(content: @Composable () -> Unit) =
                item { Box(Modifier.padding(horizontal = Space.L, vertical = Space.Xs)) { content() } }
            edge { PartyBalanceCard(p, balance) { vm.reminderText() } }
            edge { PartyActions(ui.actions) { t -> nav.navigate(Routes.entryEdit(type = t.name, party = p.id)) } }
            if (ctx.container.policy().canCreate(oldBillType)) {
                edge {
                    OutlinedButton(onClick = { addOldBill = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.History, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(Space.S))
                        Text(t("Add old unpaid bill"))
                    }
                }
                edge { OldBillImportWorkflow(p) }
            }
            if (ui.overdue.isNotEmpty()) edge { OverdueCard(ui.overdue) { nav.navigate(Routes.entryView(it.id)) } }
            edge { Text(t("Entries ({0})", list.size), fontWeight = FontWeight.SemiBold) }
            if (list.isEmpty()) {
                item {
                    EmptyState(Icons.Default.Receipt, t("No entries yet"), t("Bills and payments with them show here"))
                }
            }
            items(list, key = {
                it.id
            }) { e ->
                EntryRow(
                    e,
                    showStore = ui.showStore,
                    showParty = false,
                    remainingDue = ui.outstanding[e.id] ?: 0.0,
                ) { nav.navigate(Routes.entryView(e.id)) }
            }
        }
    }
    if (addOldBill) {
        OldBillDialog(
            party = p,
            shop = ctx.container.shop,
            onDismiss = { addOldBill = false },
            onSave = { e -> ctx.container.entries.save(e) },
        )
    }
}

/** What the party owes or is owed, their address, GSTIN and own fields, and ways to reach them. */
@Composable
private fun PartyBalanceCard(p: Party, balance: Double, reminder: () -> String) {
    val ctx = LocalContext.current
    if (ctx.container.policy().hidesBalance(p)) {
        InfoCard(Modifier.fillMaxWidth()) {
            Text(t("Balance"), color = TextMuted, style = SbType.Caption)
            Text(t("Purchase amounts are hidden for your role."), style = SbType.Body, color = TextMuted)
        }
        return
    }
    InfoCard(Modifier.fillMaxWidth()) {
        Text(
            t(
                when {
                    balance > 0.004 -> "You will receive"
                    balance < -0.004 -> "You will pay"
                    else -> "Balance"
                },
            ),
            color = TextMuted,
            style = SbType.Caption,
        )
        Text(
            moneyAbs(balance),
            style = SbType.H1,
            fontWeight = FontWeight.Bold,
            color = when {
                balance > 0.004 -> InGreen
                balance < -0.004 -> OutRed
                else -> Color.Unspecified
            },
        )
        if (p.address.isNotBlank()) Text(p.address, style = SbType.BodySmall, color = TextMuted)
        if (p.gstin.isNotBlank()) Text("GSTIN: ${p.gstin}", style = SbType.BodySmall, color = TextMuted)
        fieldLines(ctx.container.shop.settings.fieldsOf(FieldKind.PARTY), p.fields).forEach {
            Text(it, style = SbType.BodySmall, color = TextMuted)
        }
        if (p.phone.isNotBlank()) ContactChips(p.phone, owes = abs(balance) > 0.004, reminder)
    }
}

/** Call, and (when money is due either way) a WhatsApp or SMS reminder. */
@Composable
private fun ContactChips(phone: String, owes: Boolean, reminder: () -> String) {
    val ctx = LocalContext.current
    FlowRow(Modifier.padding(top = Space.S), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        // Tablets without a phone or SMS app have nothing to open these: do nothing instead of crashing.
        AssistChip(onClick = {
            runCatching {
                ctx.startActivity(Intent(Intent.ACTION_DIAL, "tel:$phone".toUri()))
            }
        }, label = {
            Text(t("Call"))
        }, leadingIcon = { Icon(Icons.Default.Call, null, Modifier.size(16.dp)) })
        if (owes) {
            AssistChip(onClick = { openWhatsApp(ctx, phone, reminder()) }, label = {
                Text(t("WhatsApp reminder"))
            }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Chat, null, Modifier.size(16.dp)) })
            AssistChip(onClick = {
                runCatching {
                    ctx.startActivity(
                        Intent(
                            Intent.ACTION_SENDTO,
                            "smsto:$phone".toUri(),
                        ).putExtra("sms_body", reminder()),
                    )
                }
            }, label = {
                Text(t("SMS"))
            }, leadingIcon = { Icon(Icons.Default.Sms, null, Modifier.size(16.dp)) })
        }
    }
}

/** One button per kind of entry that can be made for this party. */
@Composable
private fun PartyActions(actions: List<EntryType>, onNew: (EntryType) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        actions.forEach { t ->
            OutlinedButton(
                onClick = { onNew(t) },
                Modifier.weight(1f),
                contentPadding = PaddingValues(Space.Xs),
            ) {
                Text(t.label, color = typeColor(t), style = SbType.BodySmall, maxLines = 1)
            }
        }
    }
}

/** The bills past their due date and what is left on each; tap one to open it. */
@Composable
private fun OverdueCard(overdue: List<Pair<Entry, Double>>, onOpen: (Entry) -> Unit) {
    InfoCard(Modifier.fillMaxWidth()) {
        Text(
            t(
                "Overdue: {0}",
                money(
                    overdue.sumOf {
                        it.second
                    },
                ),
            ),
            fontWeight = FontWeight.Bold,
            color = OutRed,
        )
        overdue.forEach { (b, o) ->
            Text(
                "${b.numberStr} · " + t("due {0}", b.dueDate.dateStr()) + " · ${money(o)}",
                style = SbType.BodySmall,
                color = TextMuted,
                modifier = Modifier.clickable { onOpen(b) },
            )
        }
    }
}
