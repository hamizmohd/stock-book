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
import androidx.compose.ui.platform.testTag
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
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.*

/** Everything the Stock tab shows for the current store and the period [range], added up in one go. */
internal class Dashboard(shop: ShopQueries, range: LongRange) {
    val items: List<Item> = shop.storeItems()
    private val stock = shop.stockMap()
    private val avg = shop.avgCostMap()
    private val all = shop.storeEntries()

    /** This store's bills in the period. */
    val entries: List<Entry> = all.filter { it.date in range }
    val stockValue = items.sumOf { stockInHand(stock[it.id] ?: 0.0) * (avg[it.id] ?: 0.0) }
    val saleValue = items.sumOf { stockInHand(stock[it.id] ?: 0.0) * it.salePrice }
    val inQty = entries.filter { it.type.stockSign > 0 }.sumOf { it.totalQty }
    val outQty = entries.filter { it.type.stockSign < 0 }.sumOf { it.totalQty }
    val sales = net(EntryType.SALE, EntryType.SALES_RETURN)
    val purchase = net(EntryType.PURCHASE, EntryType.PURCHASE_RETURN)
    val profit = shop.profit(entries, avg)
    val low: List<Item> = items.filter { isLow(it, stock[it.id] ?: 0.0, shop) }

    /** The 5 newest bills, newest first, without sorting every bill ("All entries" opens the rest). */
    val recent: List<Entry> = java.util.PriorityQueue<Entry>(6, compareBy { it.date }).also { q ->
        for (e in all) {
            q.add(e)
            if (q.size > 5) q.poll()
        }
    }.sortedByDescending { it.date }

    /** Bill totals of [type] in the period, less those of its [returns]. */
    private fun net(type: EntryType, returns: EntryType) = entries.sumOf {
        when (it.type) {
            type -> it.billTotal.rupees()
            returns -> -it.billTotal.rupees()
            else -> 0.0
        }
    }
}

internal fun dashboard(shop: ShopQueries, range: LongRange): Dashboard = Dashboard(shop, range)

/**
 * The first thing the owner sees: today's sales and money, on an indigo "ledger page" (faint ruled lines and a
 * marigold margin rule, like the bahi-khata books shops have always used).
 */
@Composable
internal fun TodayCard(nav: NavController, f: TodayFigures) {
    val vm = homeViewModel()
    val sales = f.sales
    val bills = f.bills
    val moneyIn = f.moneyIn
    val moneyOut = f.moneyOut
    val cash = f.cashInHand
    Column(
        Modifier.padding(start = Space.L, end = Space.L, top = Space.S).fillMaxWidth().clip(Corners.Panel)
            .background(Brush.linearGradient(listOf(HeroBlue, HeroBlueDeep)))
            .drawBehind {
                val rule = 26.dp.toPx()
                var y = rule
                while (y < size.height) {
                    drawLine(Color.White.copy(alpha = .05f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    y +=
                        rule
                }
                val margin = 14.dp.toPx()
                drawLine(Marigold.copy(alpha = .55f), Offset(margin, 0f), Offset(margin, size.height), 2.dp.toPx())
            }
            .clickable(enabled = vm.access.canSeeReports) { nav.navigate(Routes.report("daybook")) }
            .padding(start = Space.Xxl, end = Space.Xl, top = Space.L, bottom = Space.Xl),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                t("Today") + "  ·  " + System.currentTimeMillis().dateStr().substringBeforeLast(" "),
                color = Color.White.copy(alpha = .78f),
                style = SbType.BodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (vm.access.canSeeReports) {
                Row(
                    Modifier.background(
                        Color.White.copy(alpha = .14f),
                        CircleShape,
                    ).padding(start = Space.M, end = Space.S, top = Space.Xs, bottom = Space.Xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t("Day book"), color = Color.White, style = SbType.Caption, fontWeight = FontWeight.SemiBold)
                    Icon(Icons.Default.ChevronRight, null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
        }
        Spacer(Modifier.height(Space.S))
        Text(t("Sales today"), color = Color.White.copy(alpha = .78f), style = SbType.BodySmall)
        CountingAmount(sales) { shown ->
            AmountText(money(shown), style = SbType.Display, color = Color.White, fontWeight = FontWeight.ExtraBold)
        }
        Text(
            if (bills == 0) t("No bills yet today") else tn(bills, "{0} bill", "{0} bills"),
            color = Marigold,
            style = SbType.BodySmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (vm.access.canSeeMoney) {
            Spacer(Modifier.height(Space.L))
            Row(
                Modifier.fillMaxWidth().background(
                    Color.White.copy(alpha = .10f),
                    Corners.Card,
                ).padding(Space.M),
            ) {
                TodayFigure(t("Money in"), money(moneyIn), OnHeroIn, Modifier.weight(1f))
                TodayFigure(t("Money out"), money(moneyOut), OnHeroOut, Modifier.weight(1f))
                TodayFigure(t("Cash in hand"), money(cash), Color.White, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TodayFigure(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier.padding(horizontal = Space.Xs)) {
        AmountText(
            label,
            color = Color.White.copy(alpha = .72f),
            style = SbType.Caption,
            fontWeight = FontWeight.Normal,
        )
        AmountText(value, style = SbType.Body, color = color)
    }
}

/**
 * One quick-action tile. A4: every tile has the same brand tint (four unrelated colours read as a template); the icon
 * and the words say what it does.
 */
internal class QuickAction(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/** Eight one-tap actions in a 4 × 2 grid: the things a shop does all day. */
@Composable
internal fun QuickActions(nav: NavController, openSheet: (String) -> Unit, showItems: () -> Unit) {
    val ctx = LocalContext.current
    val vm = homeViewModel()
    val scan = rememberScanner { code ->
        val m = vm.findByBarcode(code)
        if (m != null) nav.navigate(Routes.itemDetail(m.id)) else toast(ctx, t("No item with barcode {0}", code))
    }
    fun bill(type: EntryType) = { nav.navigate(Routes.entryEdit(type.name)) }
    val actions = buildList {
        if (vm.access.canCreate(EntryType.SALE)) {
            add(QuickAction(t("Sale"), Icons.Default.PointOfSale, bill(EntryType.SALE)))
        }
        if (vm.access.canCreate(EntryType.PURCHASE)) {
            add(QuickAction(t("Purchase"), Icons.Default.LocalShipping, bill(EntryType.PURCHASE)))
        }
        if (vm.access.canCreate(EntryType.PAYMENT_IN)) {
            add(QuickAction(t("Payment In"), Icons.Default.Payments, bill(EntryType.PAYMENT_IN)))
        }
        if (vm.access.canCreate(EntryType.EXPENSE)) {
            add(QuickAction(t("Expense"), Icons.Default.MoneyOff, bill(EntryType.EXPENSE)))
        }
        if (vm.access.canManageItems) {
            add(
                QuickAction(t("Add item"), Icons.Default.AddBox) {
                    nav.navigate(Routes.itemEdit())
                },
            )
        }
        add(QuickAction(t("Scan"), Icons.Default.QrCodeScanner, scan))
        add(QuickAction(t("Stock"), Icons.Default.Inventory2, showItems))
        add(QuickAction(t("More"), Icons.Default.GridView) { openSheet("all") })
    }.take(8)
    Column(Modifier.testTag("quick-actions").padding(start = Space.M, end = Space.M, top = Space.L)) {
        actions.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { a ->
                    Column(
                        Modifier.weight(
                            1f,
                        ).clip(Corners.Card).tappable(onClick = a.onClick).padding(vertical = Space.S),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(52.dp).background(BrandSoft, Corners.Card),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(a.icon, null, tint = Brand, modifier = Modifier.size(IconSize.Large))
                        }
                        Spacer(Modifier.height(Space.Xs))
                        Text(
                            a.label,
                            style = SbType.Caption,
                            fontWeight = FontWeight.Medium,
                            color = Ink,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Opens the report [key], or null when this role may not open it (the row then only tells). */
private fun report(access: AccessPolicy, nav: NavController, key: String): (() -> Unit)? =
    if (access.canOpenReport(key)) ({ nav.navigate(Routes.report(key)) }) else null

/** One row of "what needs you"; [onClick] null when there is nothing this role may open from it. */
internal class Attention(val text: String, val color: Color, val icon: ImageVector, val onClick: (() -> Unit)?)

/**
 * The chosen period in one card: sales, purchase and profit, with entries and stock in / out behind "More details" (it was six
 * boxes, which pushed the recent entries off the first screen).
 */
@Composable
internal fun ActivitySummary(
    sales: Double,
    purchase: Double,
    profit: Double,
    entries: Int,
    inQty: Double,
    outQty: Double,
) {
    var more by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.padding(horizontal = Space.L).fillMaxWidth().softCard(Corners.Panel).growing()
            .padding(horizontal = Space.L, vertical = Space.S),
    ) {
        SummaryLine(Icons.Default.ShoppingCart, t("Total sales"), money(sales), Ink)
        SummaryLine(Icons.Default.LocalShipping, t("Total purchase"), money(purchase), Ink)
        val profitColor = if (profit >= 0) InGreen else OutRed
        SummaryLine(Icons.AutoMirrored.Filled.TrendingUp, t("Profit"), money(profit), profitColor)
        if (more) {
            HorizontalDivider(Modifier.padding(vertical = Space.Xs), color = Surface2)
            SummaryLine(Icons.Default.Receipt, t("Entries"), entries.toString(), Ink)
            SummaryLine(Icons.Default.SouthWest, t("Total stock in"), inQty.q(), InGreen)
            SummaryLine(Icons.Default.NorthEast, t("Total stock out"), outQty.q(), OutRed)
        }
        TextButton(onClick = { more = !more }, modifier = Modifier.align(Alignment.End)) {
            Text(if (more) t("Fewer details") else t("More details"), color = Brand, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SummaryLine(icon: ImageVector, label: String, value: String, color: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = Space.Xs), verticalAlignment = Alignment.CenterVertically) {
        IconChip(icon, if (color == Ink) Brand else color, size = 28)
        Spacer(Modifier.width(Space.S))
        Text(
            label,
            Modifier.weight(1f),
            style = SbType.BodySmall,
            color = TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(Space.S))
        AmountText(value, style = SbType.Title, color = color)
    }
}

/** Low stock, overdue dues and expiring batches in one place; says "All clear" when nothing needs doing. */
@Composable
internal fun AttentionCard(
    nav: NavController,
    lowCount: Int,
    overdue: List<Pair<Entry, Double>>,
    expiring: List<Pair<Item, Batch>>,
) {
    val vm = homeViewModel()
    val rows = backupReminders(nav) + safetyReminders(nav) + daySummaryReminder() + buildList {
        billNumberAttention(vm.isOwner, vm.shop.settings, nav)?.let(::add)
        if (lowCount > 0) {
            add(
                Attention(
                    tn(lowCount, "{0} item is low on stock", "{0} items are low on stock"),
                    OutRed,
                    Icons.Default.Inventory,
                    report(vm.access, nav, "low"),
                ),
            )
        }
        if (overdue.isNotEmpty()) {
            add(
                Attention(
                    tn(
                        overdue.size,
                        "{0} bill overdue · {1} to collect",
                        "{0} bills overdue · {1} to collect",
                        money(overdue.sumOf { it.second }),
                    ),
                    Marigold,
                    Icons.Default.Schedule,
                    report(vm.access, nav, "overdue"),
                ),
            )
        }
        if (expiring.isNotEmpty()) {
            add(
                Attention(
                    tn(expiring.size, "{0} batch expires within 30 days", "{0} batches expire within 30 days"),
                    OutRed,
                    Icons.Default.EventBusy,
                    report(vm.access, nav, "expiry"),
                ),
            )
        }
    }
    Column(
        Modifier.padding(start = Space.L, end = Space.L, top = Space.S).fillMaxWidth().softCard(Corners.Panel)
            .padding(vertical = Space.Xs),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = Space.L, end = Space.M, top = Space.S, bottom = Space.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(t("Needs attention"), Modifier.weight(1f), fontWeight = FontWeight.Bold, color = Ink)
            // With large text the chip shrinks (cut with "…") before the title does.
            DriveCalmChip(Modifier.weight(1f, fill = false))
        }
        if (rows.isEmpty()) {
            Row(Modifier.padding(Space.L), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.CheckCircle, null, tint = InGreen, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(Space.M))
                Text(t("All clear. Nothing needs you right now."), color = TextMuted)
            }
        }
        rows.forEach { r ->
            Row(
                Modifier.fillMaxWidth().then(r.onClick?.let { Modifier.clickable(onClick = it) } ?: Modifier)
                    .padding(horizontal = Space.L, vertical = Space.M),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(36.dp).background(r.color.copy(alpha = .12f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(r.icon, null, tint = r.color, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(Space.M))
                Text(r.text, Modifier.weight(1f), color = Ink, fontWeight = FontWeight.Medium)
                if (r.onClick != null) Icon(Icons.Default.ChevronRight, null, tint = IconMuted)
            }
        }
    }
}

/**
 * A6: while the Google Drive copy is fine, a small calm note of when the last one was made ("Drive · 17 Dec, 9:40
 * am"), instead of a warning. A problem shows as a row in Needs attention instead; staff don't see it.
 */
@Composable
private fun DriveCalmChip(modifier: Modifier = Modifier) {
    val app = LocalContext.current.container
    val state = app.cloud.state
    val last = state?.lastCopy ?: 0L
    if (!app.policy().canSettings || app.cloud.account.isBlank() || last <= 0L) return
    if (state?.problem.orEmpty().isNotEmpty() || isCloudCopyOld(maxOf(last, state?.lastSeen ?: 0L))) return
    Row(
        modifier.background(InGreenSoft, CircleShape).padding(horizontal = Space.S, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.CloudDone, null, tint = InGreen, modifier = Modifier.size(IconSize.Small))
        Spacer(Modifier.width(Space.Xs))
        Text(
            t("Drive · {0}", last.dateTimeStr()),
            style = SbType.Caption,
            color = InGreen,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * F10: after closing time, until it's sent today, Home offers to send the day's summary to the owner's WhatsApp.
 * Only for people who may see money, and only once a number is set in Settings.
 */
@Composable
private fun daySummaryReminder(): List<Attention> {
    val ctx = LocalContext.current
    val app = ctx.container
    var sentDay by remember { mutableLongStateOf(DaySummarySent.day(ctx)) }
    if (!app.policy().canSeeMoney || !daySummaryDue(app.settings.current, sentDay, app.shop.now())) return emptyList()
    return listOf(
        Attention(t("Send today's summary to the owner on WhatsApp"), InGreen, Icons.Default.Summarize) {
            if (sendDaySummary(ctx, app.shop)) sentDay = DaySummarySent.day(ctx)
        },
    )
}

/**
 * For the owner, while the shop has data: keep a copy off this phone (none yet, or none for [BackupAdvice.STALE_DAYS]
 * days) and set a backup password (which also encrypts the data on the phone). Both ask "Confirm it's you" first.
 */
@Composable
private fun backupReminders(nav: NavController): List<Attention> {
    val ctx = LocalContext.current
    val app = ctx.container
    if (!app.policy().canSettings) return emptyList()
    val s = app.settings.current
    val hasData = app.shop.items.isNotEmpty() || app.shop.entries.isNotEmpty()
    val gate = rememberOwnerGate()
    val backup = rememberBackupActions()
    var safeDialog by remember { mutableStateOf(false) }
    var passwordDialog by remember { mutableStateOf(false) }
    if (safeDialog) KeepShopSafeDialog(backup, gate, { nav.navigate(Routes.CLOUD_BACKUP) }) { safeDialog = false }
    if (passwordDialog) BackupPasswordDialog { passwordDialog = false }
    val drive = app.cloud
    return buildList {
        // Google Drive backup stopped (sign in again, Drive full) or hasn't worked for days.
        if (drive.account.isNotBlank()) {
            cloudAttention(drive.state)?.let { text ->
                add(Attention(text, OutRed, Icons.Default.CloudOff) { gate.then { nav.navigate(Routes.CLOUD_BACKUP) } })
            }
        }
        if (BackupAdvice.phoneFailed(s)) {
            val text = t("Today's backup on this phone failed. Is the phone's storage full?")
            add(Attention(text, OutRed, Icons.Default.CloudOff) { gate.then { retryDailyBackup(ctx) } })
        }
        if (BackupAdvice.failed(s)) {
            add(
                Attention(t("Daily backup to your folder failed"), OutRed, Icons.Default.CloudOff) {
                    safeDialog = true
                },
            )
        } else if (BackupAdvice.needsBackup(s, hasData)) {
            val days = BackupAdvice.daysSinceSafeBackup(s)
            val text = if (days == null) {
                t("No copy of your shop off this phone yet")
            } else {
                tn(days, "Last backup off this phone: {0} day ago", "Last backup off this phone: {0} days ago")
            }
            add(Attention(text, Marigold, Icons.Default.CloudUpload) { safeDialog = true })
        }
        if (BackupAdvice.needsPassword(s, hasData)) {
            add(
                Attention(t("Set a backup password to lock your data"), Marigold, Icons.Default.Lock) {
                    // As in Settings: the backup password can stand in for the PIN, so only the PIN sets it.
                    gate.thenWithPin { passwordDialog = true }
                },
            )
        }
    }
}

/** Writes the daily backup again now (off the main thread) and says how it went. */
private fun retryDailyBackup(ctx: android.content.Context) {
    val captured = com.stockbook.app.util.CapturedBackup.capture(ctx.container.backup, ctx)
    com.stockbook.app.util.makeBackupInBackground(ctx, { AutoBackup.runNow(captured, ctx) }) { err ->
        toast(ctx, if (err == null) t("Backed up") else t("Backup failed: {0}", err))
    }
}

/**
 * For the owner: PINs that are too easy to guess (learnt when they were typed, [Settings.easyPins]), and a GST shop
 * whose bills have no address (shops set up before setup asked for it).
 */
@Composable
private fun safetyReminders(nav: NavController): List<Attention> {
    val app = LocalContext.current.container
    if (!app.policy().canSettings) return emptyList()
    val s = app.settings.current
    val gate = rememberOwnerGate()
    var pinDialog by remember { mutableStateOf(false) }
    if (pinDialog) PinSetupDialog { pinDialog = false }
    val easyStaff = app.shop.staff.filter { it.usesApp && it.id in s.easyPins }.map { it.name }
    return buildList {
        if (OWNER_PIN in s.easyPins && s.pin.isNotEmpty()) {
            add(
                Attention(t("Your PIN is easy to guess: change it"), OutRed, Icons.Default.Lock) {
                    gate.thenWithPin { pinDialog = true }
                },
            )
        }
        if (easyStaff.isNotEmpty()) {
            add(
                Attention(
                    t("Easy-to-guess staff PIN: {0}", easyStaff.joinToString(", ")),
                    Marigold,
                    Icons.Default.Lock,
                ) { gate.then { nav.navigate(Routes.STAFF) } },
            )
        }
        // Setup was skipped and its checklist hidden: the first bills would otherwise go out without a name.
        if (s.businessName.isBlank() && s.hideGettingStarted && app.shop.entries.isNotEmpty()) {
            add(
                Attention(t("Add your shop's name: it is printed on your bills"), Marigold, Icons.Default.Store) {
                    nav.navigate(Routes.BUSINESS)
                },
            )
        }
        if (s.gstin.isNotBlank() && s.address.isBlank()) {
            add(
                Attention(t("Add your shop address: GST bills must show it"), Marigold, Icons.Default.Store) {
                    nav.navigate(Routes.BUSINESS)
                },
            )
        }
    }
}

/**
 * A sale prefix set before bill numbers had a 16-character limit (T1): said on Home until it is shortened, since
 * bills at the counter are never refused.
 */
private fun billNumberAttention(owner: Boolean, s: Settings, nav: NavController): Attention? {
    if (!owner || !BillNumbers.tooLong(s.salePrefix, s.yearlyNumbers, hasPhoneCodes(s))) return null
    return Attention(t("Bill numbers can be over 16 characters: shorten the sale prefix"), OutRed, Icons.Default.Tag) {
        nav.navigate(Routes.BUSINESS)
    }
}
