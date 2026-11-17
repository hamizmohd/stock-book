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
import androidx.navigation.NavController
import com.stockbook.app.data.Db
import com.stockbook.app.util.*

/** Trial balance, Profit & Loss, Balance Sheet and ledgers (double-entry, as on today). */
@Composable
fun AccountsScreen(nav: NavController) {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var ledger by remember { mutableStateOf<String?>(null) }
    // Books are rebuilt only when data changes (each bill change adds an activity-log row).
    val key = listOf(Db.audits.size, Db.entries.size, Db.parties.size, Db.items.size, Db.accounts.size)
    val tb = remember(key) { Books.trialBalance() }
    val pnlNow = remember(key) { Books.profitAndLoss() }
    val bsNow = remember(key) { Books.balanceSheet() }
    val tabs = listOf("Balance Sheet", "Profit & Loss", "Trial Balance", "Ledgers")

    fun report(): Report = when (tab) {
        0 -> bsNow.let { bs ->
            val n = maxOf(bs.liabilities.size, bs.assets.size)
            Report(
                "Balance Sheet",
                "As on " + System.currentTimeMillis().dateStr(),
                listOf("Liabilities", "Amount", "Assets", "Amount"),
                listOf(2.4f, 1.3f, 2.4f, 1.3f),
                1,
                (0 until n).map { i ->
                    listOf(
                        bs.liabilities.getOrNull(i)?.first ?: "",
                        bs.liabilities.getOrNull(i)?.second?.let(::f2) ?: "",
                        bs.assets.getOrNull(i)?.first ?: "",
                        bs.assets.getOrNull(i)?.second?.let(::f2) ?: "",
                    )
                },
                listOf("Total", f2(bs.totalLiabilities), "Total", f2(bs.totalAssets)),
            )
        }

        1 -> pnlNow.let { p ->
            val rows = mutableListOf(
                listOf("Sales", f2(p.sales)),
                listOf("Add: Closing stock", f2(p.closingStock)),
                listOf("Less: Opening stock", f2(p.openingStock)),
                listOf("Less: Purchases", f2(p.purchases)),
                listOf("Gross Profit", f2(p.grossProfit)),
            )
            p.incomes.forEach { rows += listOf("Add: ${it.first}", f2(it.second)) }
            p.expenses.forEach { rows += listOf("Less: ${it.first}", f2(it.second)) }
            Report(
                "Profit & Loss",
                "From the start till " + System.currentTimeMillis().dateStr(),
                listOf("Particulars", "Amount"),
                listOf(3f, 1.4f),
                1,
                rows,
                listOf(if (p.netProfit >= 0) "Net Profit" else "Net Loss", f2(kotlin.math.abs(p.netProfit))),
            )
        }

        else -> Report(
            "Trial Balance",
            "As on " + System.currentTimeMillis().dateStr(),
            listOf("Ledger", "Group", "Debit", "Credit"),
            listOf(2.4f, 1.8f, 1.3f, 1.3f),
            2,
            tb.map {
                listOf(
                    it.ledger,
                    it.group,
                    if (it.amount >
                        0
                    ) {
                        f2(it.amount)
                    } else {
                        ""
                    },
                    if (it.amount < 0) f2(-it.amount) else "",
                )
            },
            listOf(
                "Total",
                "",
                f2(
                    tb.filter {
                        it.amount > 0
                    }.sumOf { it.amount },
                ),
                f2(-tb.filter { it.amount < 0 }.sumOf { it.amount }),
            ),
        )
    }

    Scaffold(topBar = {
        BackBar(t("Accounts"), { nav.back() }, subtitle = Db.settings.businessName) {
            if (tab < 3) {
                IconButton(onClick = {
                    openFile(ctx, "application/pdf") { reportPdf(ctx, report()) }
                }) { Icon(Icons.Default.PictureAsPdf, "PDF") }
                IconButton(onClick = {
                    shareFile(ctx, "text/csv") { reportCsv(ctx, report()) }
                }) { Icon(Icons.Default.TableChart, "Excel") }
            }
        }
    }) { pad ->
        Column(Modifier.padding(pad)) {
            PrimaryScrollableTabRow(tab, edgePadding = 8.dp) {
                tabs.forEachIndexed { i, s -> Tab(tab == i, { tab = i }, text = { Text(t(s)) }) }
            }
            if (tab == 0) {
                // On a phone the two sides are stacked; the PDF keeps the classic side-by-side layout.
                val bs = bsNow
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
                val r = remember(key, tab) { report() }
                ReportRow(r.headers.map { t(it) }, r.weights, r.rightFrom, header = true)
                LazyColumn(Modifier.weight(1f)) { items(r.rows) { ReportRow(it, r.weights, r.rightFrom) } }
                r.footer?.let { ReportRow(it, r.weights, r.rightFrom, header = true) }
            }
            if (tab < 3) {
                if (tab == 0) {
                    val bs = bsNow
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
                    items(tb, key = { it.ledger }) { b ->
                        ListItem(
                            headlineContent = { Text(b.ledger, fontWeight = FontWeight.Medium) },
                            supportingContent = { Text(t(b.group)) },
                            trailingContent = { Text(Books.drCr(b.amount), fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.clickable { ledger = b.ledger },
                        )
                    }
                }
            }
        }
    }
    ledger?.let { name ->
        val (_, rows) = Books.ledger(name)
        AlertDialog(
            onDismissRequest = { ledger = null },
            title = { Text(name) },
            text = {
                LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    items(rows) { (p, run) ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Row {
                                Text(
                                    if (p.date ==
                                        0L
                                    ) {
                                        t("Opening")
                                    } else {
                                        p.date.dateStr()
                                    },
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
                    val r =
                        Report(
                            "Ledger: $name",
                            "As on " + System.currentTimeMillis().dateStr(),
                            listOf("Date", "Voucher", "Narration", "Debit", "Credit", "Balance"),
                            listOf(1.3f, 1.4f, 2.6f, 1.2f, 1.2f, 1.5f),
                            3,
                            rows.map { (p, run) ->
                                listOf(
                                    if (p.date ==
                                        0L
                                    ) {
                                        "Opening"
                                    } else {
                                        p.date.dateStr()
                                    },
                                    "${p.type} ${p.no}".trim(),
                                    p.narration,
                                    if (p.amount >
                                        0
                                    ) {
                                        f2(p.amount)
                                    } else {
                                        ""
                                    },
                                    if (p.amount < 0) f2(-p.amount) else "",
                                    Books.drCr(run),
                                )
                            },
                        )
                    openFile(ctx, "application/pdf") { reportPdf(ctx, r) }
                }) { Text(t("PDF")) }
            },
            dismissButton = { TextButton(onClick = { ledger = null }) { Text(t("Close")) } },
        )
    }
}
