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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

/**
 * Choosing items for a bill on a full screen: every item shows its stock and has its own quantity and price boxes
 * (the usual price is shown; type another to change it for this bill), with the total at the bottom. Items used most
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
    var q by remember { mutableStateOf("") }
    val qty = remember { mutableStateMapOf<String, String>() }
    val price = remember { mutableStateMapOf<String, String>() }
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
    fun usual(i: Item) = defaultPrice(shop, i, type, party)
    val picked = picked(all, qty, price)
    val total = picked.sumOf { it.qty * (it.price ?: usual(it.item)) }
    // Back (or the arrow) with quantities typed asks first: one tap shouldn't throw away a long list.
    var askDiscard by remember { mutableStateOf(false) }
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
            PickerTopBar(q, { q = it }, scan, leave, onAddItem, counter) {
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
                CounterGrid(filtered, stock, ::usual, qty, Modifier.weight(1f))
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

/** The items with a quantity typed, with the price typed for them (null when left at the usual price). */
private fun picked(all: List<Item>, qty: Map<String, String>, price: Map<String, String>): List<PickedItem> =
    all.mapNotNull { i ->
        val n = num(qty[i.id] ?: "")
        if (n > 0) PickedItem(i, n, price[i.id]?.takeIf { it.isNotBlank() }?.let { num(it) }) else null
    }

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
    val per = "/ ${item.unit}"
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.L, vertical = Space.M)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.name,
                fontWeight = FontWeight.SemiBold,
                style = SbType.Title,
                color = Ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (inBill) {
                Icon(Icons.Default.CheckCircle, null, tint = InGreen, modifier = Modifier.size(16.dp))
                Text(" " + t("In bill"), style = SbType.Caption, color = InGreen)
            }
        }
        Text(
            t("Stock: {0}", "${stock.q()} ${item.unit}"),
            style = SbType.BodySmall,
            color = if (stock <= 0.0) OutRed else TextMuted,
        )
        Spacer(Modifier.height(Space.Xs))
        val haptics = rememberHaptics()
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                haptics.tick()
                onQty((num(qty) - 1).coerceAtLeast(0.0).q())
            }, Modifier.size(48.dp)) {
                Icon(Icons.Default.Remove, t("Less"))
            }
            PickerNumberField(qty, { onQty(decimal(it)) }, t("Quantity"), per, null, Modifier.weight(1f))
            IconButton(onClick = {
                haptics.tick()
                onQty((num(qty) + 1).q())
            }, Modifier.size(48.dp).testTag("add-${item.id}")) {
                Icon(Icons.Default.Add, t("More"))
            }
        }
        Spacer(Modifier.height(Space.Xs))
        PickerNumberField(
            price,
            { onPrice(decimal(it)) },
            t("Price") + " " + money(usualPrice),
            per,
            money(usualPrice),
            Modifier.fillMaxWidth(),
        )
    }
    HorizontalDivider()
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

@Composable
private fun PickerTotalBar(total: Double, count: Int, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(BrandSoft).navigationBarsPadding().padding(Space.L)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("Total amount"), fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
            AmountText(money(total), style = SbType.Title, color = Ink)
        }
        Spacer(Modifier.height(Space.S))
        Button(onClick = onAdd, enabled = count > 0, modifier = Modifier.fillMaxWidth().height(50.dp)) {
            Text(tn(count, "Add {0} item", "Add {0} items"), fontWeight = FontWeight.Bold)
        }
    }
}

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
                modifier = Modifier.fillMaxWidth().padding(top = Space.Xs).height(44.dp),
                contentPadding = PaddingValues(0.dp),
            ) { Icon(Icons.Default.Remove, t("Less")) }
        }
    }
}
