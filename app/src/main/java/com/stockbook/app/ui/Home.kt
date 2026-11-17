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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import com.stockbook.app.util.Period

fun isLow(i: Item, stock: Double) = if (i.lowStock > 0) stock <= i.lowStock else stock <= 0

val TYPE_HINTS = mapOf(
    EntryType.PURCHASE to "Stock bought from a supplier",
    EntryType.SALES_RETURN to "Customer returned goods to you",
    EntryType.STOCK_IN to "Add stock without a bill (production, adjustment)",
    EntryType.SALE to "Sell to a customer and make a bill",
    EntryType.PURCHASE_RETURN to "Return goods to your supplier",
    EntryType.STOCK_OUT to "Remove stock (damage, own use, adjustment)",
    EntryType.TRANSFER_OUT to "Move stock to another store / godown",
    EntryType.SALES_ORDER to "Order received from a customer (no stock change)",
    EntryType.PURCHASE_ORDER to "Order placed with a supplier (no stock change)",
    EntryType.QUOTATION to "Price estimate for a customer",
    EntryType.DELIVERY_CHALLAN to "Send goods now, make the bill later",
    EntryType.PAYMENT_IN to "Money received from a party",
    EntryType.PAYMENT_OUT to "Money paid to a party",
    EntryType.EXPENSE to "Shop expense: rent, salary, electricity…",
    EntryType.INCOME to "Money earned outside sales: commission, interest…",
    EntryType.CONTRA to "Deposit cash in bank, withdraw cash, move between accounts",
)

@Composable
fun HomeScreen(nav: NavController) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<String?>(null) }
    val tabs = listOf(
        Triple("Stock", Icons.Outlined.Inventory2, Icons.Default.Inventory2),
        Triple("Items", Icons.Outlined.Category, Icons.Default.Category),
        Triple("Parties", Icons.Outlined.People, Icons.Default.People),
        Triple("Entries", Icons.Outlined.Receipt, Icons.Default.Receipt),
        Triple("Settings", Icons.Outlined.Settings, Icons.Default.Settings),
    )
    Scaffold(
        topBar = {
            HomeBar(
                title = {
                    Column(Modifier.padding(start = 4.dp)) {
                        // One store: a friendly greeting. Several: the store switcher takes that line (the bar has room for two).
                        if (Db.stores.size > 1) {
                            StoreSwitcher { nav.navigate(Routes.STORES) }
                        } else {
                            Text(
                                greeting(),
                                fontSize = 13.sp,
                                color = TextMuted,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            Db.settings.businessName.ifBlank {
                                "Stock Book"
                            },
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 26.sp,
                            letterSpacing = (-0.6).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    if (Session.canSeeReports) {
                        IconButton(
                            onClick = { nav.navigate(Routes.REPORTS) },
                            modifier = Modifier.padding(end = 12.dp).size(46.dp).background(BrandSoft, CircleShape),
                        ) { Icon(Icons.Default.BarChart, t("Reports"), tint = Brand) }
                    }
                },
            )
        },
        bottomBar = {
            Column {
                HorizontalDivider(color = Hairline)
                NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                    tabs.forEachIndexed { i, (label, outlined, filled) ->
                        val sel = tab == i
                        NavigationBarItem(
                            selected = sel,
                            onClick = { tab = i },
                            icon = { Icon(if (sel) filled else outlined, null) },
                            // Long words (Tamil, Malayalam…) shrink instead of wrapping to two lines.
                            label = {
                                Text(
                                    t(label),
                                    fontSize = if (t(label).length >
                                        8
                                    ) {
                                        10.sp
                                    } else {
                                        12.sp
                                    },
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Brand,
                                selectedTextColor = Brand,
                                indicatorColor = BrandSoft,
                                unselectedIconColor = IconMuted,
                                unselectedTextColor = IconMuted,
                            ),
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            val fab: @Composable (String, ImageVector, () -> Unit) -> Unit = { text, icon, onClick ->
                ExtendedFloatingActionButton(
                    onClick = onClick,
                    icon = {
                        Icon(icon, null)
                    },
                    text = { Text(text, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
                    containerColor = Brand,
                    contentColor = Color.White,
                    shape = CircleShape,
                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 6.dp),
                )
            }
            when {
                tab == 1 && Session.canManageItems -> fab(t("Add Item"), Icons.Default.Add) {
                    nav.navigate(Routes.itemEdit())
                }

                tab == 2 && Session.canManageParties -> fab(t("Add Party"), Icons.Default.PersonAdd) {
                    nav.navigate(Routes.partyEdit())
                }

                tab == 3 && Session.role != Role.VIEWER -> fab(t("New Entry"), Icons.Default.Add) { sheet = "all" }

                else -> {}
            }
        },
        containerColor = Color.White,
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> StockTab(nav, openSheet = { sheet = it }, showEntries = { tab = 3 }, showItems = { tab = 1 })
                1 -> ItemsTab(nav)
                2 -> PartiesTab(nav)
                3 -> EntriesTab(nav)
                else -> SettingsTab(nav)
            }
        }
    }
    sheet?.let { mode ->
        EntryTypeSheet(mode, onDismiss = { sheet = null }) { t ->
            sheet = null
            nav.navigate(Routes.entryEdit(type = t.name))
        }
    }
}

@Composable
fun EntryTypeSheet(mode: String, onDismiss: () -> Unit, onPick: (EntryType) -> Unit) {
    val groups = listOf(
        "Stock In" to listOf(EntryType.PURCHASE, EntryType.SALES_RETURN, EntryType.STOCK_IN),
        "Stock Out" to
            listOf(
                EntryType.SALE,
                EntryType.DELIVERY_CHALLAN,
                EntryType.PURCHASE_RETURN,
                EntryType.STOCK_OUT,
                EntryType.TRANSFER_OUT,
            ),
        "Orders & Payments" to
            listOf(
                EntryType.SALES_ORDER,
                EntryType.PURCHASE_ORDER,
                EntryType.QUOTATION,
                EntryType.PAYMENT_IN,
                EntryType.PAYMENT_OUT,
            ),
        "Money" to listOf(EntryType.EXPENSE, EntryType.INCOME, EntryType.CONTRA),
    ).filter { (g, _) ->
        mode == "all" || (mode == "in" && g == "Stock In") || (mode == "out" && g == "Stock Out") ||
            (mode == "money" && g == "Money")
    }
        .map { (g, ts) -> g to ts.filter { Session.canCreate(it) } }.filter { it.second.isNotEmpty() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(40.dp, 4.dp).background(HandleGray, CircleShape))
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                t("What would you like to add?"),
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                letterSpacing = (-0.5).sp,
                color = Ink,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            groups.forEach { (g, types) ->
                Text(
                    t(g),
                    color = TextMuted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp),
                )
                types.forEach { t ->
                    if (t == EntryType.TRANSFER_OUT && Db.stores.size < 2) return@forEach
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(t) }.padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconChip(typeIcon(t), typeColor(t), size = 46)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (t ==
                                    EntryType.TRANSFER_OUT
                                ) {
                                    t("Transfer to Store")
                                } else {
                                    t.label
                                },
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                                color = Ink,
                            )
                            Text(t(TYPE_HINTS[t] ?: ""), fontSize = 13.sp, color = TextMuted)
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = IconMuted)
                    }
                }
            }
        }
    }
}

@Composable
fun StockTab(nav: NavController, openSheet: (String) -> Unit, showEntries: () -> Unit, showItems: () -> Unit) {
    var period by rememberSaveable { mutableStateOf(Period.TODAY) }
    var from by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var to by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }

    val range = period.range(from, to)
    // Worked out again only when data, store or period changes: with a year of bills, redoing these sums on
    // every redraw froze the phone.
    val d = remember(Db.revision, Db.storeId, range.first, range.last) { dashboard(range) }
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
        if (Session.isOwner && !Db.settings.hideGettingStarted) {
            val steps = gettingStartedSteps(nav, openSheet)
            if (steps.any { !it.done }) item { GettingStartedCard(steps) }
        }
        // ----- today -----
        item { TodayCard(nav) }
        // ----- one-tap actions -----
        if (Session.role != Role.VIEWER) item { QuickActions(nav, openSheet, showItems) }
        // ----- what needs the owner's attention -----
        item { AttentionCard(nav, low.size) }
        // ----- stock value -----
        if (Session.canSeeCost) {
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
        if (Session.canSeeCost) {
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
                            if (profit >=
                                0
                            ) {
                                InGreen
                            } else {
                                OutRed
                            },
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

/** Everything the Stock tab shows, added up in one go. */
private class Dashboard(
    val items: List<Item>,
    val entries: List<Entry>,
    val stockValue: Double,
    val saleValue: Double,
    val inQty: Double,
    val outQty: Double,
    val sales: Double,
    val purchase: Double,
    val profit: Double,
    val low: List<Item>,
    val recent: List<Entry>,
)

private fun dashboard(range: LongRange): Dashboard {
    val items = Db.storeItems()
    val stock = Db.stockMap()
    val avg = Db.avgCostMap()
    val all = Db.storeEntries()
    val es = all.filter { it.date in range }
    var inQty = 0.0
    var outQty = 0.0
    var sales = 0.0
    var purchase = 0.0
    es.forEach { e ->
        if (e.type.stockSign > 0) {
            inQty += e.totalQty
        } else if (e.type.stockSign < 0) {
            outQty += e.totalQty
        }
        when (e.type) {
            EntryType.SALE -> sales += e.billTotal
            EntryType.SALES_RETURN -> sales -= e.billTotal
            EntryType.PURCHASE -> purchase += e.billTotal
            EntryType.PURCHASE_RETURN -> purchase -= e.billTotal
            else -> {}
        }
    }
    // The 8 newest without sorting every bill.
    val recent = java.util.PriorityQueue<Entry>(9, compareBy { it.date }).also { q ->
        all.forEach {
            q.add(it)
            if (q.size >
                8
            ) {
                q.poll()
            }
        }
    }
        .sortedByDescending { it.date }
    return Dashboard(
        items, es,
        stockValue = items.sumOf { (stock[it.id] ?: 0.0) * (avg[it.id] ?: 0.0) },
        saleValue = items.sumOf {
            (
                stock[it.id]
                    ?: 0.0
                ) *
                it.salePrice
        },
        inQty = inQty, outQty = outQty, sales = sales, purchase = purchase, profit = Db.profit(es, avg),
        low = items.filter { isLow(it, stock[it.id] ?: 0.0) }, recent = recent,
    )
}

/**
 * The first thing the owner sees: today's sales and money, on an indigo "ledger page" (faint ruled lines and a
 * marigold margin rule, like the bahi-khata books shops have always used).
 */
@Composable
private fun TodayCard(nav: NavController) {
    val today = Period.TODAY.range()
    val figures = remember(Db.revision, Db.storeId, today.first) {
        val todays = Db.entries.filter { it.date in today }
        val storeToday = todays.filter { it.storeId == Db.storeId }
        doubleArrayOf(
            storeToday.filter { it.type == EntryType.SALE }.sumOf { it.billTotal } -
                storeToday.filter { it.type == EntryType.SALES_RETURN }.sumOf { it.billTotal },
            storeToday.count { it.type == EntryType.SALE }.toDouble(),
            todays.filter { it.type != EntryType.CONTRA && it.cashDelta > 0 }.sumOf { it.cashDelta },
            -todays.filter { it.type != EntryType.CONTRA && it.cashDelta < 0 }.sumOf { it.cashDelta },
            Db.accounts.filter { it.type == AccountType.CASH }.sumOf { Db.accountBalance(it) },
        )
    }
    val sales = figures[0]
    val bills = figures[1].toInt()
    val moneyIn = figures[2]
    val moneyOut = figures[3]
    val cash = figures[4]
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Brand, BrandDark)))
            .drawBehind {
                val rule = 26.dp.toPx()
                var y = rule
                while (y <
                    size.height
                ) {
                    drawLine(Color.White.copy(alpha = .05f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    y +=
                        rule
                }
                val margin = 14.dp.toPx()
                drawLine(Marigold.copy(alpha = .55f), Offset(margin, 0f), Offset(margin, size.height), 2.dp.toPx())
            }
            .clickable(enabled = Session.canSeeReports) { nav.navigate(Routes.report("daybook")) }
            .padding(start = 28.dp, end = 20.dp, top = 18.dp, bottom = 20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                t("Today") + "  ·  " + System.currentTimeMillis().dateStr().substringBeforeLast(" "),
                color = Color.White.copy(alpha = .78f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (Session.canSeeReports) {
                Row(
                    Modifier.background(
                        Color.White.copy(alpha = .14f),
                        CircleShape,
                    ).padding(start = 12.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Day book"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Icon(Icons.Default.ChevronRight, null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(t("Sales today"), color = Color.White.copy(alpha = .78f), fontSize = 13.sp)
        AmountText(money(sales), fontSize = 34.sp, color = Color.White, fontWeight = FontWeight.ExtraBold)
        Text(
            if (bills ==
                0
            ) {
                t("No bills yet today")
            } else {
                tn(bills, "{0} bill", "{0} bills")
            },
            color = Marigold,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (Session.canSeeMoney) {
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth().background(
                    Color.White.copy(alpha = .10f),
                    RoundedCornerShape(16.dp),
                ).padding(12.dp),
            ) {
                TodayFigure(t("Money in"), money(moneyIn), Color(0xFF8BF0C7), Modifier.weight(1f))
                TodayFigure(t("Money out"), money(moneyOut), Color(0xFFFFB4B4), Modifier.weight(1f))
                TodayFigure(t("Cash in hand"), money(cash), Color.White, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TodayFigure(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier.padding(horizontal = 4.dp)) {
        AmountText(label, color = Color.White.copy(alpha = .72f), fontSize = 12.sp, fontWeight = FontWeight.Normal)
        AmountText(value, fontSize = 15.sp, color = color)
    }
}

private class QuickAction(
    val label: String,
    val icon: ImageVector,
    val color: Color,
    val soft: Color,
    val onClick: () -> Unit,
)

/** Eight one-tap actions in a 4 × 2 grid: the things a shop does all day. */
@Composable
private fun QuickActions(nav: NavController, openSheet: (String) -> Unit, showItems: () -> Unit) {
    val ctx = LocalContext.current
    val scan = rememberScanner { code ->
        val m = Db.storeItems().firstOrNull { it.barcode == code }
        if (m != null) nav.navigate(Routes.itemDetail(m.id)) else toast(ctx, t("No item with barcode {0}", code))
    }
    fun bill(type: EntryType) = { nav.navigate(Routes.entryEdit(type.name)) }
    val actions = buildList {
        if (Session.canCreate(
                EntryType.SALE,
            )
        ) {
            add(QuickAction(t("Sale"), Icons.Default.PointOfSale, Brand, BrandSoft, bill(EntryType.SALE)))
        }
        if (Session.canCreate(
                EntryType.PURCHASE,
            )
        ) {
            add(
                QuickAction(t("Purchase"), Icons.Default.LocalShipping, InGreen, InGreenSoft, bill(EntryType.PURCHASE)),
            )
        }
        if (Session.canCreate(
                EntryType.PAYMENT_IN,
            )
        ) {
            add(QuickAction(t("Payment In"), Icons.Default.Payments, Teal, TealSoft, bill(EntryType.PAYMENT_IN)))
        }
        if (Session.canCreate(
                EntryType.EXPENSE,
            )
        ) {
            add(QuickAction(t("Expense"), Icons.Default.MoneyOff, OutRed, OutRedSoft, bill(EntryType.EXPENSE)))
        }
        if (Session.canManageItems) {
            add(
                QuickAction(t("Add Item"), Icons.Default.AddBox, Brand, BrandSoft) {
                    nav.navigate(Routes.itemEdit())
                },
            )
        }
        add(QuickAction(t("Scan"), Icons.Default.QrCodeScanner, Marigold, MarigoldSoft, scan))
        add(QuickAction(t("Stock"), Icons.Default.Inventory2, Brand, BrandSoft, showItems))
        add(QuickAction(t("More"), Icons.Default.GridView, IconMuted, ChipGray) { openSheet("all") })
    }.take(8)
    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 16.dp)) {
        actions.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { a ->
                    Column(
                        Modifier.weight(
                            1f,
                        ).clip(RoundedCornerShape(16.dp)).clickable(onClick = a.onClick).padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(52.dp).background(a.soft, RoundedCornerShape(18.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(a.icon, null, tint = a.color, modifier = Modifier.size(26.dp))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            a.label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Ink,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 15.sp,
                        )
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private class Attention(val text: String, val color: Color, val icon: ImageVector, val onClick: () -> Unit)

/** Low stock, overdue dues and expiring batches in one place; says "All clear" when nothing needs doing. */
@Composable
private fun AttentionCard(nav: NavController, lowCount: Int) {
    val canSeeMoney = Session.canSeeMoney
    val overdue = remember(Db.revision, canSeeMoney) {
        val now = System.currentTimeMillis()
        if (canSeeMoney) {
            Db.parties.flatMap { p ->
                Db.outstandingBills(p).filter { (b, _) -> b.dueDate in 1 until now }
            }
        } else {
            emptyList()
        }
    }
    val expiring = remember(Db.revision, Db.storeId) { Db.expiringBatches(30) }
    val rows = buildList {
        if (lowCount >
            0
        ) {
            add(
                Attention(
                    tn(lowCount, "{0} item is low on stock", "{0} items are low on stock"),
                    OutRed,
                    Icons.Default.Inventory,
                ) {
                    nav.navigate(Routes.report("low"))
                },
            )
        }
        if (overdue.isNotEmpty()) {
            add(
                Attention(
                    tn(
                        overdue.size,
                        "{0} bill overdue · {1} to collect",
                        "{0} bills overdue · {1} to collect",
                        money(
                            overdue.sumOf {
                                it.second
                            },
                        ),
                    ),
                    Marigold,
                    Icons.Default.Schedule,
                ) { nav.navigate(Routes.report("overdue")) },
            )
        }
        if (expiring.isNotEmpty()) {
            add(
                Attention(
                    tn(expiring.size, "{0} batch expires within 30 days", "{0} batches expire within 30 days"),
                    OutRed,
                    Icons.Default.EventBusy,
                ) { nav.navigate(Routes.report("expiry")) },
            )
        }
    }
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).fillMaxWidth().softCard().padding(vertical = 6.dp),
    ) {
        Text(
            t("Needs attention"),
            fontWeight = FontWeight.Bold,
            color = Ink,
            modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp),
        )
        if (rows.isEmpty()) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.CheckCircle, null, tint = InGreen, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
                Text(t("All clear. Nothing needs you right now."), color = TextMuted)
            }
        }
        rows.forEach { r ->
            Row(
                Modifier.fillMaxWidth().clickable(onClick = r.onClick).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(36.dp).background(r.color.copy(alpha = .12f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(r.icon, null, tint = r.color, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Text(r.text, Modifier.weight(1f), color = Ink, fontWeight = FontWeight.Medium)
                Icon(Icons.Default.ChevronRight, null, tint = IconMuted)
            }
        }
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
                Db.category(i.categoryId)?.name,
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

@Composable
fun EntryRow(e: Entry, showStore: Boolean = false, onClick: () -> Unit) {
    val who = Db.party(e.partyId)?.name
        ?: (
            if (e.type ==
                EntryType.CONTRA
            ) {
                "${Db.account(e.accountId)?.name ?: ""} → ${Db.account(e.toAccountId)?.name ?: ""}"
            } else {
                null
            }
            )
        ?: e.category.ifBlank { null }
        ?: e.otherStoreId?.let {
            (if (e.type == EntryType.TRANSFER_OUT) "To " else "From ") +
                (Db.store(it)?.name ?: "store")
        }
        ?: if (e.type == EntryType.SALE) t("Cash Sale") else e.remark.ifBlank { e.type.label }
    Row(Modifier.listCard(onClick), verticalAlignment = Alignment.CenterVertically) {
        IconChip(typeIcon(e.type), typeColor(e.type), size = 44)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                who,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            TagBadge(e.type.label, typeColor(e.type))
            Text(
                e.numberStr + " · " + e.date.dateStr() +
                    (if (!e.type.noItems) " · " + tn(e.lines.size, "{0} item", "{0} items") else "") +
                    (if (showStore) " · ${Db.store(e.storeId)?.name ?: ""}" else ""),
                fontSize = 12.sp,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.widthIn(max = 140.dp), horizontalAlignment = Alignment.End) {
            AmountText(money(e.amount), fontSize = 16.sp, textAlign = TextAlign.End)
            if (!e.type.noItems) {
                Text(
                    t("Qty {0}", e.totalQty.q()),
                    fontSize = 12.sp,
                    color = typeColor(e.type),
                    fontWeight = FontWeight.Medium,
                )
            }
            if (e.due >
                0.004
            ) {
                Text(t("Due {0}", money(e.due)), fontSize = 12.sp, color = Amber, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private class SetupStep(val title: String, val hint: String, val done: Boolean, val open: () -> Unit)

private fun gettingStartedSteps(nav: NavController, openSheet: (String) -> Unit) = listOf(
    SetupStep(
        t("Add your shop details"),
        t("Name, address, GSTIN and UPI for your bills"),
        Db.settings.businessName.isNotBlank(),
    ) {
        nav.navigate(Routes.BUSINESS)
    },
    SetupStep(t("Add your first item"), t("Or import your item list from Excel"), Db.items.isNotEmpty()) {
        nav.navigate(Routes.itemEdit())
    },
    SetupStep(t("Add a customer or supplier"), t("To track who owes you and whom you owe"), Db.parties.isNotEmpty()) {
        nav.navigate(Routes.partyEdit())
    },
    SetupStep(
        t("Make your first bill"),
        t("Stock Out → Sale"),
        Db.entries.any {
            it.type == EntryType.SALE
        },
    ) { openSheet("out") },
)

/** Short checklist for a new shop. Disappears once every step is done, or when the owner hides it. */
@Composable
private fun GettingStartedCard(steps: List<SetupStep>) {
    val done = steps.count { it.done }
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(BrandSoft).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t("Get started"), fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
                Text(t("{0} of {1} done", done, steps.size), fontSize = 13.sp, color = TextMuted)
            }
            TextButton(onClick = { Db.updateSettings { it.copy(hideGettingStarted = true) } }) { Text(t("Hide")) }
        }
        LinearProgressIndicator(
            progress = { done / steps.size.toFloat() },
            color = Brand,
            trackColor = Color.White,
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).height(6.dp).clip(CircleShape),
        )
        steps.forEach { s ->
            Row(
                Modifier.fillMaxWidth().clip(
                    RoundedCornerShape(12.dp),
                ).clickable(enabled = !s.done, onClick = s.open).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (s.done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    null,
                    tint = if (s.done) InGreen else TextMuted,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        s.title,
                        fontWeight = FontWeight.Medium,
                        color = if (s.done) TextMuted else Ink,
                        textDecoration = if (s.done) TextDecoration.LineThrough else null,
                    )
                    if (!s.done) Text(s.hint, fontSize = 12.sp, color = TextMuted)
                }
                if (!s.done) Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
            }
        }
    }
}

/** "Good morning, Ravi" for the header; the owner's first name only, and just the greeting when none is set. */
private fun greeting(): String {
    val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    val g = t(
        if (h < 12) {
            "Good morning"
        } else if (h < 17) {
            "Good afternoon"
        } else {
            "Good evening"
        },
    )
    val first = Db.settings.ownerName.trim().substringBefore(' ')
    return if (Session.isOwner && first.isNotEmpty()) "$g, $first" else g
}
