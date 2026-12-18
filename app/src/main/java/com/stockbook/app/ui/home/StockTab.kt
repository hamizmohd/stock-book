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
import androidx.compose.runtime.getValue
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
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.Batch
import com.stockbook.app.data.ledger.onShopSnapshot
import com.stockbook.app.util.*
import com.stockbook.app.util.Period

internal data class HomeData(
    val dashboard: Dashboard,
    val today: TodayFigures,
    val overdue: List<Pair<Entry, Double>>,
    val expiring: List<Pair<Item, Batch>>,
)

/** Home's last figures, and the data and view they are for. */
internal data class HomeCache(val revision: Int, val view: HomeView, val data: HomeData)

/** Whose Home it is, of which store, day and period: figures are only ever shown for the one they were made for. */
internal data class HomeView(val storeId: String, val userId: String, val range: LongRange, val todayStart: Long)

@Composable
@Suppress("LongMethod") // The home section order and local period state are kept together for Compose.
fun StockTab(nav: NavController, openSheet: (String) -> Unit, showEntries: () -> Unit, showItems: () -> Unit) {
    val vm = homeViewModel()
    val drive = LocalContext.current.container.cloud
    var period by rememberSaveable { mutableStateOf(Period.TODAY) }
    var from by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var to by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }

    val range = period.range(from, to)
    val todayStart = Period.TODAY.range().first
    val revision = vm.shop.dataRevision
    val view = HomeView(vm.shop.storeId, vm.access.userId, range, todayStart)
    val cached = vm.homeCache?.takeIf { it.view == view }
    // Coming back after a save shows the last figures until the new ones are ready, instead of an empty page.
    val home by produceState(cached, vm, revision, view) {
        if (cached?.revision == revision) {
            value = cached
            return@produceState
        }
        val loaded = onShopSnapshot { HomeData(vm.dashboard(range), vm.today(), vm.overdue(), vm.expiring(30)) }
        if (revision == vm.shop.dataRevision) value = HomeCache(revision, view, loaded).also { vm.homeCache = it }
    }
    val data = home?.data
    if (data == null) {
        LoadingPage()
        return
    }
    val d = data.dashboard
    val recent = d.recent
    val today = data.today
    val overdue = data.overdue
    val expiring = data.expiring
    val trends = remember(vm.shop) { TrendsState(vm.shop, monthly = false) }

    LazyColumn(contentPadding = PaddingValues(bottom = Space.Xxxl)) {
        // ----- "Ask StockBook…" (docs/ASSISTANT.md): opens the assistant, answers only what this role may see -----
        item(key = "ask", contentType = "ask") {
            com.stockbook.app.ui.assistant.AskBar { nav.navigate(Routes.ASSISTANT) }
        }
        // ----- first-run checklist (owner only, hides itself when done) -----
        if (vm.isOwner && !vm.hideGettingStarted) {
            val progress = vm.setup(driveOn = drive.account.isNotBlank())
            if (!progress.allDone) {
                item(key = "setup", contentType = "setup") {
                    GettingStarted(progress, nav, openSheet, onHide = vm::hideGettingStarted)
                }
            }
        }
        // ----- today -----
        item(key = "today", contentType = "today") { TodayCard(nav, today) }
        // ----- one-tap actions -----
        if (vm.canCreateAny) {
            item(key = "actions", contentType = "actions") {
                QuickActions(nav, openSheet, showItems)
            }
        }
        // ----- what needs the owner's attention -----
        item(key = "attention", contentType = "attention") { AttentionCard(nav, d.low.size, overdue, expiring) }
        // ----- stock value -----
        if (vm.access.canSeeCost) {
            item(key = "stock_value", contentType = "stock_value") {
                StockValueCard(d.stockValue, d.saleValue, d.items.size) { nav.navigate(Routes.report("stock")) }
            }
        }
        // ----- the last 7 days at a glance (backlog 14) -----
        if (vm.access.canSeeReports) {
            item(key = "trends", contentType = "trends") {
                TrendsCard(
                    vm.shop,
                    monthly = false,
                    showProfit = vm.access.canSeeCost,
                    state = trends,
                    modifier = Modifier.padding(start = Space.L, end = Space.L, top = Space.M),
                )
            }
        }
        // ----- period + stats -----
        item(key = "activity_header", contentType = "header") {
            SectionTitle(t("Activity"))
            PeriodBar(period, from, to, { p, f, t ->
                period = p
                from = f
                to = t
            })
            Spacer(Modifier.height(Space.M))
        }
        if (vm.access.canSeeCost) {
            // One compact card: sales, purchase and profit; the rest one tap away.
            item(key = "activity", contentType = "activity") {
                ActivitySummary(d.sales, d.purchase, d.profit, d.entries.size, d.inQty, d.outQty)
            }
        }
        item(key = "recent_header", contentType = "header") {
            SectionTitle(t("Recent entries")) {
                TextButton(onClick = showEntries) {
                    Text(t("All entries"), color = Brand, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (recent.isEmpty()) {
            item(key = "recent_empty", contentType = "empty") {
                EmptyState(
                    Icons.Default.Receipt,
                    t("No entries yet"),
                    t("Your bills, payments and expenses will show here"),
                )
            }
        }
        items(recent, key = { "r" + it.id }, contentType = { "entry" }) { e ->
            EntryRow(e) { nav.navigate(Routes.entryView(e.id)) }
        }
    }
}

/** The stock-value card; tap opens the stock report. */
@Composable
private fun StockValueCard(stockValue: Double, saleValue: Double, itemCount: Int, onOpen: () -> Unit) {
    Row(
        Modifier.padding(start = Space.L, end = Space.L, top = Space.M).fillMaxWidth().softCard(Corners.Panel)
            .clickable(onClick = onOpen).padding(Space.L),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(t("Stock value"), style = SbType.BodySmall, color = TextMuted)
            AmountText(money(stockValue), style = SbType.H1, color = Ink)
            Text(
                t(
                    "Selling value {0}",
                    money(saleValue),
                ) + "  ·  " + tn(itemCount, "{0} item", "{0} items"),
                style = SbType.Caption,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(Space.M))
        Box(Modifier.size(40.dp).background(BrandSoft, CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowForward,
                t("View report"),
                tint = Brand,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
fun ItemRow(i: Item, stock: Double, trailingExtra: String? = null, onClick: () -> Unit) {
    val shop = LocalContext.current.container.shop
    val fresh = neverStocked(i, shop)
    val low = !fresh && isLow(i, stock)
    Row(Modifier.listCard(onClick), verticalAlignment = Alignment.CenterVertically) {
        ItemThumb(i)
        Spacer(Modifier.width(Space.M))
        Column(Modifier.weight(1f)) {
            Text(
                i.name,
                fontWeight = FontWeight.SemiBold,
                style = SbType.Body,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // The price first: a long category name is the part to cut short.
            val sub = listOfNotNull(
                if (i.salePrice > 0) t("Sale {0}", money(i.salePrice)) else null,
                shop.category(i.categoryId)?.name,
                i.location.ifBlank { null },
            ).joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    style = SbType.BodySmall,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(Space.S))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "${stock.q()} ${i.unit}",
                fontWeight = FontWeight.Bold,
                style = SbType.Body,
                color = if (low) OutRed else Ink,
            )
            when {
                trailingExtra != null -> Text(trailingExtra, style = SbType.Caption, color = TextMuted)

                low -> TagBadge(t("Low stock"), OutRed)

                fresh -> TagBadge(t("No stock yet"), TextMuted)

                i.hasSecUnit -> Text(
                    "${(stock * i.conversion).q()} ${i.secUnit}",
                    style = SbType.Caption,
                    color = TextMuted,
                )
            }
        }
    }
}
