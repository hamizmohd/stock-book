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
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*

@Composable
internal fun LineCard(item: Item, ls: LineState, stock: Double, type: EntryType, onRemove: () -> Unit) {
    val shop = LocalContext.current.container.shop
    val unit = if (ls.useSec && item.hasSecUnit) item.secUnit else item.unit
    InfoCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    t("Stock: {0}", "${stock.q()} ${item.unit}"),
                    fontSize = 12.sp,
                    color = if (isLow(item, stock)) OutRed else TextMuted,
                )
            }
            IconButton(onClick = onRemove) { Icon(Icons.Default.Close, "Remove", tint = TextMuted) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                ls.qty = (num(ls.qty) - 1).coerceAtLeast(0.0).q()
            }) { Icon(Icons.Default.RemoveCircleOutline, "Less") }
            Field(ls.qty, { ls.qty = it }, t("Qty"), Modifier.weight(1f), number = true)
            IconButton(onClick = { ls.qty = (num(ls.qty) + 1).q() }) { Icon(Icons.Default.AddCircleOutline, "More") }
            Field(ls.price, { ls.price = it }, "Price/$unit", Modifier.weight(1.2f), number = true)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Field(ls.disc, { ls.disc = it }, t("Disc %"), Modifier.width(96.dp), number = true)
            if (ls.gst > 0) {
                FilterChip(selected = ls.incl, onClick = {
                    ls.incl = !ls.incl
                }, label = { Text(t("Price incl. GST")) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.hasSecUnit) {
                FilterChip(selected = !ls.useSec, onClick = {
                    if (ls.useSec) {
                        ls.qty = (num(ls.qty) / item.conversion).exact()
                        ls.price = (num(ls.price) * item.conversion).exact()
                        ls.useSec = false
                    }
                }, label = { Text(item.unit) })
                Spacer(Modifier.width(6.dp))
                FilterChip(selected = ls.useSec, onClick = {
                    if (!ls.useSec) {
                        ls.qty = (num(ls.qty) * item.conversion).exact()
                        ls.price = (num(ls.price) / item.conversion).exact()
                        ls.useSec = true
                    }
                }, label = { Text(item.secUnit) })
            }
            Spacer(Modifier.weight(1f))
            val gross = num(ls.qty) * num(ls.price) * (1 - num(ls.disc).coerceIn(0.0, 100.0) / 100)
            val taxable = if (ls.incl) gross / (1 + (ls.gst + ls.cess) / 100) else gross
            val tax = taxable * (ls.gst + ls.cess) / 100
            Column(horizontalAlignment = Alignment.End) {
                Text(money(taxable + tax), fontWeight = FontWeight.SemiBold)
                if (ls.gst > 0) {
                    Text(
                        t("incl. {0}% GST", ls.gst.q()) + (
                            if (ls.cess > 0) {
                                " + " + t(
                                    "{0}% cess",
                                    ls.cess.q(),
                                )
                            } else {
                                ""
                            }
                            ) + " ${money(tax)}",
                        fontSize = 11.sp,
                        color = TextMuted,
                    )
                }
                if (num(ls.disc) > 0) {
                    Text(t("after {0}% discount", num(ls.disc).q()), fontSize = 11.sp, color = TextMuted)
                }
            }
        }
        if (item.trackBatch && type.stockSign > 0) {
            var pickExp by remember { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
        if (item.trackBatch && type.stockSign < 0) {
            val bs = shop.batches(item).filter { it.qty > 0.0001 || it.name == ls.batch }
            Text(t("Batch (earliest expiry first)"), fontSize = 12.sp, color = TextMuted)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                if (bs.isEmpty()) Text(t("No batch in stock"), fontSize = 12.sp, color = OutRed)
            }
            bs.firstOrNull { it.name == ls.batch }?.let { b ->
                if (b.expiry in
                    1 until System.currentTimeMillis()
                ) {
                    Text(t("This batch has expired"), fontSize = 12.sp, color = OutRed)
                }
                if (num(ls.qty) > b.qty + 1e-9) {
                    Text(t("Only {0} left in this batch", b.qty.q()), fontSize = 12.sp, color = Amber)
                }
            }
        }
        if (item.trackSerial && type.stockSign != 0) {
            Field(ls.serials, { ls.serials = it }, t("Serial no. / IMEI (comma or new line)"), singleLine = false)
            val entered = ls.serials.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (type.stockSign < 0) {
                val free = shop.serialsInStock(item.id).filter { it !in entered }
                if (free.isNotEmpty()) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        free.take(30).forEach { sn ->
                            AssistChip(onClick = {
                                ls.serials = (entered + sn).joinToString(", ")
                            }, label = { Text(sn) })
                        }
                    }
                }
            }
            Text(
                t("{0} of {1} entered", entered.size, num(ls.qty).q()),
                fontSize = 11.sp,
                color = if (entered.size.toDouble() == num(ls.qty)) TextMuted else Amber,
            )
        }
        if (num(ls.qty) <= 0) {
            Text(t("Quantity can't be empty, this item will not be saved"), fontSize = 11.sp, color = OutRed)
        }
    }
}
