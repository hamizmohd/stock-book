@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.*
import com.stockbook.app.util.*

// ======================= Barcode labels =======================

/** Pick items and how many labels of each; makes an A4 sheet of barcode labels (3 × 8, standard sticker paper). */
@Composable
fun LabelsScreen(nav: NavController) {
    val ctx = LocalContext.current
    val copies = remember { mutableStateMapOf<String, Int>() }
    var q by remember { mutableStateOf("") }
    var showPrice by remember { mutableStateOf(true) }
    val stock = Db.stockMap()
    val list = Db.storeItems().filter {
        q.isBlank() || it.name.contains(q, true) || it.barcode.contains(q)
    }.sortedBy { it.name.lowercase() }
    Scaffold(
        topBar = {
            BackBar(t("Barcode labels"), { nav.back() }, subtitle = tn(copies.values.sum(), "{0} label", "{0} labels"))
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(12.dp)) {
                CheckRow(showPrice, { showPrice = it }, t("Show sale price / MRP on labels"))
                Button(onClick = {
                    val chosen = copies.filterValues { it > 0 }.mapNotNull { (id, n) -> Db.item(id)?.let { it to n } }
                    if (chosen.isEmpty()) {
                        toast(ctx, t("Choose items first"))
                        return@Button
                    }
                    val withCodes = chosen.map { (i, n) ->
                        Labels.ensureBarcode(i) to n
                    }.filter { it.first.barcode.isNotBlank() }
                    if (withCodes.isEmpty()) {
                        toast(ctx, t("Choose items first"))
                        return@Button
                    }
                    openFile(ctx, "application/pdf") { Labels.pdf(ctx, withCodes, showPrice) }
                }, Modifier.fillMaxWidth().height(52.dp)) { Text(t("Make labels PDF")) }
            }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            item {
                SearchBox(q, { q = it }, t("Search items"))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AssistChip(onClick = {
                        list.forEach { copies[it.id] = maxOf(1, (stock[it.id] ?: 0.0).toInt()) }
                    }, label = { Text(t("One per piece in stock")) })
                    AssistChip(onClick = { list.forEach { copies[it.id] = 1 } }, label = { Text(t("1 each")) })
                    AssistChip(onClick = { copies.clear() }, label = { Text(t("Clear")) })
                }
                Text(
                    t("Items without a barcode get a new code automatically."),
                    fontSize = 12.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(16.dp, 6.dp),
                )
            }
            items(list, key = { it.id }) { i ->
                val n = copies[i.id] ?: 0
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(i.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            i.barcode.ifBlank {
                                t("No barcode yet")
                            } + " · " + money(i.salePrice),
                            fontSize = 12.sp,
                            color = TextMuted,
                        )
                    }
                    IconButton(onClick = {
                        copies[i.id] = (n - 1).coerceAtLeast(0)
                    }) { Icon(Icons.Default.RemoveCircleOutline, "Less") }
                    Text(n.toString(), Modifier.width(32.dp), fontWeight = FontWeight.Bold)
                    IconButton(onClick = { copies[i.id] = n + 1 }) { Icon(Icons.Default.AddCircleOutline, "More") }
                }
            }
        }
    }
}

// ======================= Price lists =======================

@Composable
fun PriceListsScreen(nav: NavController) {
    var edit by remember { mutableStateOf<PriceList?>(null) }
    var newName by remember { mutableStateOf(false) }
    Scaffold(
        topBar = { BackBar(t("Price lists"), { nav.back() }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { newName = true }, icon = {
                Icon(
                    Icons.Default.Add,
                    null,
                )
            }, text = { Text(t("New price list")) })
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            item {
                Text(
                    t(
                        "Give some customers special rates (e.g. Retailers, Hotels). Set a price list on the party; their bills use these prices.",
                    ),
                    fontSize = 13.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(16.dp),
                )
            }
            if (Db.priceLists.isEmpty()) item { EmptyState(Icons.Default.Sell, t("No price lists yet")) }
            items(Db.priceLists, key = { it.id }) { pl ->
                val users = Db.parties.count { it.priceListId == pl.id }
                ListItem(
                    headlineContent = { Text(pl.name, fontWeight = FontWeight.Medium) },
                    supportingContent = { Text(t("{0} items · {1} parties", pl.prices.size, users)) },
                    leadingContent = { Icon(Icons.Default.Sell, null, tint = Brand) },
                    modifier = Modifier.clickable { edit = pl },
                )
            }
        }
    }
    if (newName) {
        NameDialog(t("New price list"), label = t("Name (e.g. Retailers)"), onDismiss = { newName = false }) { n ->
            val pl = PriceList(name = n)
            Db.savePriceList(pl)
            edit = pl
        }
    }
    edit?.let { pl -> PriceListEditor(pl, onClose = { edit = null }) }
}

@Composable
private fun PriceListEditor(pl: PriceList, onClose: () -> Unit) {
    val prices =
        remember { mutableStateMapOf<String, String>().apply { pl.prices.forEach { (k, v) -> put(k, v.field()) } } }
    var q by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    val items = Db.storeItems().filter { q.isBlank() || it.name.contains(q, true) }.sortedBy { it.name.lowercase() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.White) {
            Scaffold(
                topBar = {
                    BackBar(pl.name, onClose, subtitle = t("Empty = normal sale price")) {
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete") }
                    }
                },
                bottomBar = {
                    Button(onClick = {
                        Db.savePriceList(pl.copy(prices = prices.mapValues { num(it.value) }.filterValues { it > 0 }))
                        onClose()
                    }, Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(12.dp).height(52.dp)) {
                        Text(t("Save"))
                    }
                },
            ) { pad ->
                LazyColumn(Modifier.padding(pad)) {
                    item { SearchBox(q, { q = it }, t("Search items")) }
                    items(items, key = { it.id }) { i ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    i.name,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(t("Normal: {0}", money(i.salePrice)), fontSize = 12.sp, color = TextMuted)
                            }
                            Field(prices[i.id] ?: "", {
                                prices[i.id] = it
                            }, t("Price"), Modifier.width(120.dp), number = true, prefix = Db.settings.currency)
                        }
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog(t("Delete price list?"), t("Parties using it go back to normal prices."), onDismiss = {
            confirmDelete =
                false
        }) {
            Db.deletePriceList(pl.id)
            onClose()
        }
    }
}

// ======================= Activity log & recycle bin =======================

private val ACTION_LABELS = mapOf("add" to "Added", "edit" to "Changed", "delete" to "Deleted", "restore" to "Restored")

@Composable
fun ActivityScreen(nav: NavController) {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var q by remember { mutableStateOf("") }
    Scaffold(topBar = { BackBar(t("Activity log & recycle bin"), { nav.back() }) }) { pad ->
        Column(Modifier.padding(pad)) {
            PrimaryTabRow(tab) {
                Tab(tab == 0, { tab = 0 }, text = { Text(t("Activity")) })
                Tab(tab == 1, { tab = 1 }, text = { Text(t("Recycle bin ({0})", Db.recycleBin().size)) })
            }
            if (tab == 0) {
                SearchBox(q, { q = it }, t("Search bill no., staff or item"))
                val list = Db.audits.filter {
                    q.isBlank() || it.summary.contains(q, true) || it.by.contains(q, true)
                }.take(500)
                LazyColumn {
                    if (list.isEmpty()) item { EmptyState(Icons.Default.History, t("No activity yet")) }
                    items(list, key = { it.id }) { a ->
                        val color = when (a.action) {
                            "delete" -> OutRed
                            "edit" -> Amber
                            "restore" -> InGreen
                            else -> TextMuted
                        }
                        ListItem(
                            headlineContent = { Text(a.summary, maxLines = 3) },
                            supportingContent = { Text("${a.at.dateTimeStr()} · ${a.by}") },
                            leadingContent = { TagBadge(t(ACTION_LABELS[a.action] ?: a.action), color) },
                            modifier = Modifier.clickable(enabled = Db.entry(a.entryId) != null) {
                                nav.navigate(Routes.entryView(a.entryId))
                            },
                        )
                    }
                }
            } else {
                val bin = Db.recycleBin()
                LazyColumn {
                    item {
                        Text(
                            t("Deleted bills stay here. Restore puts the bill back with its stock and balances."),
                            fontSize = 13.sp,
                            color = TextMuted,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    if (bin.isEmpty()) item { EmptyState(Icons.Default.DeleteOutline, t("Recycle bin is empty")) }
                    items(bin, key = { it.id }) { a ->
                        ListItem(
                            headlineContent = { Text(a.summary) },
                            supportingContent = { Text("${a.at.dateTimeStr()} · ${a.by}") },
                            trailingContent = {
                                if (Session.canDelete) {
                                    TextButton(onClick = {
                                        toast(
                                            ctx,
                                            if (Db.restoreDeleted(
                                                    a,
                                                )
                                            ) {
                                                t("Restored")
                                            } else {
                                                t("Can't restore: its party or items were deleted")
                                            },
                                        )
                                    }) { Text(t("Restore")) }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
