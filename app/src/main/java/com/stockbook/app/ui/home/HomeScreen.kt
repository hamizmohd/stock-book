@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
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
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.*
import com.stockbook.app.util.Period

fun isLow(i: Item, stock: Double) = if (i.lowStock > 0) stock <= i.lowStock else stock <= 0

/** No opening stock and on no bill yet: nothing has run out, it just hasn't been stocked. */
fun neverStocked(i: Item, shop: ShopQueries) = i.openingStock == 0.0 && shop.itemEntries(i.id).isEmpty()

/** Low on stock ([isLow]), leaving out items that have never had any ([neverStocked]): a new item isn't a warning. */
fun isLow(i: Item, stock: Double, shop: ShopQueries) = isLow(i, stock) && !neverStocked(i, shop)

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
    val vm = homeViewModel()
    val ctx = LocalContext.current
    // Bills repeated weekly or monthly from this phone: the copies due are made when the app opens.
    LaunchedEffect(Unit) {
        val app = ctx.container
        val p = app.policy()
        val made = RepeatBills.makeDue(app.settings, app.entries, System.currentTimeMillis(), p.userName to p.userId)
        if (made.isNotEmpty()) toast(ctx, tn(made.size, "{0} repeat bill made", "{0} repeat bills made"))
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = rememberSaveableStateHolder()
    val openTab = { to: Int ->
        // Settings opens fresh each time: an old search would hide most of it.
        if (tab == SETTINGS_TAB && to != SETTINGS_TAB) tabs.removeState(SETTINGS_TAB)
        tab = to
    }
    // Back on another tab returns to Home, as in other apps; only Back on Home leaves the app.
    BackHandler(enabled = tab != 0) { openTab(0) }
    var sheet by remember { mutableStateOf<String?>(null) }
    Scaffold(
        // The Entries tab's Sale / Purchase bar sits in the middle; the other tabs' single button at the end.
        floatingActionButtonPosition = if (tab == 3) FabPosition.Center else FabPosition.End,
        topBar = {
            HomeBar(
                title = { HomeTitle(vm, tab) { nav.navigate(Routes.STORES) } },
                actions = {
                    if (vm.access.canSeeReports) {
                        IconButton(
                            onClick = { nav.navigate(Routes.REPORTS) },
                            modifier = Modifier.padding(end = Space.M).size(48.dp).background(BrandSoft, CircleShape),
                        ) { Icon(Icons.Default.BarChart, t("Reports"), tint = Brand) }
                    }
                },
            )
        },
        bottomBar = {
            HomeNavBar(tab, openTab)
        },
        floatingActionButton = {
            HomeFab(vm, tab, nav) { sheet = "all" }
        },
        containerColor = Surface2,
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (ctx.container.inDemo) DemoShopBanner()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // Each tab keeps how far it was scrolled and the period it showed while another one is open.
                // A3: the new tab brightens in (drawing only, so a tab change costs no extra frames of work).
                FadeInOnChange(tab) {
                    tabs.SaveableStateProvider(tab) {
                        when (tab) {
                            0 -> StockTab(nav, { sheet = it }, showEntries = { tab = 3 }, showItems = { tab = 1 })
                            1 -> ItemsTab(nav)
                            2 -> PartiesTab(nav)
                            3 -> EntriesTab(nav)
                            else -> SettingsTab(nav)
                        }
                    }
                }
            }
        }
    }
    sheet?.let { mode ->
        EntryTypeSheet(mode, onDismiss = { sheet = null }) { kind ->
            sheet = null
            nav.navigate(Routes.entryEdit(type = kind))
        }
    }
}

private const val SETTINGS_TAB = 4

/** The five tabs at the bottom: label, icon, and the icon when chosen. */
private val HOME_TABS = listOf(
    Triple("Home", Icons.Outlined.Home, Icons.Default.Home),
    Triple("Items", Icons.Outlined.Category, Icons.Default.Category),
    Triple("Parties", Icons.Outlined.People, Icons.Default.People),
    Triple("Entries", Icons.Outlined.Receipt, Icons.Default.Receipt),
    Triple("Settings", Icons.Outlined.Settings, Icons.Default.Settings),
)

/** Greeting or business on top; below it the business on Home, else the open tab's name. */
@Composable
private fun HomeTitle(vm: HomeViewModel, tab: Int, onStores: () -> Unit) {
    Column(Modifier.padding(start = Space.Xs)) {
        // One store: a friendly greeting. Several: the store switcher takes that line (the bar has room for two).
        // Home shows the business; the other tabs say which tab is open, with the business above it.
        val business = vm.businessName.ifBlank { "Stock Book" }
        if (vm.multiStore) {
            StoreSwitcher(onStores)
        } else {
            Text(
                if (tab == 0) greeting(vm.isOwner, vm.ownerFirstName) else business,
                style = SbType.BodySmall,
                color = TextMuted,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // The whole width of the bar: sized to the word alone, a heavy, tightly set Indian-script word ("सेटिंग")
        // measured narrower than it draws and was cut to "से…".
        Text(
            if (tab == 0) business else t(HOME_TABS[tab].first),
            fontWeight = FontWeight.ExtraBold,
            style = SbType.H1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The bottom bar with the five tabs. */
@Composable
private fun HomeNavBar(tab: Int, onTab: (Int) -> Unit) {
    Column {
        HorizontalDivider(color = Hairline)
        NavigationBar(containerColor = Surface2, tonalElevation = 0.dp) {
            HOME_TABS.forEachIndexed { i, (label, outlined, filled) ->
                val sel = tab == i
                NavigationBarItem(
                    selected = sel,
                    onClick = { onTab(i) },
                    icon = { Icon(if (sel) filled else outlined, null) },
                    // Long words (Tamil, Malayalam…) shrink to fit instead of wrapping to two lines.
                    label = {
                        Text(
                            t(label),
                            style = SbType.Caption,
                            autoSize = SbType.fit(SbType.Caption),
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
}

/** The tab's own button: Add item, Add party, or the Entries tab's Sale / Purchase bar. */
@Composable
private fun HomeFab(vm: HomeViewModel, tab: Int, nav: NavController, onMore: () -> Unit) {
    val fab: @Composable (String, ImageVector, () -> Unit) -> Unit = { text, icon, onClick ->
        ExtendedFloatingActionButton(
            onClick = onClick,
            // TalkBack reads this even while the button is still growing in and its text isn't shown.
            modifier = Modifier.semantics { contentDescription = text },
            icon = {
                Icon(icon, null)
            },
            text = { Text(text, fontWeight = FontWeight.Bold, style = SbType.Body) },
            containerColor = Brand,
            contentColor = OnBrand,
            shape = CircleShape,
            elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 6.dp),
        )
    }
    when {
        tab == 1 && vm.access.canManageItems -> fab(t("Add item"), Icons.Default.Add) {
            nav.navigate(Routes.itemEdit())
        }

        tab == 2 && vm.access.canManageParties -> fab(t("Add party"), Icons.Default.PersonAdd) {
            nav.navigate(Routes.partyEdit())
        }

        tab == 3 && vm.canCreateAny -> EntryQuickActions(
            canSale = vm.access.canCreate(EntryType.SALE),
            canPurchase = vm.access.canCreate(EntryType.PURCHASE),
            onType = { nav.navigate(Routes.entryEdit(type = it.name)) },
            onMore = onMore,
        )

        else -> {}
    }
}

/** What to add: [onPick] gets the kind of bill to open, an [EntryType] name or "PROFORMA" (a proforma invoice). */
@Composable
fun EntryTypeSheet(mode: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val vm = homeViewModel()
    val groups = sheetGroups(mode) { vm.access.canCreate(it) && vm.shop.settings.showsEntryType(it) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = Corners.Sheet,
        dragHandle = {
            Box(
                Modifier.padding(top = Space.S, bottom = Space.Xs).size(40.dp, 4.dp)
                    .background(HandleGray, CircleShape),
            )
        },
    ) {
        SheetBarsFollowLook()
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = Space.Xxl)) {
            Text(
                t("What would you like to add?"),
                fontWeight = FontWeight.Bold,
                style = SbType.H1,
                color = Ink,
                modifier = Modifier.padding(horizontal = Space.Xl, vertical = Space.S),
            )
            // The four a shop uses all day, big and first, so they never need scrolling to.
            val quick = listOf(EntryType.SALE, EntryType.PURCHASE, EntryType.PAYMENT_IN, EntryType.EXPENSE)
                .filter { mode == "all" && vm.access.canCreate(it) }
            if (quick.isNotEmpty()) MostUsed(quick) { onPick(it.name) }
            groups.forEach { (g, types) ->
                Text(
                    t(g),
                    color = TextMuted,
                    style = SbType.BodySmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = Space.Xl, top = Space.L, bottom = Space.Xs),
                )
                types.forEach { t ->
                    if (t == EntryType.TRANSFER_OUT && !vm.multiStore) return@forEach
                    val label = if (t == EntryType.TRANSFER_OUT) t("Transfer to store") else t.label
                    KindRow(t, label, t(TYPE_HINTS[t] ?: "")) { onPick(t.name) }
                    // A proforma invoice is a quotation of its own name and numbers (PI-1, PI-2…).
                    if (t == EntryType.QUOTATION) {
                        KindRow(t, t("Proforma Invoice"), t("Advance bill before the sale, e.g. for payment")) {
                            onPick("PROFORMA")
                        }
                    }
                }
            }
        }
    }
}

/** The sheet's groups of bill kinds for [mode] ("all", "in", "out" or "money"), only those this user may make. */
private fun sheetGroups(mode: String, canCreate: (EntryType) -> Boolean): List<Pair<String, List<EntryType>>> = listOf(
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
    .map { (g, ts) -> g to ts.filter(canCreate) }.filter { it.second.isNotEmpty() }

/** The four kinds a shop uses all day, two by two in big tiles. */
@Composable
private fun MostUsed(quick: List<EntryType>, onPick: (EntryType) -> Unit) {
    Text(
        t("Most used"),
        color = TextMuted,
        style = SbType.BodySmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = Space.Xl, top = Space.S, bottom = Space.Xs),
    )
    quick.chunked(2).forEach { pair ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.L, vertical = Space.Xs),
            horizontalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            pair.forEach { t ->
                Row(
                    Modifier.weight(1f).heightIn(min = 64.dp).clip(Corners.Card)
                        .background(CardGray).clickable { onPick(t) }.padding(Space.M),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconChip(typeIcon(t), typeColor(t), size = 36)
                    Spacer(Modifier.width(Space.S))
                    Text(
                        t.label,
                        fontWeight = FontWeight.SemiBold,
                        style = SbType.Body,
                        color = Ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** One kind of bill in the "What would you like to add?" sheet. */
@Composable
private fun KindRow(icon: EntryType, label: String, hint: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Space.Xl, vertical = Space.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconChip(typeIcon(icon), typeColor(icon), size = 46)
        Spacer(Modifier.width(Space.L))
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.SemiBold, style = SbType.Body, color = Ink)
            Text(hint, style = SbType.BodySmall, color = TextMuted)
        }
        Icon(Icons.Default.ChevronRight, null, tint = IconMuted)
    }
}

@Composable
fun EntryRow(
    e: Entry,
    showStore: Boolean = false,
    showParty: Boolean = true,
    remainingDue: Double? = null,
    onClick: () -> Unit,
) {
    val shop = LocalContext.current.container.shop
    // On a party's own page the party is known: the bill's kind and number lead instead.
    val who = when {
        showParty -> entryWho(shop, e)
        e.type.isOldDue -> e.kindLabel
        else -> e.kindLabel + " " + e.numberStr
    }
    val showItemCount = !e.type.noItems && !e.type.isOldDue
    val hidden = LocalContext.current.container.policy().hidesAmounts(e)
    val dueAmount = if (hidden) 0.0 else rowDueAmount(shop, e, remainingDue)
    Row(Modifier.listCard(onClick), verticalAlignment = Alignment.CenterVertically) {
        IconChip(typeIcon(e.type), typeColor(e.type), size = 44)
        Spacer(Modifier.width(Space.M))
        Column(Modifier.weight(1f)) {
            Text(
                who,
                fontWeight = FontWeight.SemiBold,
                style = SbType.Body,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            if (showParty) TagBadge(e.kindLabel, typeColor(e.type))
            Text(
                (if (showParty || e.type.isOldDue) e.numberStr + " · " else "") + e.date.dateStr() +
                    (if (showItemCount) " · " + tn(e.lines.size, "{0} item", "{0} items") else "") +
                    (if (showStore) " · ${shop.store(e.storeId)?.name?.let(::t) ?: ""}" else ""),
                style = SbType.Caption,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(Space.S))
        EntryRowAmounts(e, hidden, showItemCount, dueAmount)
    }
}

/** An entry row's right side: the amount (or that it is hidden for this role), the quantity and what is still due. */
@Composable
private fun EntryRowAmounts(e: Entry, hidden: Boolean, showItemCount: Boolean, dueAmount: Double) {
    Column(Modifier.widthIn(max = 140.dp), horizontalAlignment = Alignment.End) {
        if (hidden) {
            Text(t("Amount hidden"), style = SbType.BodySmall, color = TextMuted, textAlign = TextAlign.End)
        } else {
            AmountText(money(e.amount.rupees()), style = SbType.Body, textAlign = TextAlign.End)
        }
        if (showItemCount) {
            Text(
                t("Qty {0}", e.totalQty.q()),
                style = SbType.Caption,
                color = typeColor(e.type),
                fontWeight = FontWeight.Medium,
            )
        }
        if (dueAmount > 0.004) {
            Text(
                t("Due {0}", money(dueAmount)),
                style = SbType.Caption,
                color = Amber,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * What is still unpaid on a bill, after the payments since: a bill paid off later (against it, or by the
 * oldest-first rule) shows no "Due" here, matching the bill's own page ([ShopQueries.outstandingBills]).
 */
internal fun rowDueAmount(shop: ShopQueries, e: Entry, remainingDue: Double?): Double {
    if (remainingDue != null) return remainingDue
    if (e.due <= Paise.of(0.004)) return 0.0
    val party = shop.party(e.partyId) ?: return if (e.type.isOldDue) 0.0 else e.due.rupees()
    return shop.outstandingOn(party, e.id)
}

/** "Good morning, Ravi" for the header; the owner's first name only, and just the greeting when none is set. */
private fun greeting(isOwner: Boolean, ownerFirstName: String): String {
    val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    val g = t(
        when {
            h < 12 -> "Good morning"
            h < 17 -> "Good afternoon"
            else -> "Good evening"
        },
    )
    return if (isOwner && ownerFirstName.isNotEmpty()) "$g, $ownerFirstName" else g
}

/**
 * The Entries tab's bottom bar: Sale and Purchase in one tap (most bills are one of the two), with a round button for
 * every other kind of entry between them. Only what the logged-in person may make is shown; with neither, just the round button.
 */
@Composable
private fun EntryQuickActions(
    canSale: Boolean,
    canPurchase: Boolean,
    onType: (EntryType) -> Unit,
    onMore: () -> Unit,
) {
    // The bar shares the screen's width, so long words (Tamil, Malayalam) shorten with "…" instead of being cut.
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.L),
        horizontalArrangement = Arrangement.spacedBy(Space.S, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canSale) {
            QuickActionButton(t("Sale"), Icons.Default.NorthEast, typeColor(EntryType.SALE), Modifier.weight(1f)) {
                onType(EntryType.SALE)
            }
        }
        // The round "every other kind" button sits between the two.
        FloatingActionButton(
            onClick = onMore,
            containerColor = Brand,
            contentColor = OnBrand,
            shape = CircleShape,
            elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 6.dp),
        ) { Icon(Icons.Default.Add, t("New entry")) }
        if (canPurchase) {
            val purchase = typeColor(EntryType.PURCHASE)
            QuickActionButton(t("Purchase"), Icons.Default.SouthWest, purchase, Modifier.weight(1f)) {
                onType(EntryType.PURCHASE)
            }
        }
    }
}

@Composable
private fun QuickActionButton(text: String, icon: ImageVector, color: Color, modifier: Modifier, onClick: () -> Unit) {
    // A pill with less padding than a standard extended button, so "Purchase" fits on a 360 dp phone.
    FloatingActionButton(
        onClick = onClick,
        // TalkBack reads this even while the button is still growing in and its text isn't shown.
        modifier = modifier.semantics { contentDescription = text },
        containerColor = color,
        contentColor = OnBrand,
        shape = CircleShape,
        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 6.dp),
    ) {
        Row(
            Modifier.padding(horizontal = Space.M),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Space.Xs))
            Text(
                text,
                fontWeight = FontWeight.Bold,
                style = SbType.Body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Who or what an entry is with, as every list shows it: the party; for a transfer the two accounts or the other
 * store; for an expense its category; a sale or purchase without a party is a cash sale / cash purchase; otherwise
 * the remark or the kind of entry. Never a bare "-".
 */
fun entryWho(shop: com.stockbook.app.data.ledger.ShopQueries, e: Entry): String {
    val party = shop.party(e.partyId)
    val otherStore = e.otherStoreId
    fun account(id: String?) = shop.account(id)?.name?.let(::t).orEmpty()
    fun store(id: String) = shop.store(id)?.name?.let(::t) ?: t("another store")
    return when {
        party != null -> party.name

        e.type == EntryType.CONTRA -> "${account(e.accountId)} → ${account(e.toAccountId)}"

        e.category.isNotBlank() -> t(e.category)

        otherStore != null ->
            t(if (e.type == EntryType.TRANSFER_OUT) "To {0}" else "From {0}", store(otherStore))

        e.type == EntryType.SALE || e.type == EntryType.SALES_RETURN -> t("Walk-in sale")

        e.type == EntryType.PURCHASE || e.type == EntryType.PURCHASE_RETURN -> t("Cash purchase")

        else -> e.remark.ifBlank { e.type.label }
    }
}

/**
 * Shown on every tab of the demo shop (S5): it is made-up data, and "Start my own shop" deletes it and opens the
 * owner's own shop, empty, at its setup.
 */
@Composable
private fun DemoShopBanner() {
    val app = LocalContext.current.container
    val activity = LocalActivity.current
    var confirm by remember { mutableStateOf(false) }
    Row(
        Modifier.padding(horizontal = Space.M, vertical = Space.Xs).banner(MarigoldSoft)
            .padding(start = Space.M, end = Space.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(t("Demo shop"), fontWeight = FontWeight.Bold, color = Ink)
            Text(t("Made-up data to explore"), style = SbType.Caption, color = TextMuted)
        }
        TextButton(onClick = { confirm = true }) {
            Text(t("Start my own shop"), color = Amber, fontWeight = FontWeight.SemiBold)
        }
    }
    if (confirm) {
        ConfirmDialog(
            t("Start your own shop?"),
            t("The demo shop and everything in it will be deleted. Your own shop starts empty."),
            t("Start my own shop"),
            onDismiss = { confirm = false },
        ) {
            confirm = false
            app.leaveDemo()
            activity?.let {
                it.finish()
                it.startActivity(it.intent)
            }
        }
    }
}
