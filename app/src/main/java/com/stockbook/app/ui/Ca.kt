@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.Db
import com.stockbook.app.util.*
import java.io.File

/** Files for the accountant: Tally import, e-invoice JSON, and Excel day book / GST registers. */
@Composable
fun CaExportScreen(nav: NavController) {
    val ctx = LocalContext.current
    var period by remember { mutableStateOf(Period.MONTH) }
    var from by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var to by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var missing by remember { mutableStateOf<List<String>>(emptyList()) }
    val range = period.range(from, to)
    val label = period.describe(from, to)
    val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
    val stamp = label.replace(Regex("[^A-Za-z0-9]+"), "_")

    fun tallyNow() {
        val list = Db.entries.filter { it.date in range }
        val vs = TallyExport.vouchers(Db.queries, list)
        if (vs.isEmpty()) {
            toast(ctx, t("No sales, purchases or payments in this period"))
            return
        }
        val m = File(dir, "1_Tally_Masters_$stamp.xml").apply {
            writeText(TallyExport.mastersXml(TallyExport.ledgers(Db.queries, vs)))
        }
        val v = File(dir, "2_Tally_Vouchers_$stamp.xml").apply { writeText(TallyExport.vouchersXml(vs)) }
        shareFiles(ctx, listOf(m, v), "text/xml", "Send Tally files")
    }

    fun einvoiceNow() {
        val (arr, bad) = EInvoice.build(Db.queries, range)
        missing = bad.map { (e, p) -> "${e.numberStr}: add ${p.joinToString(", ")}" }
        if (arr.length() == 0) {
            toast(
                ctx,
                if (bad.isEmpty()) {
                    "No B2B invoices (parties with GSTIN) in this period"
                } else {
                    "Fill in the missing details shown below"
                },
            )
            return
        }
        val f = File(dir, "eInvoice_$stamp.json").apply { writeText(arr.toString(2)) }
        shareFile(ctx, f, "application/json", "Send e-invoice file")
        if (bad.isNotEmpty()) toast(ctx, t("{0} invoices exported, {1} need details", arr.length(), bad.size))
    }

    fun ewayNow() {
        val (obj, bad) = EWayBill.build(Db.queries, range)
        val n = obj.getJSONArray("billLists").length()
        missing = bad.map { (e, p) -> "${e.numberStr}: add ${p.joinToString(", ")}" }
        if (n == 0) {
            toast(
                ctx,
                if (bad.isEmpty()) {
                    t(
                        "No sales above ₹50,000 in this period",
                    )
                } else {
                    t("Fill in the missing details shown below")
                },
            )
            return
        }
        val f = File(dir, "eWayBill_$stamp.json").apply { writeText(obj.toString(2)) }
        shareFile(ctx, f, "application/json", "Send e-way bill file")
    }

    fun excelNow() {
        val files = listOf("daybook", "gstr1", "gstpurchase", "hsn", "pnl", "balances").map { k ->
            reportCsv(ctx, buildReport(Db.queries, k, range, label))
        }
        shareFiles(ctx, files, "text/csv", "Send Excel files")
    }

    // Any failure while making the files shows a message instead of closing the app.
    fun tally() = runSafely(ctx) { tallyNow() }
    fun einvoice() = runSafely(ctx) { einvoiceNow() }
    fun eway() = runSafely(ctx) { ewayNow() }
    fun excel() = runSafely(ctx) { excelNow() }

    Scaffold(topBar = {
        BackBar(t("Send to CA / Tally"), { nav.back() }, subtitle = Db.settings.businessName)
    }, containerColor = Color.White) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Spacer(Modifier.height(8.dp))
                PeriodBar(period, from, to, { p, f, t ->
                    period = p
                    from = f
                    to = t
                })
                Text(
                    label,
                    fontSize = 13.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
            }
            item {
                ExportCard(
                    Icons.Default.AccountBalance,
                    "TallyPrime import (XML)",
                    "Ledgers + vouchers for sales, purchases, returns, receipts, payments, expenses and cash/bank " +
                        "transfers, with GST. " +
                        "In Tally: Gateway → Import → Masters (file 1), then Import → Transactions (file 2).",
                    "Export for Tally",
                ) {
                    tally()
                }
            }
            item {
                ExportCard(
                    Icons.Default.QrCode2,
                    "e-Invoice JSON (GST portal)",
                    "B2B invoices and credit notes in the government e-invoice format. Upload on the e-invoice " +
                        "portal (bulk upload) or give to your CA / GST software to get the IRN. " +
                        "Needs GSTIN, pincode and HSN codes.",
                    "Export e-Invoice file",
                ) { einvoice() }
            }
            if (missing.isNotEmpty()) {
                item {
                    InfoCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
                        Text(t("These invoices need details first"), fontWeight = FontWeight.Bold, color = OutRed)
                        missing.take(20).forEach { Text(it, fontSize = 13.sp, color = TextMuted) }
                        TextButton(onClick = { nav.navigate(Routes.BUSINESS) }) { Text(t("Open Bill Settings")) }
                    }
                }
            }
            item {
                ExportCard(
                    Icons.Default.LocalShipping,
                    t("e-Way Bill JSON"),
                    t(
                        "Sales above ₹50,000 with vehicle no. and distance, in the e-way bill portal's bulk upload format. Upload at ewaybillgst.gov.in → Generate Bulk to get the EWB numbers.",
                    ),
                    t("Export e-Way Bill file"),
                ) { eway() }
            }
            if (Db.settings.composition) {
                item {
                    val c = Composition.summary(Db.queries, range)
                    InfoCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()) {
                        Text(t("Composition scheme – CMP-08"), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(t("Pay this by the 18th after each quarter"), fontSize = 13.sp, color = TextMuted)
                        Spacer(Modifier.height(6.dp))
                        Row {
                            Text(t("Outward turnover"), Modifier.weight(1f))
                            Text(money(c.turnover))
                        }
                        Row {
                            Text(t("Rate"), Modifier.weight(1f))
                            Text("${c.rate.q()}%")
                        }
                        Row {
                            Text("CGST", Modifier.weight(1f))
                            Text(money(c.tax / 2))
                        }
                        Row {
                            Text("SGST", Modifier.weight(1f))
                            Text(money(c.tax / 2))
                        }
                        Row {
                            Text(t("Total tax"), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            Text(money(c.tax), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            item {
                ExportCard(
                    Icons.Default.TableChart,
                    "Excel files (CSV)",
                    "Day book, GST sales register (GSTR-1), GST purchase register, HSN summary, Profit & Loss and party balances.",
                    "Export Excel files",
                ) {
                    excel()
                }
            }
        }
    }
}

@Composable
private fun ExportCard(icon: ImageVector, title: String, text: String, button: String, onClick: () -> Unit) {
    InfoCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip(icon, Brand, size = 40)
            Spacer(Modifier.width(12.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        Spacer(Modifier.height(6.dp))
        Text(text, fontSize = 13.sp, color = TextMuted)
        Spacer(Modifier.height(10.dp))
        Button(onClick = onClick, shape = CircleShape) { Text(button) }
    }
}
