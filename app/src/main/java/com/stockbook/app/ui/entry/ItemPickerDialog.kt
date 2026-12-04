@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.*

/**
 * Choosing items for a bill on a full screen: every item shows its stock and has its own quantity and price boxes
 * (the usual price is shown; type another to change it for this bill), with the total at the bottom. Items used most
 * on this kind of bill in the last 30 days come first. Scanning a barcode adds one of that item.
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
    val filtered = all.filter { q.isBlank() || it.name.contains(q, true) || it.barcode.contains(q) }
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
            PickerTopBar(q, { q = it }, scan, leave, onAddItem)
            if (all.isEmpty()) {
                Text(
                    t("No items available. Please add items in this store."),
                    color = TextMuted,
                    modifier = Modifier.padding(16.dp),
                )
            }
            LazyColumn(Modifier.weight(1f)) {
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
            PickerTotalBar(total, picked.size) {
                onDone(picked)
                onDismiss()
            }
        }
    }
}

/** The items with a quantity typed, with the price typed for them (null when left at the usual price). */
private fun picked(all: List<Item>, qty: Map<String, String>, price: Map<String, String>): List<PickedItem> =
    all.mapNotNull { i ->
        val n = num(qty[i.id] ?: "")
        if (n > 0) PickedItem(i, n, price[i.id]?.takeIf { it.isNotBlank() }?.let { num(it) }) else null
    }

/** This store's items, those used most on this kind of bill in the last 30 days first, then by name. */
@Composable
private fun rememberPickerItems(shop: ShopQueries, storeId: String, type: EntryType): List<Item> {
    val used = remember(storeId, type) {
        val since = System.currentTimeMillis() - 30 * 86_400_000L
        shop.storeEntries().filter { it.type == type && it.date >= since }
            .flatMap { e -> e.lines.map { it.itemId } }.groupingBy { it }.eachCount()
    }
    return shop.items.filter { it.storeId == storeId && !it.archived }
        .sortedWith(compareByDescending<Item> { used[it.id] ?: 0 }.thenBy { it.name.lowercase() })
}

@Composable
private fun PickerTopBar(
    q: String,
    onQ: (String) -> Unit,
    scan: () -> Unit,
    onBack: () -> Unit,
    onAddItem: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Brand).statusBarsPadding().padding(bottom = 4.dp)) {
        Row(Modifier.padding(start = 4.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, t("Back"), tint = OnBrand)
            }
            SearchBox(q, onQ, t("Search item name, barcode"), Modifier.weight(1f), onScan = scan)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.name,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
                color = Ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (inBill) {
                Icon(Icons.Default.CheckCircle, null, tint = InGreen, modifier = Modifier.size(16.dp))
                Text(" " + t("In bill"), fontSize = 12.sp, color = InGreen)
            }
        }
        Text(
            t("Stock: {0}", "${stock.q()} ${item.unit}"),
            fontSize = 13.sp,
            color = if (stock <= 0.0) OutRed else TextMuted,
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onQty((num(qty) - 1).coerceAtLeast(0.0).q()) }, Modifier.size(48.dp)) {
                Icon(Icons.Default.Remove, t("Less"))
            }
            PickerNumberField(qty, { onQty(decimal(it)) }, t("Quantity"), per, null, Modifier.weight(1f))
            IconButton(onClick = { onQty((num(qty) + 1).q()) }, Modifier.size(48.dp).testTag("add-${item.id}")) {
                Icon(Icons.Default.Add, t("More"))
            }
        }
        Spacer(Modifier.height(6.dp))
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
        suffix = { Text(suffix, color = TextMuted, fontSize = 12.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier,
    )
}

@Composable
private fun PickerTotalBar(total: Double, count: Int, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(BrandSoft).navigationBarsPadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("Total amount"), fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
            AmountText(money(total), fontSize = 18.sp, color = Ink)
        }
        Spacer(Modifier.height(10.dp))
        Button(onClick = onAdd, enabled = count > 0, modifier = Modifier.fillMaxWidth().height(50.dp)) {
            Text(tn(count, "Add {0} item", "Add {0} items"), fontWeight = FontWeight.Bold)
        }
    }
}
