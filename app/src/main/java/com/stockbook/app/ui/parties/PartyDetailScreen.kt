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
import androidx.compose.ui.unit.sp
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

    fun reminderText() = vm.reminderText()

    Scaffold(
        topBar = {
            val sub = listOf(p.phone.ifBlank { p.type.label }, p.group).filter { it.isNotBlank() }.joinToString(" · ")
            BackBar(p.name, { nav.back() }, subtitle = sub) {
                IconButton(onClick = { statement() }) { Icon(Icons.Default.PictureAsPdf, t("Statement PDF")) }
                if (ui.canManage) {
                    IconButton(onClick = {
                        nav.navigate(Routes.partyEdit(p.id))
                    }) { Icon(Icons.Default.Edit, t("Edit")) }
                }
            }
        },
        containerColor = Surface2,
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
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
                        fontSize = 12.sp,
                    )
                    Text(
                        moneyAbs(balance),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            balance > 0.004 -> InGreen
                            balance < -0.004 -> OutRed
                            else -> Color.Unspecified
                        },
                    )
                    if (p.address.isNotBlank()) Text(p.address, fontSize = 13.sp, color = TextMuted)
                    if (p.gstin.isNotBlank()) Text("GSTIN: ${p.gstin}", fontSize = 13.sp, color = TextMuted)
                    fieldLines(ctx.container.shop.settings.fieldsOf(FieldKind.PARTY), p.fields).forEach {
                        Text(it, fontSize = 13.sp, color = TextMuted)
                    }
                    if (p.phone.isNotBlank()) {
                        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Tablets without a phone or SMS app have nothing to open these: do nothing instead of crashing.
                            AssistChip(onClick = {
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_DIAL, "tel:${p.phone}".toUri()))
                                }
                            }, label = {
                                Text(t("Call"))
                            }, leadingIcon = { Icon(Icons.Default.Call, null, Modifier.size(16.dp)) })
                            if (abs(balance) > 0.004) {
                                AssistChip(onClick = { openWhatsApp(ctx, p.phone, reminderText()) }, label = {
                                    Text(t("WhatsApp reminder"))
                                }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Chat, null, Modifier.size(16.dp)) })
                                AssistChip(onClick = {
                                    runCatching {
                                        ctx.startActivity(
                                            Intent(
                                                Intent.ACTION_SENDTO,
                                                "smsto:${p.phone}".toUri(),
                                            ).putExtra("sms_body", reminderText()),
                                        )
                                    }
                                }, label = {
                                    Text(t("SMS"))
                                }, leadingIcon = { Icon(Icons.Default.Sms, null, Modifier.size(16.dp)) })
                            }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ui.actions.forEach { t ->
                        OutlinedButton(
                            onClick = { nav.navigate(Routes.entryEdit(type = t.name, party = p.id)) },
                            Modifier.weight(1f),
                            contentPadding = PaddingValues(4.dp),
                        ) {
                            Text(t.label, color = typeColor(t), fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
            }
            if (ctx.container.policy().canCreate(oldBillType)) {
                item {
                    OutlinedButton(onClick = { addOldBill = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.History, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(t("Add old unpaid bill"))
                    }
                }
                item { OldBillImportWorkflow(p) }
            }
            val overdue = ui.overdue
            if (overdue.isNotEmpty()) {
                item {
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
                                fontSize = 13.sp,
                                color = TextMuted,
                                modifier = Modifier.clickable { nav.navigate(Routes.entryView(b.id)) },
                            )
                        }
                    }
                }
            }
            item {
                Text(t("Entries ({0})", list.size), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(4.dp))
            }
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
                    remainingDue = if (e.type.isOldDue) ui.outstanding[e.id] ?: 0.0 else null,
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
