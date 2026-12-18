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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// Report list, one report on screen, and the table that scrolls sideways when a report is wide.

@Composable
fun ReportsScreen(nav: NavController) {
    val ctx = LocalContext.current
    val vm = viewModel { ReportsViewModel(ctx.container.shop) }
    val shop = ctx.container.shop
    var q by rememberSaveable { mutableStateOf("") }
    // Read once when the list opens; a star tapped here changes it at once.
    // Read from the phone's storage off the main thread; the list shows at once and the stars fill in.
    var use by remember { mutableStateOf(ReportUse.Use(emptyMap(), emptySet())) }
    LaunchedEffect(Unit) { use = withContext(Dispatchers.IO) { ReportUse.read(ctx) } }
    val toggle = { key: String -> use = ReportUse.toggleFavourite(ctx, key) }
    val all = remember(shop.dataRevision) { REPORT_KINDS.filter { it.shownFor(shop) } }
    Scaffold(topBar = {
        BackBar(t("Reports"), { nav.back() }, subtitle = t(vm.state.storeName))
    }, containerColor = Surface2) { pad ->
        LazyColumn(
            Modifier.padding(pad),
            contentPadding = PaddingValues(Space.M),
            verticalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            item(key = "search") { SearchBox(q, { q = it }, t("Search reports"), Modifier.fillMaxWidth()) }
            if (q.isNotBlank()) {
                // A search shows the matching reports alone, in one list.
                val found = all.filter { reportMatches(it, q) }
                if (found.isEmpty()) item(key = "none") { EmptyState(Icons.Default.Search, t("No report matches"), "") }
                items(found, key = { "found-" + it.key }) { k -> ReportCard(k, nav, k.key in use.favourites, toggle) }
                return@LazyColumn
            }
            // How the business is going, before the detailed reports (backlog 14).
            item { TrendsCard(shop, monthly = true, showProfit = ctx.container.policy().canSeeCost) }
            val favourites = all.filter { it.key in use.favourites }
            if (favourites.isNotEmpty()) {
                item(key = "fav-title") { GroupTitle("Favourites") }
                items(favourites, key = { "fav-" + it.key }) { k -> ReportCard(k, nav, true, toggle) }
            }
            // The three opened most on this phone (twice or more), other than the favourites.
            val most = use.mostUsed(all).filter { it.key !in use.favourites }
            if (most.isNotEmpty()) item(key = "most") { MostUsedRow(most) { nav.navigate(Routes.report(it.key)) } }
            item {
                ReportLink(
                    Icons.AutoMirrored.Filled.Send,
                    "Send to CA / Tally / e-Invoice",
                    "TallyPrime XML, e-invoice JSON for the GST portal, Excel files",
                ) { nav.navigate(Routes.CA_EXPORT) }
            }
            // The books live under Accounts; an owner looks for the balance sheet here first.
            if (shop.settings.showsFeature(ShopFeature.ACCOUNTING)) {
                item {
                    ReportLink(
                        Icons.AutoMirrored.Filled.MenuBook,
                        "Balance Sheet and Profit & Loss",
                        "Ledgers, trial balance, balance sheet",
                    ) { nav.navigate(Routes.ACCOUNTS) }
                }
            }
            REPORT_GROUPS.forEach { group ->
                item(key = "group-$group") { GroupTitle(group) }
                val shown = all.filter { it.group == group }
                items(shown, key = { it.key }) { k -> ReportCard(k, nav, k.key in use.favourites, toggle) }
            }
        }
    }
}

@Composable
private fun GroupTitle(english: String) {
    Text(
        t(english),
        fontWeight = FontWeight.Bold,
        style = SbType.Body,
        color = Ink,
        modifier = Modifier.padding(start = Space.Xs, top = Space.M, bottom = 2.dp),
    )
}

/** "Most used": the reports opened most on this phone, as chips in one row. */
@Composable
private fun MostUsedRow(kinds: List<ReportKind>, onOpen: (ReportKind) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.Xs)) {
        GroupTitle("Most used")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            kinds.forEach { k ->
                AssistChip(
                    onClick = { onOpen(k) },
                    label = { Text(t(k.title), maxLines = 1) },
                    leadingIcon = { Icon(reportIcon(k.key), null, Modifier.size(IconSize.Medium), tint = Brand) },
                )
            }
        }
    }
}

/**
 * Whether report [k] matches the search [q]: every word typed is somewhere in its name or description, as shown or in
 * English, so "in out" finds "Stock In / Out Report" and "gst sales" finds a sales report about GST.
 */
internal fun reportMatches(k: ReportKind, q: String): Boolean {
    val words = q.trim().split(SPACES).filter { it.isNotEmpty() }
    val text = listOf(t(k.title), t(k.description), k.title, k.description)
    return words.all { w -> text.any { it.contains(w, ignoreCase = true) } }
}

private val SPACES = Regex("\\s+")

/**
 * Which reports this phone opens most and which are starred (A5). Kept on the phone, not in the shop's data: it is
 * how this person likes the list, and counting an opening must not write the shop's file.
 */
internal object ReportUse {
    private const val FILE = "report_use"
    private const val OPENS = "opens"
    private const val FAVOURITES = "favourites"
    private const val MOST = 3

    class Use(val opens: Map<String, Int>, val favourites: Set<String>) {
        fun mostUsed(kinds: List<ReportKind>): List<ReportKind> = kinds.filter { (opens[it.key] ?: 0) >= 2 }
            .sortedByDescending { opens[it.key] ?: 0 }.take(MOST)
    }

    private fun prefs(ctx: android.content.Context) =
        ctx.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE)

    fun read(ctx: android.content.Context): Use {
        val p = prefs(ctx)
        val opens = p.getString(OPENS, "").orEmpty().split(',').mapNotNull { pair ->
            pair.split(':').takeIf { it.size == 2 }?.let { (k, n) -> n.toIntOrNull()?.let { k to it } }
        }.toMap()
        return Use(opens, p.getStringSet(FAVOURITES, emptySet()).orEmpty().toSet())
    }

    /** One more opening of report [key]; written in the background ([android.content.SharedPreferences.Editor.apply]). */
    fun opened(ctx: android.content.Context, key: String) {
        val opens = read(ctx).opens.toMutableMap()
        opens[key] = (opens[key] ?: 0) + 1
        prefs(ctx).edit().putString(OPENS, opens.entries.joinToString(",") { "${it.key}:${it.value}" }).apply()
    }

    /**
     * Stars or unstars [key]; written in the background. Worked out from the saved stars, not the screen's copy: a tap
     * before the screen had read them (its copy still empty) must not wipe the others.
     */
    fun toggleFavourite(ctx: android.content.Context, key: String): Use {
        val saved = read(ctx)
        val favourites = if (key in saved.favourites) saved.favourites - key else saved.favourites + key
        prefs(ctx).edit().putStringSet(FAVOURITES, favourites).apply()
        return Use(saved.opens, favourites)
    }
}

/** A card above the reports that opens another screen: its icon, [title] and [hint] (English, translated here). */
@Composable
private fun ReportLink(icon: ImageVector, title: String, hint: String, onClick: () -> Unit) {
    InfoCard(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Brand)
            Spacer(Modifier.width(Space.M))
            Column(Modifier.weight(1f)) {
                Text(t(title), fontWeight = FontWeight.SemiBold)
                Text(t(hint), style = SbType.Caption, color = TextMuted)
            }
            Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
        }
    }
}

/** One report on the list: its own icon, title and what it shows, and a star to keep it at the top. */
@Composable
private fun ReportCard(k: ReportKind, nav: NavController, favourite: Boolean, onStar: (String) -> Unit) {
    InfoCard(Modifier.fillMaxWidth().tappable { nav.navigate(Routes.report(k.key)) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip(reportIcon(k.key), Brand, size = 40)
            Spacer(Modifier.width(Space.M))
            Column(Modifier.weight(1f)) {
                Text(t(k.title), fontWeight = FontWeight.SemiBold)
                Text(t(k.description), style = SbType.Caption, color = TextMuted)
            }
            IconButton(onClick = { onStar(k.key) }) {
                Icon(
                    if (favourite) Icons.Default.Star else Icons.Default.StarBorder,
                    t(if (favourite) "Remove from favourites" else "Add to favourites") + ": " + t(k.title),
                    tint = if (favourite) Amber else TextMuted,
                )
            }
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
fun ReportScreen(nav: NavController, key: String, range: LongRange? = null) {
    val ctx = LocalContext.current
    // However the report was reached (a card, a link, a deep link), a role that may not see it gets nothing worked out.
    if (!ctx.container.policy().canOpenReport(key)) {
        Scaffold(topBar = { ReportTopBar(t("Reports"), null) { nav.back() } }) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                EmptyState(Icons.Default.Lock, t("Your role can't see this report"), t("Ask the owner if you need it."))
            }
        }
        return
    }
    val vm = viewModel(key = "report-$key-${range?.first}-${range?.last}") {
        ReportViewModel(ctx.container.shop, key, ctx.container.worker, range)
    }
    val ui = vm.state
    val kind = ui.kind
    val r = ui.report
    var showReminders by remember { mutableStateOf(false) }
    CountReportOpening(key)

    Scaffold(
        topBar = { ReportTopBar(t(r?.title ?: kind.title), r) { nav.back() } },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            // The store and dates on a line of their own under the title, so neither is cut (A5).
            r?.subtitle?.let {
                Text(
                    tLine(it),
                    Modifier.padding(horizontal = Space.L),
                    style = SbType.BodySmall,
                    color = TextMuted,
                )
            }
            if (kind.usesPeriod) {
                Spacer(Modifier.height(Space.S))
                PeriodBar(ui.period, ui.from, ui.to, { p, f, t -> vm.onEvent(ReportEvent.ChangePeriod(p, f, t)) })
                Spacer(Modifier.height(Space.S))
            }
            if (r == null) {
                SkeletonRows(Modifier.weight(1f).padding(top = Space.L), count = 8, avatar = false)
                return@Column
            }
            // A new period is being added up: the last report stays until the new one is ready.
            if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Brand)
            if (key == "overdue" && r.rows.isNotEmpty() && ctx.container.policy().canSeeMoney) {
                Button(onClick = { showReminders = true }, Modifier.fillMaxWidth().padding(horizontal = Space.M)) {
                    Text(t("Remind overdue parties"))
                }
            }
            ReportTable(r, Modifier.weight(1f), ui.shown ?: remember(r) { ShownReport(r) }) {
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

/** One more opening of report [key] for "Most used"; turning the phone does not count it again. */
@Composable
private fun CountReportOpening(key: String) {
    val ctx = LocalContext.current
    var counted by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(key) {
        if (!counted) {
            counted = true
            withContext(Dispatchers.IO) { ReportUse.opened(ctx, key) }
        }
    }
}

/** The report's title, with PDF and the share menu once the report [r] is built. */
@Composable
private fun ReportTopBar(title: String, r: Report?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackBar(title, onBack) {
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
}

private val NUMBER_FIT get() = SbType.fit(SbType.BodySmall)

@Composable
fun ReportRow(
    cells: List<String>,
    weights: List<Float>,
    rightFrom: Int,
    header: Boolean = false,
    strong: Boolean = false,
) {
    Box(Modifier.fillMaxWidth().background(rowColor(header, strong))) {
        ReportCells(cells, weights, rightFrom, bold = header || strong, header = header)
    }
    if (!header) HorizontalDivider(color = Hairline)
}

private fun rowColor(header: Boolean, strong: Boolean) = when {
    header -> BrandSoft
    strong -> CardGray
    else -> Surface2
}

/** One row's cells side by side, numbers (from [rightFrom] on) right-aligned on one line. */
@Composable
private fun ReportCells(cells: List<String>, weights: List<Float>, rightFrom: Int, bold: Boolean, header: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.S, vertical = if (header) Space.M else Space.S)) {
        cells.forEachIndexed { i, c ->
            val number = i >= rightFrom
            Text(
                c,
                Modifier.weight(weights[i]).padding(horizontal = 2.dp),
                style = SbType.BodySmall,
                color = Ink,
                fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = if (number) TextAlign.End else TextAlign.Start,
                // Numbers never break across lines; text columns may use two lines.
                // A total may be two units ("112 KG + 1,276 PCS"): bold rows may take two lines.
                maxLines = if (number && !bold) 1 else 2,
                softWrap = !number || bold,
                overflow = TextOverflow.Ellipsis,
                // An amount wider than its column (a big shop's total, a narrow phone) is set smaller, never cut
                // to "2,43,874…".
                autoSize = if (number) NUMBER_FIT else null,
            )
        }
    }
}

/**
 * A report as it is shown on the phone (A5): columns empty on every row are left out, and a date column whose dates all
 * fall in one year shows "01 Dec" with the year in its header. The PDF and Excel files keep every column and full dates.
 */
class ShownReport(r: Report) {
    private val keep: List<Int> = r.headers.indices.filter { i ->
        i == 0 || r.rows.isEmpty() || r.rows.any {
            !it.getOrNull(i).isBlankCell()
        } || !r.footer?.getOrNull(i).isBlankCell()
    }
    private val years: Map<Int, String> = keep.mapNotNull { i -> oneYear(r.rows, i)?.let { i to it } }.toMap()

    val headers: List<String> = keep.map { i -> t(r.headers[i]) + (years[i]?.let { " ($it)" } ?: "") }
    val weights: List<Float> = keep.map { r.weights[it] }

    /** Columns from here on are numbers, right-aligned. */
    val rightFrom: Int = keep.count { it < r.rightFrom }

    /** Worked out once, with the report, off the main thread (see [com.stockbook.app.ui.ReportViewModel]). */
    val rows: List<List<String>> = r.rows.map { cells(it) }
    val footer: List<String>? = r.footer?.let { cells(it) }

    private fun cells(row: List<String>) = keep.map { i ->
        val c = tLine(row.getOrElse(i) { "" })
        val year = years[i]
        // "01 Dec 2026" → "01 Dec": the year is in the column's header.
        if (year != null && c.endsWith(" $year")) c.dropLast(year.length + 1) else c
    }

    private companion object {
        /** "01 Dec 2026" in any of the app's languages (digits are always 0-9). */
        val FULL_DATE = Regex("""\d{2} \S+ (\d{4})""")

        fun String?.isBlankCell() = this == null || isBlank() || this == "-" || this == "–"

        /** The year every date in column [i] falls in, or null when it isn't a date column or the years differ. */
        fun oneYear(rows: List<List<String>>, i: Int): String? {
            val firstDate = rows.firstNotNullOfOrNull { it.getOrNull(i)?.takeUnless { c -> c.isBlankCell() } }
            val year = firstDate?.let { FULL_DATE.matchEntire(it.trim()) }?.groupValues?.get(1) ?: return null
            // Month names differ in length between languages, so each date is matched, not measured.
            val same = rows.all { row ->
                val c = row.getOrNull(i)
                c.isBlankCell() || FULL_DATE.matchEntire(c!!.trim())?.groupValues?.get(1) == year
            }
            return year.takeIf { same }
        }
    }
}

/**
 * A report table that fits the screen when it can. A wider one keeps its first column (the item, party or date) in
 * place while the others scroll sideways under the finger (A5), so a row is never read without its name.
 */
@Composable
fun ReportTable(
    r: Report,
    modifier: Modifier = Modifier,
    shown: ShownReport = remember(r) { ShownReport(r) },
    empty: @Composable () -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val first = (shown.weights[0] * COLUMN_DP).dp
        val rest = (shown.weights.drop(1).sum() * COLUMN_DP).dp
        val sideways = rememberScrollState()
        if (first + rest <= maxWidth) {
            Column(Modifier.fillMaxSize()) {
                ReportRow(shown.headers, shown.weights, shown.rightFrom, header = true)
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(shown.rows) { i, row ->
                        ReportRow(row, shown.weights, shown.rightFrom, strong = i in r.strong)
                    }
                }
                shown.footer?.let { ReportRow(it, shown.weights, shown.rightFrom, header = true) }
            }
        } else {
            // The name column takes at most 40% of the screen; the rest share one sideways scroll.
            val pinned = minOf(first, maxWidth * PINNED_SHARE)
            val table = remember(shown, pinned, rest, sideways) { PinnedTable(shown, pinned, rest, sideways) }
            Column(Modifier.fillMaxSize()) {
                table.Line(shown.headers, header = true)
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(shown.rows) { i, row -> table.Line(row, strong = i in r.strong) }
                }
                shown.footer?.let { table.Line(it, header = true) }
            }
            // A soft edge on the right while more columns wait past it.
            if (sideways.canScrollForward) {
                val more = t("Swipe sideways for more columns")
                Box(
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(Space.Xxl)
                        .background(Brush.horizontalGradient(listOf(Surface2.copy(alpha = 0f), Surface2)))
                        .semantics { contentDescription = more },
                )
            }
        }
        if (r.rows.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(top = Space.Huge), contentAlignment = Alignment.TopCenter) {
                empty()
            }
        }
    }
}

/** Width of a column of weight 1: about 110 dp for a number column (2.1), so numbers never squeeze onto two lines. */
private const val COLUMN_DP = 52
private const val PINNED_SHARE = 0.4f

/** A wide table: the first column fixed at [pinned] wide, the others [rest] wide on one shared sideways scroll. */
private class PinnedTable(
    private val shown: ShownReport,
    private val pinned: androidx.compose.ui.unit.Dp,
    private val rest: androidx.compose.ui.unit.Dp,
    private val sideways: ScrollState,
) {
    @Composable
    fun Line(cells: List<String>, header: Boolean = false, strong: Boolean = false) {
        Row(Modifier.fillMaxWidth().background(rowColor(header, strong))) {
            Box(Modifier.width(pinned)) {
                ReportCells(cells.take(1), shown.weights.take(1), shown.rightFrom, header || strong, header)
            }
            // Every row reads the same scroll position, so the columns stay lined up as one table.
            Box(Modifier.weight(1f).horizontalScroll(sideways)) {
                Box(Modifier.width(rest)) {
                    ReportCells(cells.drop(1), shown.weights.drop(1), shown.rightFrom - 1, header || strong, header)
                }
            }
        }
        if (!header) HorizontalDivider(color = Hairline)
    }
}
