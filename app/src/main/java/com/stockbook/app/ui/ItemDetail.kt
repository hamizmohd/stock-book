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
import androidx.compose.runtime.derivedStateOf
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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import java.io.File

// Item page: stock, batches, serials, variants and production. Categories and copying items between stores have
// their own files in items/.

@Composable
fun ItemDetailScreen(nav: NavController, id: String) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel(key = "item-$id") { ItemDetailViewModel(app.shop, app.entries, app.policy, id) }
    val i = vm.item ?: run {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val stock = vm.stock()
    val avg = vm.averageCost()
    val history by remember { derivedStateOf { vm.history() } }
    var sheet by remember { mutableStateOf<String?>(null) }
    val inQ = history.filter {
        it.type.stockSign > 0
    }.sumOf { e -> e.lines.filter { it.itemId == i.id }.sumOf { it.moved } }
    val outQ = history.filter {
        it.type.stockSign < 0
    }.sumOf { e -> e.lines.filter { it.itemId == i.id }.sumOf { it.moved } }

    Scaffold(
        topBar = {
            BackBar(i.name, { nav.back() }, subtitle = vm.shop.store(i.storeId)?.name?.let(::t)) {
                IconButton(onClick = {
                    val rows = history.map { e ->
                        val q = e.lines.filter { it.itemId == i.id }.sumOf { it.moved }
                        listOf(
                            e.date.dateStr(),
                            e.numberStr,
                            e.type.label,
                            vm.shop.party(e.partyId)?.name ?: "-",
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
                    openFile(ctx, "application/pdf") { reportPdf(vm.shop, ctx, r) }
                }) { Icon(Icons.Default.PictureAsPdf, "PDF") }
                if (vm.access.canManageItems) {
                    IconButton(onClick = {
                        nav.navigate(Routes.itemEdit(i.id))
                    }) { Icon(Icons.Default.Edit, t("Edit")) }
                }
            }
        },
        bottomBar = {
            if (vm.canCreateAny) {
                Row(
                    Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (vm.access.canCreate(EntryType.PURCHASE)) {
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
                    if (isLow(i, stock)) {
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
                        if (vm.access.canSeeCost) Kv(t("Purchase Price"), money(i.purchasePrice), Modifier.weight(1f))
                        Kv(t("Sale Price"), money(i.salePrice), Modifier.weight(1f))
                        if (i.wholesalePrice > 0) Kv(t("Wholesale"), money(i.wholesalePrice), Modifier.weight(1f))
                    }
                    if (vm.access.canSeeCost) {
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Kv(t("Avg. Purchase Price"), money(avg), Modifier.weight(1f))
                            Kv(t("Stock Value"), money(stock * avg), Modifier.weight(1f))
                        }
                    }
                    val extra = listOfNotNull(
                        vm.shop.category(i.categoryId)?.let { t("Category") to it.name },
                        i.barcode.ifBlank { null }?.let { t("Barcode") to it },
                        i.hsn.ifBlank { null }?.let { "HSN" to it },
                        if (i.gst > 0) "GST" to "${i.gst.q()}%" else null,
                        if (i.mrp > 0) "MRP" to money(i.mrp) else null,
                        i.location.ifBlank { null }?.let { t("Location") to it },
                        if (i.cess > 0) t("Cess") to "${i.cess.q()}%" else null,
                    ) + vm.shop.settings.fieldsOf(FieldKind.ITEM).mapNotNull { d ->
                        i.fields[d.id]?.takeIf { it.isNotBlank() }?.let { d.name to it }
                    }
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
            if (i.trackSerial) item { SerialsCard(vm.shop.serialsInStock(i.id)) }
            if (i.variantGroup.isNotBlank()) {
                item {
                    val sibs = vm.shop.storeItems().filter { it.variantGroup == i.variantGroup }.sortedBy { it.name }
                    VariantsCard(i, sibs, vm.shop.stockMap()) { nav.navigate(Routes.itemDetail(it)) }
                }
            }
            if (i.bom.isNotEmpty()) {
                item {
                    ProductionCard(i, vm.shop, canMake = vm.access.canCreate(EntryType.STOCK_IN)) { qty ->
                        vm.produce(qty)?.let { toast(ctx, t("Made {0} {1}", qty.q(), i.unit)) }
                            ?: toast(ctx, t("Enter quantity"))
                    }
                }
            }
            if (i.trackBatch) item { BatchesCard(i, vm.shop.batches(i)) }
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
                val q = l.sumOf { it.moved }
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
                            vm.shop.party(e.partyId)?.name ?: e.otherStoreId?.let {
                                vm.shop.store(it)?.name?.let(::t)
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
        EntryTypeSheet(mode, onDismiss = { sheet = null }) { kind ->
            sheet = null
            nav.navigate(Routes.entryEdit(type = kind, item = i.id))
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
