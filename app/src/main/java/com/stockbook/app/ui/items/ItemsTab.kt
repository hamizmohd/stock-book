@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun ItemsTab(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { ItemsViewModel(app.shop, app.items, app.policy) }
    val ui = vm.state
    val scan = rememberScanner { code ->
        val m = vm.findByBarcode(code)
        if (m != null) {
            nav.navigate(Routes.itemDetail(m.id))
        } else {
            vm.onEvent(ItemsEvent.Search(code))
            toast(ctx, t("No item with barcode {0}", code))
        }
    }
    var importText by remember { mutableStateOf<String?>(null) }
    var catalog by remember { mutableStateOf(false) }
    val importLauncher = rememberCsvPicker { importText = it }
    val list = ui.rows

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.padding(start = Space.M, top = Space.S, end = Space.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SearchBox(ui.query, {
                vm.onEvent(ItemsEvent.Search(it))
            }, t("Search item name, barcode"), Modifier.weight(1f), onScan = scan)
            MenuButton { close ->
                val actions = ItemsMenuActions(
                    onRoute = nav::navigate,
                    onImport = { importLauncher.launch(CSV_TYPES) },
                    onCatalog = { catalog = true },
                    onStockPdf = { openFile(ctx, "application/pdf") { reportPdf(app.shop, ctx, vm.stockReport()) } },
                    onStockCsv = { shareFile(ctx, "text/csv") { reportCsv(ctx, vm.stockReport()) } },
                )
                ItemsMenu(ui, vm::onEvent, actions, close)
            }
        }
        ItemFilters(ui, vm::onEvent) { nav.navigate(Routes.CATEGORIES) }
        Text(
            tn(list.size, "{0} item", "{0} items") + "  •  " + t("Stock value {0}", money(ui.listValue)),
            style = SbType.Caption,
            color = TextMuted,
            modifier = Modifier.padding(horizontal = Space.L, vertical = Space.Xs),
        )
        val rows = rememberLazyListState()
        TopOnNewSearch(rows, "${ui.storeName}|${ui.query}|${ui.category}|${ui.lowOnly}|${ui.archivedOnly}|${ui.sort}")
        LazyColumn(state = rows, contentPadding = PaddingValues(bottom = Space.UnderFab)) {
            // Inside the list, so its button can be scrolled to on a small screen or with large text.
            if (list.isEmpty()) {
                item(key = "empty") {
                    NoItems(ui, onAdd = { nav.navigate(Routes.itemEdit()) }) {
                        vm.onEvent(ItemsEvent.Search(""))
                        vm.onEvent(ItemsEvent.ShowAll)
                    }
                }
            }
            items(list, key = { it.first.id }) { (i, st) -> ItemRow(i, st) { nav.navigate(Routes.itemDetail(i.id)) } }
        }
    }
    if (catalog) {
        CatalogDialog(onDismiss = { catalog = false }) { options ->
            catalog = false
            shareCatalog(ctx, app.shop, options)
        }
    }
    importText?.let { text -> ImportItemsDialog(text, ui.storeName, vm) { importText = null } }
}

/** Asks before importing an items file, saying what an import changes and what it leaves alone. */
@Composable
private fun ImportItemsDialog(text: String, storeName: String, vm: ItemsViewModel, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    ConfirmDialog(
        t("Import items?"),
        t(
            "Items will be added to {0}. Items with the same name get their prices and details updated; " +
                "their stock is not changed. In Excel, use File → Save As → CSV. Columns: {1}",
            storeName,
            ITEM_CSV_HEADERS.joinToString(", "),
        ),
        "Import",
        onDismiss = onDismiss,
        danger = false,
    ) {
        ctx.container.appScope.launch {
            val r = vm.importCsv(text)
            toast(
                ctx,
                t("{0} added, {1} updated", r.added, r.updated) +
                    if (r.skipped.isNotEmpty()) ", " + t("{0} skipped", r.skipped.size) else "",
            )
        }
    }
}

/** The file kinds offered when importing items (Excel saves CSV under several names). */
private val CSV_TYPES =
    arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/vnd.ms-excel", "*/*")

/** What the items menu's entries do outside the list itself. */
private class ItemsMenuActions(
    val onRoute: (String) -> Unit,
    val onImport: () -> Unit,
    val onCatalog: () -> Unit,
    val onStockPdf: () -> Unit,
    val onStockCsv: () -> Unit,
)

/** One menu entry; the menu closes before [onClick] runs. */
@Composable
private fun MenuEntry(label: String, icon: ImageVector, close: () -> Unit, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = {
        close()
        onClick()
    })
}

/** Sorting, then what the owner (or a staff member allowed to) can do with the items. */
@Composable
private fun ItemsMenu(ui: ItemsUiState, onEvent: (ItemsEvent) -> Unit, a: ItemsMenuActions, close: () -> Unit) {
    listOf("Sort: Name (A-Z)", "Sort: Stock low → high", "Sort: Stock high → low", "Sort: Newest first")
        .forEachIndexed { i, s ->
            DropdownMenuItem(text = { Text(t(s)) }, leadingIcon = {
                if (ui.sort == i) Icon(Icons.Default.Check, null)
            }, onClick = {
                onEvent(ItemsEvent.Sort(i))
                close()
            })
        }
    HorizontalDivider()
    val ctx = LocalContext.current
    if (ui.canManage) {
        MenuEntry(t("Manage categories"), Icons.Default.Category, close) { a.onRoute(Routes.CATEGORIES) }
        if (ReadyItems.forKind(ctx.container.shop.settings.shopKind).isNotEmpty()) {
            MenuEntry(t("Add from ready list"), Icons.AutoMirrored.Filled.PlaylistAddCheck, close) {
                a.onRoute(Routes.READY_ITEMS)
            }
        }
        MenuEntry(t("Import items from Excel (CSV)"), Icons.Default.UploadFile, close, a.onImport)
        MenuEntry(t("Get import template"), Icons.Default.Description, close) {
            shareFile(ctx, "text/csv", t("Save or send template")) {
                itemTemplateCsv(ctx, ctx.container.shop.settings.fieldsOf(FieldKind.ITEM).map { it.name })
            }
        }
    }
    MenuEntry(t("Share catalogue (PDF)"), Icons.Default.MenuBook, close, a.onCatalog)
    MenuEntry(t("Labels & price tags"), Icons.Default.QrCode, close) { a.onRoute(Routes.LABELS) }
    if (ui.canManage) {
        MenuEntry(t("Stock count"), Icons.Default.Checklist, close) { a.onRoute(Routes.STOCK_COUNT) }
        MenuEntry(t("Price lists"), Icons.Default.Sell, close) { a.onRoute(Routes.PRICE_LISTS) }
    }
    if (ui.canCopy) {
        MenuEntry(t("Copy items from another store"), Icons.Default.ContentCopy, close) { a.onRoute(Routes.COPY_ITEMS) }
    }
    if (ui.canSeeCost) {
        MenuEntry(t("Stock Summary PDF"), Icons.Default.PictureAsPdf, close, a.onStockPdf)
        MenuEntry(t("Export items (CSV / Excel)"), Icons.Default.TableChart, close, a.onStockCsv)
    }
}

/** All, low stock, archived and one chip per category; the last chip adds a category. */
@Composable
private fun ItemFilters(ui: ItemsUiState, onEvent: (ItemsEvent) -> Unit, onAddCategory: () -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.M, vertical = Space.Xs),
        horizontalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        FilterChip(selected = ui.category.isEmpty() && !ui.lowOnly && !ui.archivedOnly, onClick = {
            onEvent(ItemsEvent.ShowAll)
        }, label = { Text(t("All")) })
        FilterChip(
            selected = ui.lowOnly,
            onClick = { onEvent(ItemsEvent.ToggleLow) },
            label = { Text(t("Low stock")) },
            leadingIcon = { Icon(Icons.Default.Warning, null, Modifier.size(16.dp)) },
        )
        FilterChip(
            selected = ui.archivedOnly,
            onClick = { onEvent(if (ui.archivedOnly) ItemsEvent.ShowAll else ItemsEvent.ShowArchived) },
            label = { Text(t("Archived")) },
            leadingIcon = { Icon(Icons.Default.Inventory2, null, Modifier.size(16.dp)) },
        )
        ui.categories.forEach { c ->
            FilterChip(selected = ui.category == c.id, onClick = {
                onEvent(ItemsEvent.Category(c.id))
            }, label = { Text(c.name) })
        }
        AssistChip(
            onClick = onAddCategory,
            label = { Text(t("Category")) },
            leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(16.dp)) },
        )
    }
}

/** An empty store (with "Add your first item" for those who may), or a search that matched nothing. */
@Composable
private fun NoItems(ui: ItemsUiState, onAdd: () -> Unit, onClear: () -> Unit) {
    if (ui.storeEmpty) {
        EmptyState(
            Icons.Default.Inventory2,
            t("No items in this store yet"),
            t("Add the items you sell or buy to keep their stock"),
            action = if (ui.canManage) t("Add your first item") to onAdd else null,
        )
    } else {
        EmptyState(
            Icons.Default.SearchOff,
            t("Nothing matches"),
            t("Try other words, or clear the search and filter"),
            t("Clear search and filter") to onClear,
        )
    }
}

/** Makes the catalogue PDF for the chosen items and shares it. */
private fun shareCatalog(
    ctx: android.content.Context,
    shop: com.stockbook.app.data.ledger.ShopQueries,
    options: Catalog.Options,
) {
    val list = Catalog.items(shop, options)
    if (list.isEmpty()) {
        toast(ctx, t("No items to show"))
    } else {
        shareFile(ctx, "application/pdf", t("Share catalogue")) { Catalog.pdf(ctx, shop, list, options.showPrice) }
    }
}

/** Item photo; without one, an icon for its category (A4); else the first letter of its name. */
@Composable
fun ItemThumb(i: Item, size: Int = AVATAR) {
    val bmp = rememberPhoto(i.id, size * 3)
    if (bmp != null) {
        Image(bmp, i.name, Modifier.size(size.dp).clip(Corners.Small), contentScale = ContentScale.Crop)
        return
    }
    val category = LocalContext.current.container.shop.category(i.categoryId)?.name
    val icon = categoryIcon(category)
    if (icon != null) ToneIcon(category.orEmpty(), icon, size) else LetterChip(i.name, Corners.Small)
}

@Composable
fun UnitField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = { onChange(it.uppercase()) },
            label = { Text(label) },
            singleLine = true,
            trailingIcon = { IconButton(onClick = { open = true }) { Icon(Icons.Default.ArrowDropDown, t("Units")) } },
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors(),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 320.dp)) {
            val shopItems = LocalContext.current.container.shop.items
            val used = shopItems.map { it.unit } + shopItems.map { it.secUnit }
            (DEFAULT_UNITS + used).filter { it.isNotBlank() }.distinct().forEach { u ->
                DropdownMenuItem(text = { Text(u) }, onClick = {
                    onChange(u)
                    open = false
                })
            }
        }
    }
}

@Composable
fun NameDialog(
    title: String,
    initial: String = "",
    label: String = "Name",
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Field(v, { v = it }, label) },
        confirmButton = {
            TextButton(enabled = v.isNotBlank(), onClick = {
                onSave(v.trim())
                onDismiss()
            }) { Text(t("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
