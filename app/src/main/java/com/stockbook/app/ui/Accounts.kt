@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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

/** Trial balance, Profit & Loss, Balance Sheet and ledgers (double-entry, as on today). */
@Composable
fun AccountsScreen(nav: NavController) {
    val ctx = LocalContext.current
    val vm = viewModel { AccountsViewModel(ctx.container.shop) }
    val ui = vm.state
    val tab = ui.tab
    val tabs = listOf("Balance Sheet", "Profit & Loss", "Trial Balance", "Ledgers")

    Scaffold(topBar = {
        BackBar(t("Accounts"), { nav.back() }, subtitle = ui.businessName) {
            if (ui.canExport) {
                IconButton(onClick = {
                    openFile(ctx, "application/pdf") { reportPdf(ctx.container.shop, ctx, vm.report()!!) }
                }) { Icon(Icons.Default.PictureAsPdf, "PDF") }
                IconButton(onClick = {
                    shareFile(ctx, "text/csv") { reportCsv(ctx, vm.report()!!) }
                }) { Icon(Icons.Default.TableChart, "Excel") }
            }
        }
    }) { pad ->
        Column(Modifier.padding(pad)) {
            PrimaryScrollableTabRow(tab, edgePadding = 8.dp) {
                tabs.forEachIndexed { i, s ->
                    Tab(tab == i, { vm.onEvent(AccountsEvent.SelectTab(i)) }, text = { Text(t(s)) })
                }
            }
            val explanation = listOf(
                "What the shop owns and owes today",
                "Sales and other income minus costs and expenses",
                "A check that all account totals balance",
                "Every change in each account",
            )
            Text(t(explanation[tab]), color = TextMuted, fontSize = 13.sp, modifier = Modifier.padding(16.dp, 8.dp))
            if (tab == 0) {
                // On a phone the two sides are stacked; the PDF keeps the classic side-by-side layout.
                val bs = ui.sheet
                val w = listOf(2.6f, 1.6f)
                LazyColumn(Modifier.weight(1f)) {
                    item { ReportRow(listOf(t("Liabilities"), t("Amount")), w, 1, header = true) }
                    items(bs.liabilities) { (k, v) -> ReportRow(listOf(t(k), f2(v)), w, 1) }
                    item { ReportRow(listOf(t("Total"), f2(bs.totalLiabilities)), w, 1, header = true) }
                    item { Spacer(Modifier.height(12.dp)) }
                    item { ReportRow(listOf(t("Assets"), t("Amount")), w, 1, header = true) }
                    items(bs.assets) { (k, v) -> ReportRow(listOf(t(k), f2(v)), w, 1) }
                    item { ReportRow(listOf(t("Total"), f2(bs.totalAssets)), w, 1, header = true) }
                }
            } else if (tab < 3) {
                val r = remember(ui.trialBalance, ui.pnl, tab) { vm.report()!! }
                ReportRow(r.headers.map { t(it) }, r.weights, r.rightFrom, header = true)
                LazyColumn(Modifier.weight(1f)) { items(r.rows) { ReportRow(it, r.weights, r.rightFrom) } }
                r.footer?.let { ReportRow(it, r.weights, r.rightFrom, header = true) }
            }
            if (tab < 3) {
                if (tab == 0) {
                    val bs = ui.sheet
                    val ok = kotlin.math.abs(bs.totalAssets - bs.totalLiabilities) < 0.05
                    Text(
                        if (ok) {
                            t("Balance sheet tallies ✓")
                        } else {
                            t("Difference: {0}", f2(bs.totalAssets - bs.totalLiabilities))
                        },
                        color = if (ok) InGreen else OutRed,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(16.dp, 8.dp),
                    )
                }
                Text(
                    t("Stock is valued at average purchase cost. Figures are as on today, from the first entry."),
                    fontSize = 12.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(16.dp, 4.dp, 16.dp, 16.dp),
                )
            } else {
                LazyColumn {
                    items(ui.trialBalance, key = { it.ledger }) { b ->
                        ListItem(
                            headlineContent = { Text(b.ledger, fontWeight = FontWeight.Medium) },
                            supportingContent = { Text(t(b.group)) },
                            trailingContent = { Text(Books.drCr(b.amount), fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.clickable { vm.onEvent(AccountsEvent.OpenLedger(b.ledger)) },
                        )
                    }
                }
            }
        }
    }
    ui.ledger?.let { name ->
        val rows = ui.ledgerRows
        AlertDialog(
            onDismissRequest = { vm.onEvent(AccountsEvent.CloseLedger) },
            title = { Text(name) },
            text = {
                LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    items(rows) { (p, run) ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Row {
                                Text(
                                    if (p.date == 0L) t("Opening") else p.date.dateStr(),
                                    Modifier.weight(1f),
                                    fontSize = 12.sp,
                                    color = TextMuted,
                                )
                                Text(Books.drCr(p.amount), fontSize = 13.sp)
                            }
                            Row {
                                Text(
                                    listOf(p.type, p.no).filter {
                                        it.isNotBlank()
                                    }.joinToString(" "),
                                    Modifier.weight(1f),
                                    fontSize = 13.sp,
                                )
                                Text(Books.drCr(run), fontSize = 12.sp, color = TextMuted)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    openFile(ctx, "application/pdf") { reportPdf(ctx.container.shop, ctx, vm.ledgerReport()!!) }
                }) { Text(t("PDF")) }
            },
            dismissButton = { TextButton(onClick = { vm.onEvent(AccountsEvent.CloseLedger) }) { Text(t("Close")) } },
        )
    }
}
