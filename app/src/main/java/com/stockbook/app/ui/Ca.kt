@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import android.content.Context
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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.util.*
import java.io.File

/** Files for the accountant: Tally import, e-invoice JSON, and Excel day book / GST registers. */
@Composable
fun CaExportScreen(nav: NavController) {
    val ctx = LocalContext.current
    val vm = viewModel { CaViewModel(ctx.container.shop) }
    val ui = vm.state
    val files = remember(vm) { CaFiles(ctx, vm) }

    Scaffold(topBar = {
        BackBar(t("Send to CA / Tally"), { nav.back() }, subtitle = ui.businessName)
    }, containerColor = Surface2) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = Space.Xxxl)) {
            item { CaPeriodHeader(vm) }
            item {
                ExportCard(
                    Icons.Default.Computer,
                    t("Reports for a computer"),
                    t(
                        "Every report for this period in one file. Your CA opens it in any web browser on a laptop (Chrome, Edge), even without internet. Nothing in it can be changed.",
                    ),
                    t("Export reports file"),
                ) { files.computer() }
            }
            item {
                ExportCard(
                    Icons.Default.AccountBalance,
                    t("TallyPrime import (XML)"),
                    t(
                        "Ledgers + vouchers for sales, purchases, returns, receipts, payments, expenses and cash/bank transfers, with GST. In Tally: Gateway → Import → Masters (file 1), then Import → Transactions (file 2).",
                    ),
                    t("Export for Tally"),
                ) {
                    files.tally()
                }
            }
            item {
                ExportCard(
                    Icons.Default.QrCode2,
                    t("e-Invoice JSON (GST portal)"),
                    t(
                        "B2B invoices and credit notes in the government e-invoice format. Upload on the e-invoice portal (bulk upload) or give to your CA / GST software to get the IRN. Needs GSTIN, pincode and HSN codes.",
                    ),
                    t("Export e-Invoice file"),
                ) { files.einvoice() }
            }
            if (ui.missing.isNotEmpty()) {
                item { MissingDetailsCard(ui.missing) { nav.navigate(Routes.BUSINESS) } }
            }
            item {
                ExportCard(
                    Icons.Default.LocalShipping,
                    t("e-Way Bill JSON"),
                    t(
                        "Sales above ₹50,000 with vehicle no. and distance, in the e-way bill portal's bulk upload format. Upload at ewaybillgst.gov.in → Generate Bulk to get the EWB numbers.",
                    ),
                    t("Export e-Way Bill file"),
                ) { files.eway() }
            }
            ui.composition?.let { c -> item { CompositionCard(c) } }
            item {
                ExportCard(
                    Icons.Default.TableChart,
                    t("Excel files (CSV)"),
                    t(
                        "Day book, GST sales register (GSTR-1), GST purchase register, HSN summary, Profit & Loss and party balances.",
                    ),
                    t("Export Excel files"),
                ) {
                    files.excel()
                }
            }
        }
    }
}

/** What the screen is for, then the period every file covers. */
@Composable
private fun CaPeriodHeader(vm: CaViewModel) {
    val ui = vm.state
    HowItWorks(
        "ca-export",
        "Choose the period, then make the file you need: reports for your CA, a Tally import, e-invoices or e-way bills.",
        "Files are made on this phone and go only where you share them.",
        modifier = Modifier.padding(Space.L, Space.S),
    )
    PeriodBar(ui.period, ui.from, ui.to, { p, f, t -> vm.onEvent(CaEvent.ChangePeriod(p, f, t)) })
    Text(
        ui.label,
        style = SbType.BodySmall,
        color = TextMuted,
        modifier = Modifier.padding(horizontal = Space.Xl, vertical = Space.Xs),
    )
}

@Composable
private fun ExportCard(icon: ImageVector, title: String, text: String, button: String, onClick: () -> Unit) {
    InfoCard(Modifier.padding(horizontal = Space.L, vertical = Space.Xs).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip(icon, Brand, size = 40)
            Spacer(Modifier.width(Space.M))
            Text(title, fontWeight = FontWeight.Bold, style = SbType.Body)
        }
        Spacer(Modifier.height(Space.Xs))
        Text(text, style = SbType.BodySmall, color = TextMuted)
        Spacer(Modifier.height(Space.S))
        Button(onClick = onClick) { Text(button) }
    }
}

/** The invoices that cannot be exported until their details are filled in (first 20). */
@Composable
private fun MissingDetailsCard(missing: List<String>, onOpenSettings: () -> Unit) {
    InfoCard(Modifier.padding(horizontal = Space.L, vertical = Space.Xs).fillMaxWidth()) {
        Text(t("These invoices need details first"), fontWeight = FontWeight.Bold, color = OutRed)
        missing.take(20).forEach { Text(it, style = SbType.BodySmall, color = TextMuted) }
        TextButton(onClick = onOpenSettings) { Text(t("Open Bill Settings")) }
    }
}

/** The composition-scheme tax for the period (CMP-08), split into CGST and SGST. */
@Composable
private fun CompositionCard(c: Composition.Summary) {
    InfoCard(Modifier.padding(horizontal = Space.L, vertical = Space.Xs).fillMaxWidth()) {
        Text(t("Composition scheme – CMP-08"), fontWeight = FontWeight.Bold, style = SbType.Body)
        Text(t("Pay this by the 18th after each quarter"), style = SbType.BodySmall, color = TextMuted)
        Spacer(Modifier.height(Space.Xs))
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

/** Makes each file for the accountant and shares it. Each is made off the main thread (a year of bills takes a
 * while), then shared; a failure shows a message. */
private class CaFiles(private val ctx: Context, private val vm: CaViewModel) {
    private val dir = File(ctx.cacheDir, "share").apply { mkdirs() }

    fun tally() = makeInBackground(ctx, {
        vm.tally()?.let { (masters, vouchers) ->
            listOf(
                File(dir, "1_Tally_Masters_${vm.stamp}.xml").apply { writeText(masters) },
                File(dir, "2_Tally_Vouchers_${vm.stamp}.xml").apply { writeText(vouchers) },
            )
        }
    }) { files ->
        if (files == null) {
            toast(ctx, t("No sales, purchases or payments in this period"))
        } else {
            shareFiles(ctx, files, "text/xml", t("Send Tally files"))
        }
    }

    fun einvoice() = makeInBackground(ctx, {
        val out = vm.einvoice()
        out to out.takeIf { it.count > 0 }?.let { File(dir, "eInvoice_${vm.stamp}.json").apply { writeText(it.json) } }
    }) { (out, f) ->
        vm.showMissing(out.missing)
        val bad = out.missing.size
        if (f == null) {
            toast(
                ctx,
                if (bad == 0) {
                    t("No B2B invoices (parties with GSTIN) in this period")
                } else {
                    t("Fill in the missing details shown below")
                },
            )
        } else {
            shareFile(ctx, f, "application/json", t("Send e-invoice file"))
            if (bad > 0) toast(ctx, t("{0} invoices exported, {1} need details", out.count, bad))
        }
    }

    fun eway() = makeInBackground(ctx, {
        val out = vm.eway()
        out to out.takeIf { it.count > 0 }?.let { File(dir, "eWayBill_${vm.stamp}.json").apply { writeText(it.json) } }
    }) { (out, f) ->
        vm.showMissing(out.missing)
        if (f == null) {
            toast(
                ctx,
                if (out.missing.isEmpty()) {
                    t("No sales above ₹50,000 in this period")
                } else {
                    t("Fill in the missing details shown below")
                },
            )
        } else {
            shareFile(ctx, f, "application/json", t("Send e-way bill file"))
        }
    }

    fun computer() = makeInBackground(ctx, {
        // In English, like the Excel files: the CA's computer may not have the shop's language set up.
        inEnglish {
            File(dir, "Reports_${vm.stamp}.html").apply { writeText(vm.computerReports(System.currentTimeMillis())) }
        }
    }) { f -> shareFile(ctx, f, "text/html", t("Send reports file")) }

    fun excel() = makeInBackground(ctx, { inEnglish { vm.excelReports().map { reportCsv(ctx, it) } } }) { files ->
        shareFiles(ctx, files, "text/csv", t("Send Excel files"))
    }
}
