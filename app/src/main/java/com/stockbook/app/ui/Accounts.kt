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
            if (ui.canExport && !ui.loading) {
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
            Text(
                t(explanation[tab]),
                color = TextMuted,
                style = SbType.BodySmall,
                modifier = Modifier.padding(Space.L, Space.S),
            )
            val books = ui.books
            if (books == null) {
                SkeletonRows(Modifier.weight(1f).padding(top = Space.L), count = 8, avatar = false)
            } else if (tab == 0) {
                BalanceSheetList(books.sheet, Modifier.weight(1f))
            } else if (tab < 3) {
                val r = remember(books, tab) { vm.report()!! }
                ReportRow(r.headers.map { t(it) }, r.weights, r.rightFrom, header = true)
                // Labels in the shown language, as on the Reports screens (numbers pass through unchanged).
                LazyColumn(Modifier.weight(1f)) { items(r.rows) { ReportRow(it.map(::tLine), r.weights, r.rightFrom) } }
                r.footer?.let { ReportRow(it.map(::tLine), r.weights, r.rightFrom, header = true) }
            }
            if (books != null && tab < 3) {
                if (tab == 0) BalanceTally(books.sheet)
                Text(
                    t("Stock is valued at average purchase cost. Figures are as on today, from the first entry."),
                    style = SbType.Caption,
                    color = TextMuted,
                    modifier = Modifier.padding(Space.L, Space.Xs, Space.L, Space.L),
                )
            } else if (books != null) {
                LedgerList(books.trialBalance) { vm.onEvent(AccountsEvent.OpenLedger(it)) }
            }
        }
    }
    ui.ledger?.let { name ->
        LedgerDialog(name, ui.ledgerRows, onClose = { vm.onEvent(AccountsEvent.CloseLedger) }) {
            openFile(ctx, "application/pdf") { reportPdf(ctx.container.shop, ctx, vm.ledgerReport()!!) }
        }
    }
}

/** Liabilities above assets, each with its total; on a phone the two sides are stacked. */
@Composable
private fun BalanceSheetList(bs: Books.Sheet, modifier: Modifier) {
    // The PDF keeps the classic side-by-side layout.
    val w = listOf(2.6f, 1.6f)
    LazyColumn(modifier) {
        item { ReportRow(listOf(t("Liabilities"), t("Amount")), w, 1, header = true) }
        items(bs.liabilities) { l -> ReportRow(listOf(t(l.first), f2(Books.shown(l))), w, 1) }
        item { ReportRow(listOf(t("Total"), f2(bs.totalLiabilities)), w, 1, header = true) }
        item { Spacer(Modifier.height(Space.M)) }
        item { ReportRow(listOf(t("Assets"), t("Amount")), w, 1, header = true) }
        items(bs.assets) { (k, v) -> ReportRow(listOf(t(k), f2(v)), w, 1) }
        item { ReportRow(listOf(t("Total"), f2(bs.totalAssets)), w, 1, header = true) }
    }
}

/** Whether assets and liabilities agree, or by how much they differ. */
@Composable
private fun BalanceTally(sheet: Books.Sheet) {
    val ok = kotlin.math.abs(sheet.totalAssets - sheet.totalLiabilities) < 0.05
    Text(
        if (ok) {
            t("Balance sheet tallies ✓")
        } else {
            t("Difference: {0}", f2(sheet.totalAssets - sheet.totalLiabilities))
        },
        color = if (ok) InGreen else OutRed,
        style = SbType.BodySmall,
        modifier = Modifier.padding(Space.L, Space.S),
    )
}

/** Every ledger with its balance; tap one to see its entries. */
@Composable
private fun LedgerList(balances: List<Books.Bal>, onOpen: (String) -> Unit) {
    LazyColumn {
        items(balances, key = { it.ledger }) { b ->
            ListRow(t(b.ledger), supporting = t(b.group), onClick = { onOpen(b.ledger) }) {
                Text(Books.drCr(b.amount), fontWeight = FontWeight.SemiBold, color = Ink)
            }
        }
    }
}

/** One ledger's entries with the running balance. */
@Composable
private fun LedgerDialog(
    name: String,
    rows: List<Pair<Books.Posting, Double>>,
    onClose: () -> Unit,
    onPdf: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t(name)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(rows) { (p, run) ->
                    Column(Modifier.padding(vertical = Space.Xs)) {
                        Row {
                            Text(
                                if (p.date == 0L) t("Opening") else p.date.dateStr(),
                                Modifier.weight(1f),
                                style = SbType.Caption,
                                color = TextMuted,
                            )
                            Text(Books.drCr(p.amount), style = SbType.BodySmall)
                        }
                        Row {
                            Text(
                                listOf(t(p.type), p.no).filter {
                                    it.isNotBlank()
                                }.joinToString(" "),
                                Modifier.weight(1f),
                                style = SbType.BodySmall,
                            )
                            Text(Books.drCr(run), style = SbType.Caption, color = TextMuted)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onPdf) { Text(t("PDF")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("Close")) } },
    )
}
