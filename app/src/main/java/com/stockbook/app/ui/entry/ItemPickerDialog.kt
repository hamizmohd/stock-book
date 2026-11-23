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
internal fun ItemPickerDialog(
    type: EntryType,
    storeId: String,
    stock: Map<String, Double>,
    already: Set<String>,
    party: Party?,
    onDismiss: () -> Unit,
    onAddItem: () -> Unit,
    onDone: (List<Pair<Item, Double>>) -> Unit,
) {
    val ctx = LocalContext.current
    var q by remember { mutableStateOf("") }
    val chosen = remember { mutableStateMapOf<String, Double>() }
    val shop = LocalContext.current.container.shop
    // Items used most on this kind of bill in the last 30 days come first; the rest by name.
    val used = remember(storeId, type) {
        val since = System.currentTimeMillis() - 30 * 86_400_000L
        shop.storeEntries().filter { it.type == type && it.date >= since }
            .flatMap { e -> e.lines.map { it.itemId } }.groupingBy { it }.eachCount()
    }
    val all = shop.items.filter { it.storeId == storeId }
        .sortedWith(compareByDescending<Item> { used[it.id] ?: 0 }.thenBy { it.name.lowercase() })
    val scan = rememberScanner { code ->
        val m = all.firstOrNull { it.barcode == code }
        if (m != null) {
            chosen[m.id] = (chosen[m.id] ?: 0.0) + 1
            toast(ctx, t("{0} added", m.name))
        } else {
            toast(ctx, t("No item with barcode {0}", code))
        }
    }
    val filtered = all.filter { q.isBlank() || it.name.contains(q, true) || it.barcode.contains(q) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Select items")) },
        text = {
            Column {
                SearchBox(q, { q = it }, t("Search item name, barcode"), onScan = scan)
                TextButton(onClick = onAddItem) {
                    Icon(Icons.Default.Add, null)
                    Text(t("Add new item"))
                }
                if (all.isEmpty()) Text(t("No items available. Please add items in this store."), color = TextMuted)
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(filtered, key = { it.id }) { i ->
                        val c = chosen[i.id] ?: 0.0
                        Row(
                            Modifier.fillMaxWidth().clickable { chosen[i.id] = c + 1 }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    i.name + if (i.id in
                                        already
                                    ) {
                                        "  ✓"
                                    } else {
                                        ""
                                    },
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    t(
                                        "Stock {0}",
                                        "${(stock[i.id] ?: 0.0).q()} ${i.unit}",
                                    ) +
                                        " • ${money(defaultPrice(shop, i, type, party))}",
                                    fontSize = 12.sp,
                                    color = TextMuted,
                                )
                            }
                            if (c > 0) {
                                IconButton(onClick = {
                                    if (c <= 1) {
                                        chosen.remove(i.id)
                                    } else {
                                        chosen[i.id] = c - 1
                                    }
                                }) { Icon(Icons.Default.RemoveCircleOutline, "Less") }
                                Text(
                                    c.q(),
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.widthIn(min = 24.dp),
                                )
                                IconButton(onClick = {
                                    chosen[i.id] = c + 1
                                }) { Icon(Icons.Default.AddCircleOutline, "More") }
                            } else {
                                Icon(Icons.Default.AddCircleOutline, "Add", tint = Brand)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.isNotEmpty(), onClick = {
                onDone(chosen.mapNotNull { (id, q) -> all.firstOrNull { it.id == id }?.let { it to q } })
                onDismiss()
            }) { Text(tn(chosen.size, "Add {0} item", "Add {0} items")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
