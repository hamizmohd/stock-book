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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import java.io.File

// Item page (stock, batches, serials, variants, production), categories and copying items between stores.

@Composable
fun ItemDetailScreen(nav: NavController, id: String) {
    val ctx = LocalContext.current
    val i = Db.item(id) ?: run {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val stock = Db.stockOf(i.id)
    val avg = Db.avgCostMap()[i.id] ?: i.purchasePrice
    val history = remember(Db.revision, i.id) { Db.itemEntries(i.id).sortedByDescending { it.date } }
    var sheet by remember { mutableStateOf<String?>(null) }
    val inQ = history.filter {
        it.type.stockSign > 0
    }.sumOf { e -> e.lines.filter { it.itemId == i.id }.sumOf { it.qty } }
    val outQ = history.filter {
        it.type.stockSign < 0
    }.sumOf { e -> e.lines.filter { it.itemId == i.id }.sumOf { it.qty } }

    Scaffold(
        topBar = {
            BackBar(i.name, { nav.back() }, subtitle = Db.store(i.storeId)?.name) {
                IconButton(onClick = {
                    val rows = history.map { e ->
                        val q = e.lines.filter { it.itemId == i.id }.sumOf { it.qty }
                        listOf(
                            e.date.dateStr(),
                            e.numberStr,
                            e.type.label,
                            Db.party(e.partyId)?.name ?: "-",
                            if (e.type.stockSign > 0) q.q() else "",
                            if (e.type.stockSign < 0) q.q() else "",
                        )
                    }
                    val r =
                        Report(
                            "Item Report: ${i.name}",
                            "Opening ${i.openingStock.q()} • In ${inQ.q()} • Out ${outQ.q()} • Remaining ${stock.q()} ${i.unit}",
                            listOf("Date", "No.", "Type", "Party", "In", "Out"),
                            listOf(1.5f, 1.1f, 1.6f, 2.4f, 1f, 1f),
                            4,
                            rows,
                        )
                    openFile(ctx, "application/pdf") { reportPdf(ctx, r) }
                }) { Icon(Icons.Default.PictureAsPdf, "PDF") }
                if (Session.canManageItems) {
                    IconButton(onClick = {
                        nav.navigate(Routes.itemEdit(i.id))
                    }) { Icon(Icons.Default.Edit, "Edit") }
                }
            }
        },
        bottomBar = {
            if (Session.role !=
                Role.VIEWER
            ) {
                Row(
                    Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (Session.canCreate(EntryType.PURCHASE)) {
                        Button(
                            onClick = { sheet = "in" },
                            Modifier.weight(1f).height(52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = InGreen),
                        ) { Text(t("Stock In")) }
                    }
                    Button(
                        onClick = { sheet = "out" },
                        Modifier.weight(1f).height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = OutRed),
                    ) { Text(t("Stock Out")) }
                }
            }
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
            item {
                InfoCard(Modifier.fillMaxWidth()) {
                    Text(t("Remaining Stock"), color = TextMuted, fontSize = 12.sp)
                    Text(
                        "${stock.q()} ${i.unit}",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isLow(i, stock)) OutRed else Color.Unspecified,
                    )
                    if (i.hasSecUnit) {
                        Text(
                            "= ${(stock * i.conversion).q()} ${i.secUnit}  (1 ${i.unit} = ${i.conversion.q()} ${i.secUnit})",
                            color = TextMuted,
                            fontSize = 13.sp,
                        )
                    }
                    if (isLow(
                            i,
                            stock,
                        )
                    ) {
                        Text(
                            t("Low stock! Alert level: {0}", "${i.lowStock.q()} ${i.unit}"),
                            color = OutRed,
                            fontSize = 13.sp,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row {
                        Kv(t("Opening"), i.openingStock.q(), Modifier.weight(1f))
                        Kv(t("Total In"), inQ.q(), Modifier.weight(1f), InGreen)
                        Kv(t("Total Out"), outQ.q(), Modifier.weight(1f), OutRed)
                    }
                }
            }
            item {
                InfoCard(Modifier.fillMaxWidth()) {
                    Row {
                        if (Session.canSeeCost) Kv(t("Purchase Price"), money(i.purchasePrice), Modifier.weight(1f))
                        Kv(t("Sale Price"), money(i.salePrice), Modifier.weight(1f))
                        if (i.wholesalePrice > 0) Kv(t("Wholesale"), money(i.wholesalePrice), Modifier.weight(1f))
                    }
                    if (Session.canSeeCost) {
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Kv(t("Avg. Purchase Price"), money(avg), Modifier.weight(1f))
                            Kv(t("Stock Value"), money(stock * avg), Modifier.weight(1f))
                        }
                    }
                    val extra = listOfNotNull(
                        Db.category(i.categoryId)?.let { t("Category") to it.name },
                        i.barcode.ifBlank { null }?.let { t("Barcode") to it },
                        i.hsn.ifBlank { null }?.let { "HSN" to it },
                        if (i.gst > 0) "GST" to "${i.gst.q()}%" else null,
                        if (i.mrp > 0) "MRP" to money(i.mrp) else null,
                        i.location.ifBlank { null }?.let { t("Location") to it },
                        if (i.cess > 0) t("Cess") to "${i.cess.q()}%" else null,
                    )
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
            if (i.trackSerial) {
                item {
                    val sn = Db.serialsInStock(i.id)
                    InfoCard(Modifier.fillMaxWidth()) {
                        Text(t("Serial no. / IMEI in stock ({0})", sn.size), fontWeight = FontWeight.SemiBold)
                        if (sn.isEmpty()) {
                            Text(t("None"), color = TextMuted, fontSize = 13.sp)
                        } else {
                            Text(sn.joinToString(", "), fontSize = 13.sp)
                        }
                    }
                }
            }
            if (i.variantGroup.isNotBlank()) {
                item {
                    val sibs = Db.storeItems().filter { it.variantGroup == i.variantGroup }.sortedBy { it.name }
                    val st = Db.stockMap()
                    InfoCard(Modifier.fillMaxWidth()) {
                        Text(t("Variants of {0}", i.variantGroup), fontWeight = FontWeight.SemiBold)
                        sibs.forEach { v ->
                            Row(
                                Modifier.fillMaxWidth().clickable(enabled = v.id != i.id) {
                                    nav.navigate(Routes.itemDetail(v.id))
                                }.padding(vertical = 4.dp),
                            ) {
                                Text(
                                    listOf(v.size, v.color).filter {
                                        it.isNotBlank()
                                    }.joinToString(" / ").ifBlank { v.name },
                                    Modifier.weight(1f),
                                    fontWeight = if (v.id ==
                                        i.id
                                    ) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                )
                                Text("${(st[v.id] ?: 0.0).q()} ${v.unit}")
                            }
                        }
                        Text(t("Total: {0}", sibs.sumOf { st[it.id] ?: 0.0 }.q()), fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (i.bom.isNotEmpty()) {
                item {
                    var makeQty by remember { mutableStateOf("1") }
                    val st = Db.stockMap()
                    InfoCard(Modifier.fillMaxWidth()) {
                        Text(t("Make / Production"), fontWeight = FontWeight.SemiBold)
                        Text(t("Raw materials for 1 {0}:", i.unit), fontSize = 13.sp, color = TextMuted)
                        i.bom.forEach { b ->
                            val r = Db.item(b.itemId) ?: return@forEach
                            val need = b.qty * num(makeQty)
                            val have = st[r.id] ?: 0.0
                            Row {
                                Text(r.name, Modifier.weight(1f))
                                Text(
                                    "${need.q()} / ${have.q()} ${r.unit}",
                                    color = if (need >
                                        have + 1e-9
                                    ) {
                                        OutRed
                                    } else {
                                        TextMuted
                                    },
                                    fontSize = 13.sp,
                                )
                            }
                        }
                        if (Session.canCreate(EntryType.STOCK_IN)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Field(makeQty, {
                                    makeQty = it
                                }, t("Quantity to make"), Modifier.weight(1f), number = true)
                                Button(onClick = {
                                    Db.produce(i, num(makeQty))?.let {
                                        toast(ctx, t("Made {0} {1}", num(makeQty).q(), i.unit))
                                    }
                                        ?: toast(ctx, t("Enter quantity"))
                                }) { Text(t("Make")) }
                            }
                        }
                    }
                }
            }
            if (i.trackBatch) {
                item {
                    val now = System.currentTimeMillis()
                    InfoCard(Modifier.fillMaxWidth()) {
                        Text(t("Batches"), fontWeight = FontWeight.SemiBold)
                        val bs = Db.batches(i).filter { kotlin.math.abs(it.qty) > 0.0001 }
                        if (bs.isEmpty()) Text(t("No batch in stock"), color = TextMuted, fontSize = 13.sp)
                        bs.forEach { b ->
                            val soon = b.expiry in 1..(now + 30L * 86_400_000L)
                            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(b.name.ifBlank { "No batch" }, fontWeight = FontWeight.Medium)
                                    if (b.expiry > 0) {
                                        Text(
                                            (
                                                if (b.expiry <
                                                    now
                                                ) {
                                                    "Expired "
                                                } else {
                                                    "Expires "
                                                }
                                                ) + b.expiry.dateStr(),
                                            fontSize = 12.sp,
                                            color = if (b.expiry < now) {
                                                OutRed
                                            } else if (soon) {
                                                Amber
                                            } else {
                                                TextMuted
                                            },
                                        )
                                    }
                                }
                                Text("${b.qty.q()} ${i.unit}", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            item {
                Text(
                    t("Entries ({0})", history.size),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(4.dp),
                )
            }
            if (history.isEmpty()) item { EmptyState(Icons.Default.Receipt, t("No entries for this item yet")) }
            items(history, key = { it.id }) { e ->
                val l = e.lines.filter { it.itemId == i.id }
                val q = l.sumOf { it.qty }
                Row(
                    Modifier.fillMaxWidth().softCard(16).clickable {
                        nav.navigate(Routes.entryView(e.id))
                    }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Row {
                            TagBadge(e.type.label, typeColor(e.type))
                            Spacer(Modifier.width(6.dp))
                            Text(e.numberStr, fontSize = 12.sp, color = TextMuted)
                        }
                        Text(
                            Db.party(e.partyId)?.name ?: e.otherStoreId?.let {
                                Db.store(it)?.name
                            } ?: "-",
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            e.date.dateStr() + (
                                l.firstOrNull()?.let {
                                    " • @ ${money(it.price)}"
                                } ?: ""
                                ),
                            fontSize = 12.sp,
                            color = TextMuted,
                        )
                    }
                    val sign = when {
                        e.type.stockSign > 0 -> "+"
                        e.type.stockSign < 0 -> "-"
                        else -> ""
                    }
                    Text("$sign${q.q()} ${i.unit}", color = typeColor(e.type), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    sheet?.let { mode ->
        EntryTypeSheet(mode, onDismiss = { sheet = null }) { t ->
            sheet = null
            nav.navigate(Routes.entryEdit(type = t.name, item = i.id))
        }
    }
}

@Composable
fun Kv(k: String, v: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Column(modifier) {
        Text(k, fontSize = 12.sp, color = TextMuted)
        Text(v, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
fun CategoriesScreen(nav: NavController) {
    var add by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<Category?>(null) }
    var del by remember { mutableStateOf<Category?>(null) }
    var assign by remember { mutableStateOf<Category?>(null) }
    val items = Db.storeItems()
    Scaffold(
        topBar = { BackBar(t("Manage Categories"), { nav.back() }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = {
                add = true
            }, icon = { Icon(Icons.Default.Add, null) }, text = { Text(t("Add Category")) })
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            if (Db.categories.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Default.Category,
                        t("No category added"),
                        t("Group your items, e.g. Grocery, Electronics"),
                    )
                }
            }
            item {
                if (Db.categories.isNotEmpty()) {
                    Text(
                        t("Tap a category to add or remove items in it"),
                        fontSize = 12.sp,
                        color = TextMuted,
                        modifier = Modifier.padding(16.dp, 8.dp),
                    )
                }
            }
            items(Db.categories.sortedBy { it.name.lowercase() }, key = { it.id }) { c ->
                ListItem(
                    headlineContent = { Text(c.name, fontWeight = FontWeight.Medium) },
                    supportingContent = {
                        Text(items.count { it.categoryId == c.id }.let { n -> tn(n, "{0} item", "{0} items") })
                    },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { rename = c }) { Icon(Icons.Default.Edit, "Rename") }
                            IconButton(onClick = { del = c }) { Icon(Icons.Default.Delete, "Delete") }
                        }
                    },
                    modifier = Modifier.clickable { assign = c },
                )
                HorizontalDivider()
            }
        }
    }
    if (add) {
        NameDialog(t("Add Category"), label = "Category name", onDismiss = {
            add = false
        }) { Db.saveCategory(Category(name = it)) }
    }
    rename?.let { c ->
        NameDialog(t("Edit Category"), c.name, "Category name", onDismiss = {
            rename = null
        }) { Db.saveCategory(c.copy(name = it)) }
    }
    del?.let { c ->
        ConfirmDialog("Delete ${c.name}?", "Items in this category will not be deleted.", onDismiss = {
            del =
                null
        }) { Db.deleteCategory(c.id) }
    }
    assign?.let { c ->
        val selected =
            remember(c.id) {
                mutableStateListOf<String>().apply { addAll(items.filter { it.categoryId == c.id }.map { it.id }) }
            }
        AlertDialog(
            onDismissRequest = { assign = null },
            title = { Text(t("Items in {0}", c.name)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(items.sortedBy { it.name.lowercase() }, key = { it.id }) { i ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (i.id in
                                    selected
                                ) {
                                    selected.remove(i.id)
                                } else {
                                    selected.add(i.id)
                                }
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(i.id in selected, { if (it) selected.add(i.id) else selected.remove(i.id) })
                            Column {
                                Text(i.name)
                                Db.category(i.categoryId)?.takeIf {
                                    it.id != c.id
                                }?.let { Text(t("Now in {0}", it.name), fontSize = 11.sp, color = TextMuted) }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    items.forEach { i ->
                        val want = i.id in selected
                        if (want && i.categoryId != c.id) Db.saveItem(i.copy(categoryId = c.id))
                        if (!want && i.categoryId == c.id) Db.saveItem(i.copy(categoryId = null))
                    }
                    assign = null
                }) { Text(t("Save")) }
            },
            dismissButton = { TextButton(onClick = { assign = null }) { Text(t("Cancel")) } },
        )
    }
}

@Composable
fun CopyItemsScreen(nav: NavController) {
    val ctx = LocalContext.current
    val sources = Db.stores.filter { it.id != Db.storeId }
    var src by remember { mutableStateOf(sources.firstOrNull()?.id ?: "") }
    val selected = remember { mutableStateListOf<String>() }
    val list = Db.items.filter { it.storeId == src }.sortedBy { it.name.lowercase() }
    val existing = Db.storeItems().map { it.name.lowercase() }.toSet()
    Scaffold(
        topBar = { BackBar(t("Copy Items"), { nav.back() }, subtitle = "Into ${Db.currentStore.name}") },
        bottomBar = {
            Button(
                onClick = {
                    val n = Db.copyItems(selected, Db.storeId)
                    toast(ctx, tn(n, "{0} item copied", "{0} items copied"))
                    nav.back()
                },
                enabled = selected.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp).height(52.dp),
            ) { Text(tn(selected.size, "Copy {0} item", "Copy {0} items")) }
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            Text(t("Copy from store"), Modifier.padding(16.dp, 8.dp), color = TextMuted)
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sources.forEach { s ->
                    FilterChip(selected = src == s.id, onClick = {
                        src = s.id
                        selected.clear()
                    }, label = { Text(s.name) })
                }
            }
            Text(
                t("Note: opening stock of copied items will be 0. Items that already exist are skipped."),
                fontSize = 12.sp,
                color = TextMuted,
                modifier = Modifier.padding(16.dp, 8.dp),
            )
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val copyable = list.filter { it.name.lowercase() !in existing }
                Checkbox(copyable.isNotEmpty() && selected.size == copyable.size, { c ->
                    selected.clear()
                    if (c) selected.addAll(copyable.map { it.id })
                })
                Text(t("Select all"))
            }
            LazyColumn {
                items(list, key = { it.id }) { i ->
                    val exists = i.name.lowercase() in existing
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !exists) {
                            if (i.id in
                                selected
                            ) {
                                selected.remove(i.id)
                            } else {
                                selected.add(i.id)
                            }
                        }.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(i.id in selected, {
                            if (it) selected.add(i.id) else selected.remove(i.id)
                        }, enabled = !exists)
                        Column {
                            Text(i.name)
                            if (exists) Text(t("Already added"), fontSize = 11.sp, color = TextMuted)
                        }
                    }
                }
            }
        }
    }
}
