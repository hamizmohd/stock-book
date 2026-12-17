@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*

/** The line's amount before tax and its tax, after the line discount. */
private fun lineAmounts(ls: LineState): Pair<Double, Double> {
    val gross = num(ls.qty) * num(ls.price) * (1 - num(ls.disc).coerceIn(0.0, 100.0) / 100)
    val taxable = if (ls.incl) gross / (1 + (ls.gst + ls.cess) / 100) else gross
    return taxable to taxable * (ls.gst + ls.cess) / 100
}

/** Something on this line still has to be filled in, so it can't be folded into a short row. */
internal fun needsInput(item: Item, ls: LineState, type: EntryType): Boolean {
    val serials = ls.serials.split(',', '\n').count { it.isNotBlank() }
    return num(ls.qty) <= 0 || num(ls.price) <= 0 ||
        (item.trackBatch && type.stockSign != 0 && ls.batch.isBlank()) ||
        (item.trackSerial && type.stockSign != 0 && serials.toDouble() != num(ls.qty) + num(ls.free))
}

@Composable
internal fun LineCard(
    item: Item,
    ls: LineState,
    stock: Double,
    type: EntryType,
    onRemove: () -> Unit,
    past: com.stockbook.app.data.ledger.PastPrices? = null,
    partyName: String? = null,
) {
    val unit = if (ls.useSec && item.hasSecUnit) item.secUnit else item.unit
    if (ls.short && !needsInput(item, ls, type)) {
        ShortLine(item, ls, unit, onRemove)
        return
    }
    InfoCard(Modifier.fillMaxWidth()) {
        LineHeader(item, stock, canFold = ls.foldable && !needsInput(item, ls, type), onFold = {
            ls.short = true
        }, onRemove)
        QtyPriceRow(ls, unit)
        if (past != null) PastPriceChips(item, ls, past, partyName, type.priceKind == PriceKind.SALE)
        LineExtras(item, ls, freeQty = type.usesParty)
        LineTracking(item, ls, type.stockSign)
        if (num(ls.qty) <= 0) {
            Text(t("Quantity can't be empty, this item will not be saved"), style = SbType.Caption, color = OutRed)
        }
    }
}

/**
 * A5: discount, free pieces and "price incl. GST" wait behind "Discount and more", unless one is already set; then
 * the units and the line's total.
 */
@Composable
private fun LineExtras(item: Item, ls: LineState, freeQty: Boolean) {
    val extras = num(ls.disc) > 0 || num(ls.free) > 0 || ls.incl
    var more by rememberSaveable { mutableStateOf(extras) }
    if (more || extras) DiscountRow(ls, freeQty = freeQty)
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (item.hasSecUnit) UnitChips(item, ls)
        if (!more && !extras) {
            TextButton(onClick = { more = true }, contentPadding = PaddingValues(horizontal = Space.S)) {
                Text(t("Discount and more"))
                Icon(Icons.Default.ExpandMore, null, Modifier.size(IconSize.Medium))
            }
        }
        Spacer(Modifier.weight(1f))
        LineTotal(ls)
    }
}

/** Batch and serial numbers, for items that track them, on lines that move stock in ([sign] > 0) or out. */
@Composable
private fun LineTracking(item: Item, ls: LineState, sign: Int) {
    val shop = LocalContext.current.container.shop
    if (item.trackBatch && sign > 0) BatchInFields(ls)
    if (item.trackBatch && sign < 0) BatchOutChips(ls, shop.batches(item))
    if (item.trackSerial && sign != 0) SerialInput(ls, if (sign < 0) shop.serialsInStock(item.id) else emptyList())
}

/** Quantity with − and + buttons, and the price for the unit in use. */
@Composable
private fun QtyPriceRow(ls: LineState, unit: String) {
    val haptics = rememberHaptics()
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = {
            haptics.tick()
            ls.qty = (num(ls.qty) - 1).coerceAtLeast(0.0).q()
        }) { Icon(Icons.Default.RemoveCircleOutline, t("Less")) }
        Field(ls.qty, { ls.qty = it }, t("Qty"), Modifier.weight(1f), number = true)
        IconButton(onClick = {
            haptics.tick()
            ls.qty = (num(ls.qty) + 1).q()
        }) { Icon(Icons.Default.AddCircleOutline, t("More")) }
        Field(ls.price, { ls.price = it }, "Price/$unit", Modifier.weight(1.2f), number = true)
    }
}

/** Discount, free pieces ([freeQty]: bills with a party only) and whether the price includes GST. */
@Composable
private fun DiscountRow(ls: LineState, freeQty: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S), verticalAlignment = Alignment.CenterVertically) {
        Field(ls.disc, { ls.disc = it }, t("Disc %"), Modifier.width(96.dp), number = true)
        // Scheme pieces ("10 + 1 free"): they move stock, not money. Bills with a party only.
        if (freeQty) Field(ls.free, { ls.free = it }, t("Free qty"), Modifier.width(96.dp), number = true)
        if (ls.gst > 0) {
            FilterChip(selected = ls.incl, onClick = {
                ls.incl = !ls.incl
            }, label = { Text(t("Price incl. GST")) })
        }
    }
}

/** The item's name and stock, the fold-away tick (when nothing more is needed) and remove. */
@Composable
private fun LineHeader(item: Item, stock: Double, canFold: Boolean, onFold: () -> Unit, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                t("Stock: {0}", "${stock.q()} ${item.unit}"),
                style = SbType.Caption,
                color = if (isLow(item, stock)) OutRed else TextMuted,
            )
        }
        if (canFold) {
            IconButton(onClick = onFold) { Icon(Icons.Default.Check, t("Done"), tint = Brand) }
        }
        IconButton(onClick = onRemove) { Icon(Icons.Default.Close, t("Remove"), tint = TextMuted) }
    }
}

/** Main unit or second unit; switching converts the quantity and price typed so far. */
@Composable
private fun UnitChips(item: Item, ls: LineState) {
    FilterChip(selected = !ls.useSec, onClick = {
        if (ls.useSec) {
            ls.qty = (num(ls.qty) / item.conversion).exact()
            ls.price = (num(ls.price) * item.conversion).exact()
            ls.useSec = false
        }
    }, label = { Text(item.unit) })
    Spacer(Modifier.width(Space.Xs))
    FilterChip(selected = ls.useSec, onClick = {
        if (!ls.useSec) {
            ls.qty = (num(ls.qty) * item.conversion).exact()
            ls.price = (num(ls.price) / item.conversion).exact()
            ls.useSec = true
        }
    }, label = { Text(item.secUnit) })
}

/** The line's amount with the GST (and cess) in it, and the discount given. */
@Composable
private fun LineTotal(ls: LineState) {
    val (taxable, tax) = lineAmounts(ls)
    Column(horizontalAlignment = Alignment.End) {
        Text(money(taxable + tax), fontWeight = FontWeight.SemiBold)
        if (ls.gst > 0) {
            val cess = if (ls.cess > 0) " + " + t("{0}% cess", ls.cess.q()) else ""
            Text(t("incl. {0}% GST", ls.gst.q()) + cess + " ${money(tax)}", style = SbType.Caption, color = TextMuted)
        }
        if (num(ls.disc) > 0) {
            Text(t("after {0}% discount", num(ls.disc).q()), style = SbType.Caption, color = TextMuted)
        }
    }
}

/** Goods coming in: the batch number and its expiry date. */
@Composable
private fun BatchInFields(ls: LineState) {
    var pickExp by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Field(ls.batch, { ls.batch = it }, t("Batch no. *"), Modifier.weight(1f))
        PickField(
            t("Expiry"),
            if (ls.expiry > 0) ls.expiry.dateStr() else "Set date",
            Modifier.weight(1f),
        ) { pickExp = true }
    }
    if (pickExp) {
        DatePick(
            if (ls.expiry > 0) ls.expiry else System.currentTimeMillis(),
            { pickExp = false },
        ) { ls.expiry = it }
    }
}

/** Goods going out: the batches in stock (earliest expiry first) to take from, with warnings. */
@Composable
private fun BatchOutChips(ls: LineState, batches: List<com.stockbook.app.data.ledger.Batch>) {
    val bs = batches.filter { it.qty > 0.0001 || it.name == ls.batch }
    Text(t("Batch (earliest expiry first)"), style = SbType.Caption, color = TextMuted)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.Xs)) {
        bs.forEach { b ->
            val expired = b.expiry in 1 until System.currentTimeMillis()
            FilterChip(
                selected = ls.batch == b.name,
                onClick = {
                    ls.batch = b.name
                    ls.expiry = b.expiry
                },
                label = {
                    Text(
                        b.name.ifBlank { "No batch" } + " · ${b.qty.q()}" +
                            (if (b.expiry > 0) " · exp ${b.expiry.dateStr()}" else ""),
                        color = if (expired) OutRed else Color.Unspecified,
                    )
                },
            )
        }
        if (bs.isEmpty()) Text(t("No batch in stock"), style = SbType.Caption, color = OutRed)
    }
    bs.firstOrNull { it.name == ls.batch }?.let { b ->
        if (b.expiry in 1 until System.currentTimeMillis()) {
            Text(t("This batch has expired"), style = SbType.Caption, color = OutRed)
        }
        if (num(ls.qty) > b.qty + 1e-9) {
            Text(t("Only {0} left in this batch", b.qty.q()), style = SbType.Caption, color = Amber)
        }
    }
}

/** Serial numbers / IMEIs typed or (going out) tapped from those in stock, and how many are still needed. */
@Composable
private fun SerialInput(ls: LineState, inStock: Collection<String>) {
    Field(ls.serials, { ls.serials = it }, t("Serial no. / IMEI (comma or new line)"), singleLine = false)
    val entered = ls.serials.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    val free = inStock.filter { it !in entered }
    if (free.isNotEmpty()) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Space.Xs),
        ) {
            free.take(30).forEach { sn ->
                AssistChip(onClick = {
                    ls.serials = (entered + sn).joinToString(", ")
                }, label = { Text(sn) })
            }
        }
    }
    Text(
        t("{0} of {1} entered", entered.size, (num(ls.qty) + num(ls.free)).q()),
        style = SbType.Caption,
        color = if (entered.size.toDouble() == num(ls.qty) + num(ls.free)) TextMuted else Amber,
    )
}

/** A line already filled in from the item picker: name, qty × price and amount; tap it (or the pencil) to change it. */
@Composable
private fun ShortLine(item: Item, ls: LineState, unit: String, onRemove: () -> Unit) {
    val (taxable, tax) = lineAmounts(ls)
    val details = buildList {
        add("${num(ls.qty).q()} $unit × ${money(num(ls.price))}")
        if (num(ls.free) > 0) add(t("{0} free", "${num(ls.free).q()} $unit"))
        if (num(ls.disc) > 0) add(t("after {0}% discount", num(ls.disc).q()))
        if (ls.gst > 0) add(t("incl. {0}% GST", ls.gst.q()))
    }.joinToString(" · ")
    InfoCard(Modifier.fillMaxWidth().clickable { ls.short = false }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(details, style = SbType.Caption, color = TextMuted)
            }
            Text(money(taxable + tax), fontWeight = FontWeight.SemiBold)
            IconButton(onClick = { ls.short = false }) { Icon(Icons.Default.Edit, t("Edit"), tint = Brand) }
            IconButton(onClick = onRemove) { Icon(Icons.Default.Close, t("Remove"), tint = TextMuted) }
        }
    }
}

/**
 * The party's last price and the item's latest prices on earlier bills, as chips: tapping one puts that price on the
 * line (in the line's unit, and with GST when the price is typed with GST).
 */
@Composable
private fun PastPriceChips(
    item: Item,
    ls: LineState,
    past: com.stockbook.app.data.ledger.PastPrices,
    partyName: String?,
    sale: Boolean,
) {
    if (past.forParty == null && past.recent.isEmpty()) return
    fun shown(p: Double): Double {
        var x = if (ls.useSec && item.hasSecUnit) p / item.conversion else p
        if (ls.incl && ls.gst + ls.cess > 0) x *= 1 + (ls.gst + ls.cess) / 100
        return Math.rint(x * 100) / 100
    }
    Text(t(if (sale) "Earlier sale prices" else "Earlier purchase prices"), style = SbType.Caption, color = TextMuted)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.Xs)) {
        past.forParty?.let { p ->
            AssistChip(
                onClick = { ls.price = shown(p.price).exact() },
                label = { Text(t("{0} last: {1}", partyName ?: "", money(shown(p.price))) + " · ${p.date.dateStr()}") },
                leadingIcon = { Icon(Icons.Default.Person, null, Modifier.size(16.dp)) },
            )
        }
        past.recent.forEach { p ->
            AssistChip(
                onClick = { ls.price = shown(p.price).exact() },
                label = { Text("${money(shown(p.price))} · ${p.date.dateStr()}") },
            )
        }
    }
}
