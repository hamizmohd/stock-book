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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import com.stockbook.app.util.Period

@Composable
fun StockTab(nav: NavController, openSheet: (String) -> Unit, showEntries: () -> Unit, showItems: () -> Unit) {
    val vm = homeViewModel()
    var period by rememberSaveable { mutableStateOf(Period.TODAY) }
    var from by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var to by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }

    val range = period.range(from, to)
    // Worked out again only when data, store or period changes: with a year of bills, redoing these sums on
    // every redraw froze the phone.
    val d by remember(range.first, range.last) { derivedStateOf { vm.dashboard(range) } }
    val items = d.items
    val es = d.entries
    val stockValue = d.stockValue
    val saleValue = d.saleValue
    val inQty = d.inQty
    val outQty = d.outQty
    val sales = d.sales
    val purchase = d.purchase
    val profit = d.profit
    val low = d.low
    val recent = d.recent

    LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
        // ----- first-run checklist (owner only, hides itself when done) -----
        if (vm.isOwner && !vm.hideGettingStarted) {
            val steps = gettingStartedSteps(vm.setup(), nav, openSheet)
            if (steps.any { !it.done }) item { GettingStartedCard(steps, onHide = vm::hideGettingStarted) }
        }
        // ----- today -----
        item { TodayCard(nav) }
        // ----- one-tap actions -----
        if (vm.canCreateAny) item { QuickActions(nav, openSheet, showItems) }
        // ----- what needs the owner's attention -----
        item { AttentionCard(nav, low.size) }
        // ----- stock value -----
        if (vm.access.canSeeCost) {
            item {
                Row(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).fillMaxWidth().softCard()
                        .clickable { nav.navigate(Routes.report("stock")) }.padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(t("Stock value"), fontSize = 13.sp, color = TextMuted)
                        AmountText(money(stockValue), fontSize = 24.sp, color = Ink)
                        Text(
                            t(
                                "Selling value {0}",
                                money(saleValue),
                            ) + "  ·  " + tn(items.size, "{0} item", "{0} items"),
                            fontSize = 12.sp,
                            color = TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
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
        }
        // ----- period + stats -----
        item {
            SectionTitle(t("Activity"))
            PeriodBar(period, from, to, { p, f, t ->
                period = p
                from = f
                to = t
            })
            Spacer(Modifier.height(12.dp))
        }
        if (vm.access.canSeeCost) {
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatBox(t("Total Sales"), money(sales), Modifier.weight(1f), icon = Icons.Default.ShoppingCart)
                        StatBox(
                            t("Total Purchase"),
                            money(purchase),
                            Modifier.weight(1f),
                            icon = Icons.Default.LocalShipping,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatBox(
                            t("Profit"),
                            money(profit),
                            Modifier.weight(1f),
                            if (profit >= 0) InGreen else OutRed,
                            Icons.AutoMirrored.Filled.TrendingUp,
                        )
                        StatBox(t("Entries"), es.size.toString(), Modifier.weight(1f), icon = Icons.Default.Receipt)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatBox(t("Total Stock In"), inQty.q(), Modifier.weight(1f), InGreen, Icons.Default.SouthWest)
                        StatBox(t("Total Stock Out"), outQty.q(), Modifier.weight(1f), OutRed, Icons.Default.NorthEast)
                    }
                }
            }
        }
        item {
            SectionTitle(t("Recent Entries")) {
                TextButton(onClick = showEntries) {
                    Text(t("All entries"), color = Brand, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (recent.isEmpty()) {
            item {
                EmptyState(
                    Icons.Default.Receipt,
                    t("No entries yet"),
                    t("Your bills, payments and expenses will show here"),
                )
            }
        }
        items(recent, key = { "r" + it.id }) { e -> EntryRow(e) { nav.navigate(Routes.entryView(e.id)) } }
    }
}

@Composable
fun ItemRow(i: Item, stock: Double, trailingExtra: String? = null, onClick: () -> Unit) {
    val low = isLow(i, stock)
    Row(Modifier.listCard(onClick), verticalAlignment = Alignment.CenterVertically) {
        ItemThumb(i)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                i.name,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = listOfNotNull(
                LocalContext.current.container.shop.category(i.categoryId)?.name,
                i.location.ifBlank { null },
                if (i.salePrice > 0) t("Sale {0}", money(i.salePrice)) else null,
            ).joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    fontSize = 13.sp,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "${stock.q()} ${i.unit}",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = if (low) OutRed else Ink,
            )
            when {
                trailingExtra != null -> Text(trailingExtra, fontSize = 12.sp, color = TextMuted)
                low -> TagBadge(t("Low stock"), OutRed)
                i.hasSecUnit -> Text("${(stock * i.conversion).q()} ${i.secUnit}", fontSize = 12.sp, color = TextMuted)
            }
        }
    }
}
