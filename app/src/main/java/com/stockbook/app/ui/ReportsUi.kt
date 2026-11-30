@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import java.io.File

// Report list, one report on screen, and the table that scrolls sideways when a report is wide.

@Composable
fun ReportsScreen(nav: NavController) {
    val ctx = LocalContext.current
    val vm = viewModel { ReportsViewModel(ctx.container.shop) }
    Scaffold(topBar = {
        BackBar(t("Reports"), { nav.back() }, subtitle = t(vm.state.storeName))
    }, containerColor = Surface2) { pad ->
        LazyColumn(
            Modifier.padding(pad),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // How the business is going, before the detailed reports (backlog 14).
            item { TrendsCard(ctx.container.shop, monthly = true, showProfit = ctx.container.policy().canSeeCost) }
            item {
                InfoCard(Modifier.fillMaxWidth().clickable { nav.navigate(Routes.CA_EXPORT) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.Send, null, tint = Brand)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t("Send to CA / Tally / e-Invoice"), fontWeight = FontWeight.SemiBold)
                            Text(
                                t("TallyPrime XML, e-invoice JSON for the GST portal, Excel files"),
                                fontSize = 12.sp,
                                color = TextMuted,
                            )
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
                    }
                }
            }
            items(REPORT_KINDS, key = { it.key }) { k ->
                InfoCard(Modifier.fillMaxWidth().clickable { nav.navigate(Routes.report(k.key)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Assessment, null, tint = Brand)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t(k.title), fontWeight = FontWeight.SemiBold)
                            Text(t(k.description), fontSize = 12.sp, color = TextMuted)
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
                    }
                }
            }
        }
    }
}

@Composable
fun ReportScreen(nav: NavController, key: String) {
    val ctx = LocalContext.current
    val vm = viewModel(key = "report-$key") { ReportViewModel(ctx.container.shop, key, ctx.container.worker) }
    val ui = vm.state
    val kind = ui.kind
    val r = ui.report

    Scaffold(
        topBar = {
            BackBar(t(r?.title ?: kind.title), { nav.back() }, subtitle = r?.subtitle?.let(::tLine)) {
                // The file buttons wait until the report is built.
                if (r == null) return@BackBar
                IconButton(onClick = {
                    openFile(ctx, "application/pdf") { reportPdf(ctx.container.shop, ctx, r) }
                }) { Icon(Icons.Default.PictureAsPdf, "PDF") }
                MenuButton { close ->
                    DropdownMenuItem(
                        text = { Text(t("Share PDF")) },
                        leadingIcon = { Icon(Icons.Default.Share, null) },
                        onClick = {
                            close()
                            shareFile(ctx, "application/pdf") { reportPdf(ctx.container.shop, ctx, r) }
                        },
                    )
                    DropdownMenuItem(text = { Text(t("Share Excel (CSV)")) }, leadingIcon = {
                        Icon(Icons.Default.TableChart, null)
                    }, onClick = {
                        close()
                        shareFile(ctx, "text/csv") { reportCsv(ctx, r) }
                    })
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (kind.usesPeriod) {
                Spacer(Modifier.height(8.dp))
                PeriodBar(ui.period, ui.from, ui.to, { p, f, t -> vm.onEvent(ReportEvent.ChangePeriod(p, f, t)) })
                Spacer(Modifier.height(8.dp))
            }
            if (r == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Brand)
                }
                return@Column
            }
            // A new period is being added up: the last report stays until the new one is ready.
            if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Brand)
            ReportTable(r, Modifier.weight(1f)) {
                if (r.rows.isEmpty()) {
                    EmptyState(
                        Icons.Default.Assessment,
                        t("No data"),
                        if (kind.usesPeriod) t("Try another date range") else "",
                    )
                }
            }
        }
    }
}

@Composable
fun ReportRow(cells: List<String>, weights: List<Float>, rightFrom: Int, header: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().background(
            if (header) BrandSoft else Color.White,
        ).padding(horizontal = 8.dp, vertical = if (header) 10.dp else 8.dp),
    ) {
        cells.forEachIndexed { i, c ->
            val number = i >= rightFrom
            Text(
                c,
                Modifier.weight(weights[i]).padding(horizontal = 2.dp),
                fontSize = 12.sp,
                fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = if (number) TextAlign.End else TextAlign.Start,
                // Numbers never break across lines; text columns may use two lines.
                maxLines = if (number) 1 else 2,
                softWrap = !number,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (!header) HorizontalDivider(color = Surface2)
}

/**
 * A report table that fits the screen when it can and scrolls sideways when it has many columns
 * (about 110 dp per column), so numbers are never squeezed onto two lines.
 */
@Composable
fun ReportTable(r: Report, modifier: Modifier = Modifier, empty: @Composable () -> Unit = {}) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = (r.weights.sum() * 52).dp
        val width = if (wide > maxWidth) wide else maxWidth
        Column(Modifier.horizontalScroll(rememberScrollState()).width(width).fillMaxHeight()) {
            ReportRow(r.headers.map { t(it) }, r.weights, r.rightFrom, header = true)
            LazyColumn(Modifier.weight(1f)) {
                items(r.rows) { row -> ReportRow(row.map(::tLine), r.weights, r.rightFrom) }
            }
            r.footer?.let { row -> ReportRow(row.map(::tLine), r.weights, r.rightFrom, header = true) }
        }
        if (r.rows.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(top = 48.dp), contentAlignment = Alignment.TopCenter) {
                empty()
            }
        }
    }
}
