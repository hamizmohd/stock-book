@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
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
import kotlinx.coroutines.launch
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
                ReportLink(
                    Icons.AutoMirrored.Filled.Send,
                    "Send to CA / Tally / e-Invoice",
                    "TallyPrime XML, e-invoice JSON for the GST portal, Excel files",
                    Routes.CA_EXPORT,
                    nav,
                )
            }
            // The books live under Accounts; an owner looks for the balance sheet here first.
            if (ctx.container.shop.settings.showsFeature(ShopFeature.ACCOUNTING)) {
                item {
                    ReportLink(
                        Icons.AutoMirrored.Filled.MenuBook,
                        "Balance Sheet and Profit & Loss",
                        "Ledgers, trial balance, balance sheet",
                        Routes.ACCOUNTS,
                        nav,
                    )
                }
            }
            REPORT_GROUPS.forEach { group ->
                item(key = "group-$group") {
                    Text(
                        t(group),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = Ink,
                        modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
                    )
                }
                val shown = REPORT_KINDS.filter { it.group == group && it.shownFor(ctx.container.shop) }
                items(shown, key = { it.key }) { k -> ReportCard(k, nav) }
            }
        }
    }
}

/** A card above the reports that opens another screen: its icon, [title] and [hint] (English, translated here). */
@Composable
private fun ReportLink(icon: ImageVector, title: String, hint: String, route: String, nav: NavController) {
    val locked = !rememberIsPro() && com.stockbook.app.data.Pro.ofRoute(route) != null
    InfoCard(Modifier.fillMaxWidth().clickable { nav.navigate(route) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Brand)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t(title), fontWeight = FontWeight.SemiBold)
                Text(t(hint), fontSize = 12.sp, color = TextMuted)
            }
            if (locked) Icon(Icons.Default.Lock, t("Pro"), tint = TextMuted, modifier = Modifier.size(18.dp))
            Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
        }
    }
}

/** One report on the list: its own icon, title and what it shows; a lock on the Pro ones while there is no Pro. */
@Composable
private fun ReportCard(k: ReportKind, nav: NavController) {
    val locked = !rememberIsPro() && com.stockbook.app.data.Pro.ofReport(k.key) != null
    InfoCard(Modifier.fillMaxWidth().clickable { nav.navigate(Routes.report(k.key)) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip(reportIcon(k.key), Brand, size = 40)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t(k.title), fontWeight = FontWeight.SemiBold)
                Text(t(k.description), fontSize = 12.sp, color = TextMuted)
            }
            if (locked) Icon(Icons.Default.Lock, t("Pro"), tint = TextMuted, modifier = Modifier.size(18.dp))
            Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
        }
    }
}

/** Each report's icon, so the list reads at a glance. */
private fun reportIcon(key: String) = REPORT_ICONS[key] ?: Icons.Default.Receipt // the GST registers

private val REPORT_ICONS = mapOf(
    "stock" to Icons.Default.Inventory2,
    "low" to Icons.Default.Warning,
    "reorder" to Icons.Default.ShoppingCart,
    "serials" to Icons.Default.QrCode2,
    "flow" to Icons.Default.SwapVert,
    "expiry" to Icons.Default.EventBusy,
    "itemwise" to Icons.Default.ReceiptLong,
    "profit" to Icons.Default.TrendingUp,
    "daybook" to Icons.Default.MenuBook,
    "pnl" to Icons.Default.AccountBalanceWallet,
    "partywise" to Icons.Default.People,
    "balances" to Icons.Default.Balance,
    "groups" to Icons.Default.Groups,
    "overdue" to Icons.Default.Schedule,
    "expenses" to Icons.Default.MoneyOff,
    "cashbook" to Icons.Default.Payments,
    "tdstcs" to Icons.Default.Percent,
)

@Composable
fun ReportScreen(nav: NavController, key: String) {
    val ctx = LocalContext.current
    val vm = viewModel(key = "report-$key") { ReportViewModel(ctx.container.shop, key, ctx.container.worker) }
    val ui = vm.state
    val kind = ui.kind
    val r = ui.report
    var showReminders by remember { mutableStateOf(false) }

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
            if (key == "overdue" && r.rows.isNotEmpty() && ctx.container.policy().canSeeMoney) {
                Button(onClick = { showReminders = true }, Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    Text(t("Remind overdue parties"))
                }
            }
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
    if (showReminders) OverdueRemindersDialog { showReminders = false }
}

private val NUMBER_FIT = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 13.sp, stepSize = 0.5.sp)

@Composable
fun ReportRow(
    cells: List<String>,
    weights: List<Float>,
    rightFrom: Int,
    header: Boolean = false,
    strong: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().background(
            when {
                header -> BrandSoft
                strong -> CardGray
                else -> Surface2
            },
        ).padding(horizontal = 10.dp, vertical = if (header) 12.dp else 10.dp),
    ) {
        cells.forEachIndexed { i, c ->
            val number = i >= rightFrom
            Text(
                c,
                Modifier.weight(weights[i]).padding(horizontal = 2.dp),
                fontSize = 13.sp,
                color = Ink,
                fontWeight = if (header || strong) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = if (number) TextAlign.End else TextAlign.Start,
                // Numbers never break across lines; text columns may use two lines.
                maxLines = if (number) 1 else 2,
                softWrap = !number,
                overflow = TextOverflow.Ellipsis,
                // An amount wider than its column (a big shop's total, a narrow phone) is set smaller, never cut
                // to "2,43,874…".
                autoSize = if (number) NUMBER_FIT else null,
            )
        }
    }
    if (!header) HorizontalDivider(color = Hairline)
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
        val sideways = rememberScrollState()
        Column(Modifier.horizontalScroll(sideways).width(width).fillMaxHeight()) {
            ReportRow(r.headers.map { t(it) }, r.weights, r.rightFrom, header = true)
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(r.rows) { i, row ->
                    ReportRow(row.map(::tLine), r.weights, r.rightFrom, strong = i in r.strong)
                }
            }
            r.footer?.let { row -> ReportRow(row.map(::tLine), r.weights, r.rightFrom, header = true) }
        }
        if (r.rows.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(top = 48.dp), contentAlignment = Alignment.TopCenter) {
                empty()
            }
        }
        if (sideways.canScrollForward) MoreColumnsHint(sideways, Modifier.align(Alignment.TopEnd))
    }
}

/**
 * On a table wider than the screen: an arrow on the header's right edge, so the columns past it (a GST table's SGST
 * and Total) aren't missed. Tapping it scrolls there; it goes once the last column is in view.
 */
@Composable
private fun MoreColumnsHint(state: ScrollState, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    Box(
        modifier.height(44.dp).width(76.dp)
            .background(Brush.horizontalGradient(listOf(BrandSoft.copy(alpha = 0f), BrandSoft, BrandSoft))),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            // Kept off the screen's edge: some phones ignore touches right at it.
            Modifier.padding(end = 20.dp).size(28.dp).clip(CircleShape).background(Brand)
                .clickable(onClickLabel = t("Show more columns")) {
                    scope.launch { state.animateScrollTo(state.maxValue) }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.ChevronRight,
                t("More columns: swipe sideways"),
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
