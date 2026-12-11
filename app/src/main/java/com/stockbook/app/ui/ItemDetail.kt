@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// Item page: stock, batches, serials, variants and production. Categories and copying items between stores have
// their own files in items/.

private data class ItemDetailData(val stock: Double, val history: List<Entry>)

@Composable
@Suppress("LongMethod", "CyclomaticComplexMethod") // Detail loading and its dialogs share screen-local state.
fun ItemDetailScreen(nav: NavController, id: String) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel(key = "item-$id") { ItemDetailViewModel(app.shop, app.entries, app.policy, id, app.items) }
    var editPrices by remember { mutableStateOf(false) }
    val i = vm.item ?: run {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val revision = vm.shop.dataRevision
    val detail = if (vm.shop.entries.size >= 10_000) {
        val async by produceState<ItemDetailData?>(null, vm, revision) {
            value = null
            val snapshot = Snapshot.takeSnapshot()
            try {
                val loaded = withContext(Dispatchers.Default) {
                    snapshot.enter { ItemDetailData(vm.stock(), vm.history()) }
                }
                if (revision == vm.shop.dataRevision) value = loaded
            } finally {
                snapshot.dispose()
            }
        }
        async
    } else {
        remember(vm, revision) { ItemDetailData(vm.stock(), vm.history()) }
    }
    if (detail == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val stock = detail.stock
    val history = detail.history
    var sheet by remember { mutableStateOf<String?>(null) }
    val moves = ItemMoves(i, history)

    Scaffold(
        topBar = {
            BackBar(
                i.name,
                { nav.back() },
                subtitle = listOfNotNull(vm.shop.store(i.storeId)?.name?.let(::t), t("Archived").takeIf { i.archived })
                    .joinToString(" · "),
            ) {
                IconButton(onClick = {
                    openFile(ctx, "application/pdf") { reportPdf(vm.shop, ctx, moves.report(vm.shop, stock)) }
                }) { Icon(Icons.Default.PictureAsPdf, "PDF") }
                if (vm.access.canManageItems) ItemManageButtons(vm, i) { nav.navigate(Routes.itemEdit(i.id)) }
            }
        },
        bottomBar = {
            if (vm.canCreateAny && !i.archived) StockInOutBar(vm.access.canCreate(EntryType.PURCHASE)) { sheet = it }
        },
        containerColor = Surface2,
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (Photos.has(i.id)) {
                item {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ItemThumb(i, 180) }
                }
            }
            item { StockCard(i, stock, moves) }
            item { PricesCard(i, vm, stock) { editPrices = true } }
            itemExtras(i, vm, onOpenItem = { nav.navigate(Routes.itemDetail(it)) })
            item {
                Text(
                    t("Entries ({0})", history.size),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(4.dp),
                )
            }
            if (history.isEmpty()) item { EmptyState(Icons.Default.Receipt, t("No entries for this item yet")) }
            items(history, key = { it.id }) { e ->
                ItemEntryRow(e, i, entryWho(vm.shop, e), vm.access.hidesAmounts(e)) {
                    nav.navigate(Routes.entryView(e.id))
                }
            }
        }
    }
    sheet?.let { mode ->
        EntryTypeSheet(mode, onDismiss = { sheet = null }) { kind ->
            sheet = null
            nav.navigate(Routes.entryEdit(type = kind, item = i.id))
        }
    }
    if (editPrices) {
        PriceDialog(i, vm.access.canSeeCost, vm.shop.settings.currency, onDismiss = {
            editPrices = false
        }) { sale, buy ->
            val r = vm.savePrices(sale, buy)
            if (r.ok) editPrices = false else (r as? SaveResult.Denied)?.let { toast(ctx, it.reason) }
        }
    }
}

/** Serial numbers, variants, making it from parts, and batches, for items that use them. */
private fun LazyListScope.itemExtras(i: Item, vm: ItemDetailViewModel, onOpenItem: (String) -> Unit) {
    if (i.trackSerial) item { SerialsCard(vm.shop.serialsInStock(i.id)) }
    if (i.variantGroup.isNotBlank()) {
        item {
            val sibs = vm.shop.storeItems().filter { it.variantGroup == i.variantGroup }.sortedBy { it.name }
            VariantsCard(i, sibs, vm.shop.stockMap(), onOpenItem)
        }
    }
    if (i.bom.isNotEmpty()) {
        item {
            val ctx = LocalContext.current
            ProductionCard(i, vm.shop, canMake = vm.access.canCreate(EntryType.STOCK_IN)) { qty ->
                vm.produce(qty)?.let { toast(ctx, t("Made {0} {1}", qty.q(), i.unit)) }
                    ?: toast(ctx, t("Enter quantity"))
            }
        }
    }
    if (i.trackBatch) item { BatchesCard(i, vm.shop.batches(i)) }
}

/** How much of item [i] each entry in [history] moved, and the totals in and out. */
private class ItemMoves(private val i: Item, private val history: List<Entry>) {
    fun moved(e: Entry): Double = e.lines.filter { it.itemId == i.id }.sumOf { it.moved }

    val inQ = history.filter { it.type.stockSign > 0 }.sumOf(::moved)
    val outQ = history.filter { it.type.stockSign < 0 }.sumOf(::moved)

    /** The item report PDF: every entry with what came in or went out. */
    fun report(shop: com.stockbook.app.data.ledger.ShopQueries, stock: Double): Report {
        val rows = history.map { e ->
            val q = moved(e)
            listOf(
                e.date.dateStr(),
                e.numberStr,
                e.type.label,
                entryWho(shop, e),
                if (e.type.stockSign > 0) q.q() else "",
                if (e.type.stockSign < 0) q.q() else "",
            )
        }
        return Report(
            "Item Report: ${i.name}",
            "Opening ${i.openingStock.q()} • In ${inQ.q()} • Out ${outQ.q()} • Remaining ${stock.q()} ${i.unit}",
            listOf("Date", "No.", "Type", "Party", "In", "Out"),
            listOf(1.5f, 1.1f, 1.6f, 2.4f, 1f, 1f),
            4,
            rows,
        )
    }
}

/** Archive / restore and edit, for those who manage items. */
@Composable
private fun ItemManageButtons(vm: ItemDetailViewModel, i: Item, onEdit: () -> Unit) {
    val ctx = LocalContext.current
    IconButton(onClick = {
        if (vm.toggleArchive().ok) {
            toast(ctx, t(if (i.archived) "Item restored" else "Item archived"))
        }
    }) {
        Icon(
            if (i.archived) Icons.Default.Unarchive else Icons.Default.Archive,
            t(if (i.archived) "Restore item" else "Archive item"),
        )
    }
    IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, t("Edit")) }
}

/** Stock In (when purchases are allowed) and Stock Out at the bottom; [onSheet] gets "in" or "out". */
@Composable
private fun StockInOutBar(canIn: Boolean, onSheet: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Surface2).navigationBarsPadding().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (canIn) {
            ToneButton(onClick = { onSheet("in") }, InGreen, Modifier.weight(1f).height(52.dp)) { Text(t("Stock In")) }
        }
        ToneButton(onClick = { onSheet("out") }, OutRed, Modifier.weight(1f).height(52.dp)) { Text(t("Stock Out")) }
    }
}

/** The stock left (also in the second unit), a low-stock warning, and opening / in / out. */
@Composable
private fun StockCard(i: Item, stock: Double, moves: ItemMoves) {
    // Never stocked (no opening stock, nothing in or out): not a warning yet.
    val low = isLow(i, stock) && (i.openingStock != 0.0 || moves.inQ != 0.0 || moves.outQ != 0.0)
    InfoCard(Modifier.fillMaxWidth()) {
        Text(t("Remaining stock"), color = TextMuted, fontSize = 12.sp)
        Text(
            "${stock.q()} ${i.unit}",
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = if (low) OutRed else Color.Unspecified,
        )
        if (i.hasSecUnit) {
            Text(
                "= ${(stock * i.conversion).q()} ${i.secUnit}  (1 ${i.unit} = ${i.conversion.q()} ${i.secUnit})",
                color = TextMuted,
                fontSize = 13.sp,
            )
        }
        if (low) {
            Text(
                t("Low stock! Alert level: {0}", "${i.lowStock.q()} ${i.unit}"),
                color = OutRed,
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row {
            Kv(t("Opening"), i.openingStock.q(), Modifier.weight(1f))
            Kv(t("Total in"), moves.inQ.q(), Modifier.weight(1f), InGreen)
            Kv(t("Total out"), moves.outQ.q(), Modifier.weight(1f), OutRed)
        }
    }
}

/** Prices (cost only for those who may see it), stock value, and the item's other details. */
@Composable
private fun PricesCard(i: Item, vm: ItemDetailViewModel, stock: Double, onEditPrices: () -> Unit) {
    // Tapping the prices changes them on the spot (no need to open the whole item form).
    val priceTap = if (vm.canChangePrices) Modifier.clickable(onClick = onEditPrices) else Modifier
    InfoCard(Modifier.fillMaxWidth().then(priceTap)) {
        if (vm.canChangePrices) {
            Text(t("Tap to change prices"), fontSize = 12.sp, color = Brand)
            Spacer(Modifier.height(6.dp))
        }
        Row {
            if (vm.access.canSeeCost) Kv(t("Purchase price"), money(i.purchasePrice), Modifier.weight(1f))
            Kv(t("Sale price"), money(i.salePrice), Modifier.weight(1f))
            if (i.wholesalePrice > 0) Kv(t("Wholesale"), money(i.wholesalePrice), Modifier.weight(1f))
        }
        if (vm.access.canSeeCost) {
            val avg = vm.averageCost()
            Spacer(Modifier.height(8.dp))
            Row {
                Kv(t("Avg. purchase price"), money(avg), Modifier.weight(1f))
                Kv(t("Stock value"), money(stockInHand(stock) * avg), Modifier.weight(1f))
            }
        }
        val extra = itemFacts(i, vm.shop)
        if (extra.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            extra.forEach { (k, v) ->
                Row(Modifier.padding(vertical = 3.dp)) {
                    Text(k, fontSize = 14.sp, color = TextMuted, modifier = Modifier.weight(1f))
                    Text(v, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** Category, barcode, HSN, GST, MRP, location, cess and the owner's own fields, where filled in. */
private fun itemFacts(i: Item, shop: com.stockbook.app.data.ledger.ShopQueries): List<Pair<String, String>> =
    listOfNotNull(
        shop.category(i.categoryId)?.let { t("Category") to it.name },
        i.barcode.ifBlank { null }?.let { t("Barcode") to it },
        i.hsn.ifBlank { null }?.let { "HSN" to it },
        if (i.gst > 0) "GST" to "${i.gst.q()}%" else null,
        if (i.mrp > 0) "MRP" to money(i.mrp) else null,
        i.location.ifBlank { null }?.let { t("Location") to it },
        if (i.cess > 0) t("Cess") to "${i.cess.q()}%" else null,
    ) + shop.settings.fieldsOf(FieldKind.ITEM).mapNotNull { d ->
        i.fields[d.id]?.takeIf { it.isNotBlank() }?.let { d.name to it }
    }

/** One entry that moved this item: its kind, number, who, date and price, and the quantity in or out. */
@Composable
private fun ItemEntryRow(e: Entry, i: Item, who: String, hidePrice: Boolean, onClick: () -> Unit) {
    val l = e.lines.filter { it.itemId == i.id }
    val q = l.sumOf { it.moved }
    Row(
        Modifier.fillMaxWidth().softCard().clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row {
                TagBadge(e.type.label, typeColor(e.type))
                Spacer(Modifier.width(6.dp))
                Text(e.numberStr, fontSize = 12.sp, color = TextMuted)
            }
            Text(who, fontWeight = FontWeight.Medium)
            Text(
                e.date.dateStr() + (l.firstOrNull()?.takeIf { !hidePrice }?.let { " • @ ${money(it.price)}" } ?: ""),
                fontSize = 12.sp,
                color = TextMuted,
            )
        }
        val sign = when {
            e.type.stockSign > 0 -> "+"
            e.type.stockSign < 0 -> "-"
            else -> ""
        }
        val moved = when {
            e.type.stockSign > 0 -> InGreen
            e.type.stockSign < 0 -> OutRed
            else -> TextMuted
        }
        Text("$sign${q.q()} ${i.unit}", color = moved, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Kv(k: String, v: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Column(modifier) {
        Text(k, fontSize = 12.sp, color = TextMuted)
        Text(v, fontWeight = FontWeight.SemiBold, color = color)
    }
}

/** Changes an item's sale price (and purchase price, for those who see costs) from its page. */
@Composable
internal fun PriceDialog(
    i: Item,
    showCost: Boolean,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (Double, Double?) -> Unit,
) {
    var sale by remember { mutableStateOf(i.salePrice.field()) }
    var buy by remember { mutableStateOf(i.purchasePrice.field()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Change prices")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(i.name, fontWeight = FontWeight.SemiBold)
                Field(sale, { sale = it }, t("Sale price"), number = true, prefix = currency)
                if (showCost) Field(buy, { buy = it }, t("Purchase price"), number = true, prefix = currency)
                Text(t("Bills already saved keep their prices."), fontSize = 12.sp, color = TextMuted)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(num(sale), if (showCost) num(buy) else null) }) { Text(t("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
