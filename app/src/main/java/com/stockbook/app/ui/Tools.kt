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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*

// ======================= Barcode labels =======================

/** Pick items and how many labels of each; makes an A4 sheet of barcode labels (3 × 8, standard sticker paper). */
@Composable
fun LabelsScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { LabelsViewModel(app.shop, app.items) }
    val ui = vm.state
    Scaffold(
        topBar = {
            BackBar(t("Barcode labels"), { nav.back() }, subtitle = tn(ui.total, "{0} label", "{0} labels"))
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(12.dp)) {
                CheckRow(ui.showPrice, { vm.onEvent(LabelsEvent.ShowPrice(it)) }, t("Show sale price / MRP on labels"))
                Button(onClick = {
                    val withCodes = vm.labelsToPrint()
                    if (withCodes.isEmpty()) {
                        toast(ctx, t("Choose items first"))
                        return@Button
                    }
                    openFile(ctx, "application/pdf") { Labels.pdf(ctx, withCodes, ui.showPrice) }
                }, Modifier.fillMaxWidth().height(52.dp)) { Text(t("Make labels PDF")) }
            }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            item {
                SearchBox(ui.query, { vm.onEvent(LabelsEvent.Search(it)) }, t("Search items"))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AssistChip(
                        onClick = { vm.onEvent(LabelsEvent.OnePerPiece) },
                        label = { Text(t("One per piece in stock")) },
                    )
                    AssistChip(onClick = { vm.onEvent(LabelsEvent.OneEach) }, label = { Text(t("1 each")) })
                    AssistChip(onClick = { vm.onEvent(LabelsEvent.Clear) }, label = { Text(t("Clear")) })
                }
                Text(
                    t("Items without a barcode get a new code automatically."),
                    fontSize = 12.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(16.dp, 6.dp),
                )
            }
            items(ui.rows, key = { it.item.id }) { row ->
                val i = row.item
                val n = row.copies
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
                        vm.onEvent(LabelsEvent.SetCopies(i.id, n - 1))
                    }) { Icon(Icons.Default.RemoveCircleOutline, "Less") }
                    Text(n.toString(), Modifier.width(32.dp), fontWeight = FontWeight.Bold)
                    IconButton(onClick = {
                        vm.onEvent(LabelsEvent.SetCopies(i.id, n + 1))
                    }) { Icon(Icons.Default.AddCircleOutline, "More") }
                }
            }
        }
    }
}

// ======================= Price lists =======================

@Composable
fun PriceListsScreen(nav: NavController) {
    val app = LocalContext.current.container
    val vm = viewModel { PriceListsViewModel(app.shop, app.parties) }
    val rows = vm.rows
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
            if (rows.isEmpty()) item { EmptyState(Icons.Default.Sell, t("No price lists yet")) }
            items(rows, key = { it.list.id }) { row ->
                val pl = row.list
                val users = row.parties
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
            edit = vm.create(n)
        }
    }
    edit?.let { pl -> PriceListEditor(vm, pl, onClose = { edit = null }) }
}

@Composable
private fun PriceListEditor(vm: PriceListsViewModel, pl: PriceList, onClose: () -> Unit) {
    val prices =
        remember { mutableStateMapOf<String, String>().apply { pl.prices.forEach { (k, v) -> put(k, v.field()) } } }
    var q by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    val items = vm.editorItems(q)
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
                        vm.save(pl, prices.mapValues { num(it.value) })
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
                            }, t("Price"), Modifier.width(120.dp), number = true, prefix = vm.currency)
                        }
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog(t("Delete price list?"), t("Parties using it go back to normal prices."), onDismiss = {
            confirmDelete = false
        }) {
            vm.delete(pl.id)
            onClose()
        }
    }
}

// ======================= Activity log & recycle bin =======================

private val ACTION_LABELS = mapOf("add" to "Added", "edit" to "Changed", "delete" to "Deleted", "restore" to "Restored")

@Composable
fun ActivityScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { ActivityViewModel(app.shop, app.audit, app.policy) }
    val ui = vm.state
    val tab = ui.tab
    Scaffold(topBar = { BackBar(t("Activity log & recycle bin"), { nav.back() }) }) { pad ->
        Column(Modifier.padding(pad)) {
            PrimaryTabRow(tab) {
                Tab(tab == 0, { vm.onEvent(ActivityEvent.SelectTab(0)) }, text = { Text(t("Activity")) })
                Tab(tab == 1, {
                    vm.onEvent(ActivityEvent.SelectTab(1))
                }, text = { Text(t("Recycle bin ({0})", ui.bin.size)) })
            }
            if (tab == 0) {
                SearchBox(ui.query, { vm.onEvent(ActivityEvent.Search(it)) }, t("Search bill no., staff or item"))
                val list = ui.activity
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
                            modifier = Modifier.clickable(enabled = vm.billExists(a.entryId)) {
                                nav.navigate(Routes.entryView(a.entryId))
                            },
                        )
                    }
                }
            } else {
                val bin = ui.bin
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
                                if (ui.canRestore) {
                                    TextButton(onClick = {
                                        toast(
                                            ctx,
                                            if (vm.restore(a)) {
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
