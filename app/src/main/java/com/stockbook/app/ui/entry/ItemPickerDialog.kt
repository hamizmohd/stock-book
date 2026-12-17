@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.*
import androidx.compose.foundation.lazy.grid.items as gridItems

/** What was typed in the picker (item id to quantity or price), saved as id, value, id, value. */
private val TYPED = listSaver<SnapshotStateMap<String, String>, String>(
    save = { m -> m.flatMap { (id, v) -> listOf(id, v) } },
    restore = { saved ->
        mutableStateMapOf<String, String>().apply { saved.chunked(2).forEach { (id, v) -> put(id, v) } }
    },
)

/**
 * Choosing items for a bill on a full screen: every item shows its stock and price with a + that adds one (a tap on the
 * row types the quantity, and a price just for this bill), with the total on the button at the bottom. Items used most
 * on this kind of bill in the last 30 days come first. Scanning a barcode adds one of that item.
 *
 * Counter mode (B3, remembered on this phone): the same items as a grid of big tiles with their photos, where a tap
 * adds one and a big minus takes one away, for a busy counter. Typing an item's short code finds it at once.
 */
@Composable
internal fun ItemPickerDialog(
    type: EntryType,
    storeId: String,
    stock: Map<String, Double>,
    already: Set<String>,
    party: Party?,
    onDismiss: () -> Unit,
    onAddItem: () -> Unit,
    onDone: (List<PickedItem>) -> Unit,
) {
    val ctx = LocalContext.current
    val shop = ctx.container.shop
    // Kept if the phone turns while picking, like the bill itself.
    var q by rememberSaveable { mutableStateOf("") }
    val qty = rememberSaveable(saver = TYPED) { mutableStateMapOf() }
    val price = rememberSaveable(saver = TYPED) { mutableStateMapOf() }
    val all = rememberPickerItems(shop, storeId, type)
    val scan = rememberScanner { code ->
        val m = all.firstOrNull { it.barcode == code }
        if (m != null) {
            qty[m.id] = (num(qty[m.id] ?: "") + 1).q()
            toast(ctx, t("{0} added", m.name))
        } else {
            toast(ctx, t("No item with barcode {0}", code))
        }
    }
    val filtered = remember(all, q) { pickerMatches(all, q) }
    val app = ctx.container
    val counter = app.settings.current.counterMode
    // One function object per bill, so the tiles and rows given it can skip recomposing.
    val usual = remember(shop, type, party) { { i: Item -> defaultPrice(shop, i, type, party) } }
    // Only the items with a quantity are looked at (not every item in the store) on each + tap, in the list's order.
    val order = remember(all) { all.withIndex().associate { (n, i) -> i.id to (n to i) } }
    val picked = picked(order, qty, price)
    val total = picked.sumOf { it.qty * (it.price ?: usual(it.item)) }
    // "Add new item" keeps what was picked: it goes into the bill first.
    val addNew = {
        if (picked.isNotEmpty()) onDone(picked)
        onAddItem()
    }
    // Back (or the arrow) with quantities typed asks first: one tap shouldn't throw away a long list.
    var askDiscard by rememberSaveable { mutableStateOf(false) }
    val leave = { if (picked.isEmpty()) onDismiss() else askDiscard = true }
    if (askDiscard) {
        ConfirmDialog(
            t("Discard selected items?"),
            t("The quantities you typed will be lost."),
            t("Discard"),
            onDismiss = { askDiscard = false },
            onConfirm = onDismiss,
        )
    }
    Dialog(onDismissRequest = leave, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Surface2).imePadding()) {
            PickerTopBar(q, { q = it }, scan, leave, addNew, counter) {
                app.settings.update { s -> s.copy(counterMode = !counter) }
            }
            if (all.isEmpty()) {
                Text(
                    t("No items available. Please add items in this store."),
                    color = TextMuted,
                    modifier = Modifier.padding(Space.L),
                )
            }
            if (counter) {
                CounterGrid(filtered, stock, usual, qty, Modifier.weight(1f))
            } else {
                val rows = rememberLazyListState()
                TopOnNewSearch(rows, q)
                LazyColumn(Modifier.weight(1f), rows) {
                    items(filtered, key = { it.id }) { i ->
                        PickerItemRow(
                            item = i,
                            stock = stock[i.id] ?: 0.0,
                            usualPrice = usual(i),
                            inBill = i.id in already,
                            qty = qty[i.id] ?: "",
                            price = price[i.id] ?: "",
                            onQty = { qty[i.id] = it },
                            onPrice = { price[i.id] = it },
                        )
                    }
                }
            }
            PickerTotalBar(total, picked.size) {
                onDone(picked)
                onDismiss()
            }
        }
    }
}

/**
 * The items matching what was typed ([ItemSearch]: codes, barcodes, names with typos and in Indian languages), best
 * first; equally good ones stay most used first.
 */
internal fun pickerMatches(all: List<Item>, q: String): List<Item> = ItemSearch.filter(all, q)

/**
 * The items with a quantity typed, with the price typed for them (null when left at the usual price), in the list's
 * order. [order] gives each item's place in the list and the item.
 */
private fun picked(
    order: Map<String, Pair<Int, Item>>,
    qty: Map<String, String>,
    price: Map<String, String>,
): List<PickedItem> = qty.mapNotNull { (id, typed) ->
    val (place, i) = order[id] ?: return@mapNotNull null
    val n = num(typed)
    if (n > 0) place to PickedItem(i, n, price[id]?.takeIf { it.isNotBlank() }?.let { num(it) }) else null
}.sortedBy { it.first }.map { it.second }

/** This store's items, those used most on this kind of bill in the last 30 days first, then by name. */
@Composable
private fun rememberPickerItems(shop: ShopQueries, storeId: String, type: EntryType): List<Item> {
    val revision = shop.dataRevision
    return remember(revision, storeId, type) { PickerList.of(shop, revision, storeId, type) }
}

/**
 * The list the picker opened with last, kept for the next bill: counting what sold in the last 30 days goes through
 * every bill, so it is done again only after a change (the revision only grows while the app runs) or the next day.
 */
private object PickerList {
    private var forShop = java.lang.ref.WeakReference<ShopQueries>(null)
    private var key: List<Any> = emptyList()
    private var items: List<Item> = emptyList()

    fun of(shop: ShopQueries, revision: Int, storeId: String, type: EntryType): List<Item> {
        val now = System.currentTimeMillis()
        val wanted = listOf(revision, storeId, type, now / DAY_MS)
        // Another shop (the demo, a test) counts its revisions from 0 too.
        if (forShop.get() !== shop || wanted != key) {
            val since = now - 30 * DAY_MS
            val used = shop.storeEntries().filter { it.type == type && it.date >= since }
                .flatMap { e -> e.lines.map { it.itemId } }.groupingBy { it }.eachCount()
            items = shop.items.filter { it.storeId == storeId && !it.archived }.sortedByName { it.name }
                .sortedByDescending { used[it.id] ?: 0 }
            key = wanted
            forShop = java.lang.ref.WeakReference(shop)
        }
        return items
    }

    private const val DAY_MS = 86_400_000L
}

@Composable
private fun PickerTopBar(
    q: String,
    onQ: (String) -> Unit,
    scan: () -> Unit,
    onBack: () -> Unit,
    onAddItem: () -> Unit,
    counter: Boolean,
    onCounter: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Brand).statusBarsPadding().padding(bottom = Space.Xs)) {
        Row(
            Modifier.padding(start = Space.Xs, end = Space.Xs, top = Space.S),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, t("Back"), tint = OnBrand)
            }
            SearchBox(q, onQ, t("Search item name, barcode, code"), Modifier.weight(1f), onScan = scan)
            IconButton(onClick = onCounter) {
                if (counter) {
                    Icon(Icons.AutoMirrored.Filled.ViewList, t("Show as a list"), tint = OnBrand)
                } else {
                    Icon(Icons.Default.GridView, t("Counter mode"), tint = OnBrand)
                }
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.L, vertical = Space.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(t("Select items"), fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
        TextButton(onClick = onAddItem) {
            Icon(Icons.Default.Add, null)
            Text(t("Add new item"))
        }
    }
    HorizontalDivider()
}

/** Only digits and one decimal point. */
private fun decimal(s: String): String {
    val d = s.filter { it.isDigit() || it == '.' }
    val dot = d.indexOf('.')
    return if (dot < 0) d else d.substring(0, dot + 1) + d.substring(dot + 1).replace(".", "")
}

/**
 * One item in the list (A5): photo or icon, name, stock and price, and a + that adds one and turns into − n +. A tap
 * on the row (or on the number) opens its quantity and price to type, for half a kilo or a price just for this bill.
 */
@Composable
private fun PickerItemRow(
    item: Item,
    stock: Double,
    usualPrice: Double,
    inBill: Boolean,
    qty: String,
    price: String,
    onQty: (String) -> Unit,
    onPrice: (String) -> Unit,
) {
    var typing by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    val n = num(qty)
    Row(
        Modifier.fillMaxWidth().background(if (n > 0) BrandSoft else Surface2)
            .clickable(onClickLabel = t("Type quantity and price")) { typing = true }
            .padding(start = Space.L, end = Space.S, top = Space.S, bottom = Space.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ItemThumb(item, 40)
        Spacer(Modifier.width(Space.M))
        Column(Modifier.weight(1f)) {
            Text(
                item.name,
                fontWeight = FontWeight.SemiBold,
                style = SbType.Body,
                color = Ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val shownPrice = price.takeIf { it.isNotBlank() }?.let { num(it) } ?: usualPrice
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t("Stock: {0}", "${stock.q()} ${item.unit}"),
                    style = SbType.Caption,
                    color = if (stock <= 0.0) OutRed else TextMuted,
                )
                Text(" · ${money(shownPrice)}", style = SbType.Caption, color = Ink)
                if (inBill) {
                    Text(" · ", style = SbType.Caption, color = TextMuted)
                    Icon(Icons.Default.CheckCircle, null, tint = InGreen, modifier = Modifier.size(IconSize.Small))
                    Text(" " + t("In bill"), style = SbType.Caption, color = InGreen)
                }
            }
        }
        if (n > 0) {
            IconButton(onClick = {
                haptics.tick()
                onQty((n - 1).coerceAtLeast(0.0).q())
            }) { Icon(Icons.Default.RemoveCircleOutline, t("Less") + ": " + item.name, tint = Brand) }
            Text(
                n.q(),
                Modifier.widthIn(min = Space.Xxl).clickable { typing = true },
                style = SbType.Title,
                fontWeight = FontWeight.Bold,
                color = Ink,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        IconButton(onClick = {
            haptics.tick()
            onQty((n + 1).q())
        }, Modifier.testTag("add-${item.id}")) {
            Icon(
                if (n > 0) Icons.Default.AddCircleOutline else Icons.Default.AddCircle,
                t(if (n > 0) "More" else "Add one") + ": " + item.name,
                tint = Brand,
                modifier = Modifier.size(if (n > 0) IconSize.Large else 32.dp),
            )
        }
    }
    HorizontalDivider(color = Hairline)
    if (typing) {
        PickerTypeDialog(item, qty, price, usualPrice, onDismiss = { typing = false }) { q, p ->
            onQty(q)
            onPrice(p)
            typing = false
        }
    }
}

/** The quantity and (for this bill only) the price of one item, typed. */
@Composable
private fun PickerTypeDialog(
    item: Item,
    qty: String,
    price: String,
    usualPrice: Double,
    onDismiss: () -> Unit,
    onDone: (String, String) -> Unit,
) {
    var q by remember { mutableStateOf(qty) }
    var p by remember { mutableStateOf(price) }
    val per = "/ ${item.unit}"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                PickerNumberField(q, { q = decimal(it) }, t("Quantity"), per, null, Modifier.fillMaxWidth())
                PickerNumberField(
                    p,
                    { p = decimal(it) },
                    t("Price") + " " + money(usualPrice),
                    per,
                    money(usualPrice),
                    Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onDone(q, p) }) { Text(t("Done")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

@Composable
private fun PickerNumberField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    suffix: String,
    placeholder: String?,
    modifier: Modifier,
) {
    OutlinedTextField(
        value,
        onChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        placeholder = placeholder?.let { { Text(it, color = TextMuted) } },
        suffix = { Text(suffix, color = TextMuted, style = SbType.Caption) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        shape = Corners.Small,
        modifier = modifier,
        colors = fieldColors(),
    )
}

/** The button that stays at the bottom: "Add 2 items · ₹415", with the count bumping as items are added (A5). */
@Composable
private fun PickerTotalBar(total: Double, count: Int, onAdd: () -> Unit) {
    val bump = remember { androidx.compose.animation.core.Animatable(1f) }
    val still = LocalReducedMotion.current
    LaunchedEffect(count) {
        if (count > 0 && !still) {
            bump.snapTo(BUMP)
            bump.animateTo(1f, Motion.enter(Motion.STANDARD))
        }
    }
    Box(Modifier.fillMaxWidth().background(Surface2).navigationBarsPadding().padding(Space.M)) {
        Button(onClick = onAdd, enabled = count > 0, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            if (count > 0) {
                Text(
                    count.toString(),
                    Modifier.graphicsLayer {
                        scaleX = bump.value
                        scaleY = bump.value
                    }.background(OnBrand, CircleShape).padding(horizontal = Space.S),
                    color = Brand,
                    fontWeight = FontWeight.Bold,
                    style = SbType.Label,
                )
                Spacer(Modifier.width(Space.S))
            }
            Text(
                tn(count, "Add {0} item", "Add {0} items") + if (count > 0) " · " + money(total) else "",
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val BUMP = 1.25f

/**
 * Counter mode (B3): big tiles, the most used first. A tap on a tile adds one; once it is in the bill its count shows
 * on it with a big minus to take one away.
 */
@Composable
private fun CounterGrid(
    items: List<Item>,
    stock: Map<String, Double>,
    usual: (Item) -> Double,
    qty: MutableMap<String, String>,
    modifier: Modifier,
) {
    LazyVerticalGrid(
        GridCells.Adaptive(112.dp),
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(Space.S),
        horizontalArrangement = Arrangement.spacedBy(Space.S),
        verticalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        gridItems(items, key = { it.id }) { i ->
            val n = num(qty[i.id] ?: "")
            CounterTile(
                item = i,
                stock = stock[i.id] ?: 0.0,
                price = usual(i),
                count = n,
                onAdd = { qty[i.id] = (n + 1).q() },
                onLess = { qty[i.id] = (n - 1).coerceAtLeast(0.0).q() },
            )
        }
    }
}

@Composable
private fun CounterTile(
    item: Item,
    stock: Double,
    price: Double,
    count: Double,
    onAdd: () -> Unit,
    onLess: () -> Unit,
) {
    val picked = count > 0
    Column(
        Modifier.fillMaxWidth().clip(Corners.Card)
            .background(if (picked) BrandSoft else MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClickLabel = t("Add one")) { onAdd() }
            .testTag("tile-${item.id}")
            .padding(Space.S),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            ItemThumb(item, 40)
            Spacer(Modifier.weight(1f))
            if (picked) {
                Text(
                    count.q(),
                    fontWeight = FontWeight.ExtraBold,
                    style = SbType.Title,
                    color = OnBrand,
                    modifier = Modifier.background(Brand, Corners.Small).padding(horizontal = Space.S),
                )
            } else if (item.code.isNotBlank()) {
                Text(item.code, style = SbType.Caption, color = TextMuted, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(Space.Xs))
        Text(
            item.name,
            fontWeight = FontWeight.SemiBold,
            style = SbType.Body,
            color = Ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            minLines = 2,
        )
        Text(money(price), style = SbType.BodySmall, color = Ink)
        Text(
            t("Stock: {0}", "${stock.q()} ${item.unit}"),
            style = SbType.Caption,
            color = if (stock <= 0.0) OutRed else TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (picked) {
            FilledTonalButton(
                onClick = onLess,
                modifier = Modifier.fillMaxWidth().padding(top = Space.Xs).height(48.dp),
                contentPadding = PaddingValues(0.dp),
            ) { Icon(Icons.Default.Remove, t("Less") + ": " + item.name) }
        }
    }
}
