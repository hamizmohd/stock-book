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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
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
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }
            .onSuccess { importText = it }.onFailure { toast(ctx, t("Could not read the file")) }
    }
    val list = ui.rows

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 12.dp, top = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(ui.query, {
                vm.onEvent(ItemsEvent.Search(it))
            }, t("Search item name, barcode"), Modifier.weight(1f), onScan = scan)
            MenuButton { close ->
                listOf(
                    "Sort: Name (A-Z)",
                    "Sort: Stock low → high",
                    "Sort: Stock high → low",
                    "Sort: Newest first",
                ).forEachIndexed {
                        i,
                        s,
                    ->
                    DropdownMenuItem(text = { Text(s) }, leadingIcon = {
                        if (ui.sort == i) {
                            Icon(Icons.Default.Check, null)
                        }
                    }, onClick = {
                        vm.onEvent(ItemsEvent.Sort(i))
                        close()
                    })
                }
                HorizontalDivider()
                if (ui.canManage) {
                    DropdownMenuItem(text = { Text(t("Manage categories")) }, leadingIcon = {
                        Icon(Icons.Default.Category, null)
                    }, onClick = {
                        close()
                        nav.navigate(Routes.CATEGORIES)
                    })
                    DropdownMenuItem(text = {
                        Text(t("Import items from Excel (CSV)"))
                    }, leadingIcon = { Icon(Icons.Default.UploadFile, null) }, onClick = {
                        close()
                        importLauncher.launch(
                            arrayOf(
                                "text/csv",
                                "text/comma-separated-values",
                                "text/plain",
                                "application/vnd.ms-excel",
                                "*/*",
                            ),
                        )
                    })
                    DropdownMenuItem(text = {
                        Text(t("Get import template"))
                    }, leadingIcon = { Icon(Icons.Default.Description, null) }, onClick = {
                        close()
                        shareFile(ctx, "text/csv", "Save or send template") {
                            itemTemplateCsv(ctx, app.shop.settings.fieldsOf(FieldKind.ITEM).map { it.name })
                        }
                    })
                }
                DropdownMenuItem(
                    text = { Text(t("Share catalogue (PDF)")) },
                    leadingIcon = { Icon(Icons.Default.MenuBook, null) },
                    onClick = {
                        close()
                        catalog = true
                    },
                )
                DropdownMenuItem(
                    text = {
                        Text(t("Labels & price tags"))
                    },
                    leadingIcon = { Icon(Icons.Default.QrCode, null) },
                    onClick = {
                        close()
                        nav.navigate(Routes.LABELS)
                    },
                )
                if (ui.canManage) {
                    DropdownMenuItem(
                        text = { Text(t("Stock count")) },
                        leadingIcon = { Icon(Icons.Default.Checklist, null) },
                        onClick = {
                            close()
                            nav.navigate(Routes.STOCK_COUNT)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(t("Price lists")) },
                        leadingIcon = { Icon(Icons.Default.Sell, null) },
                        onClick = {
                            close()
                            nav.navigate(Routes.PRICE_LISTS)
                        },
                    )
                }
                if (ui.canCopy) {
                    DropdownMenuItem(
                        text = { Text(t("Copy items from another store")) },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                        onClick = {
                            close()
                            nav.navigate(Routes.COPY_ITEMS)
                        },
                    )
                }
                if (ui.canSeeCost) {
                    DropdownMenuItem(text = {
                        Text(t("Stock Summary PDF"))
                    }, leadingIcon = { Icon(Icons.Default.PictureAsPdf, null) }, onClick = {
                        close()
                        openFile(ctx, "application/pdf") {
                            reportPdf(app.shop, ctx, vm.stockReport())
                        }
                    })
                }
                if (ui.canSeeCost) {
                    DropdownMenuItem(
                        text = { Text(t("Export items (CSV / Excel)")) },
                        leadingIcon = { Icon(Icons.Default.TableChart, null) },
                        onClick = {
                            close()
                            shareFile(ctx, "text/csv") {
                                reportCsv(ctx, vm.stockReport())
                            }
                        },
                    )
                }
            }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = ui.category.isEmpty() && !ui.lowOnly && !ui.archivedOnly, onClick = {
                vm.onEvent(ItemsEvent.ShowAll)
            }, label = { Text(t("All")) })
            FilterChip(
                selected = ui.lowOnly,
                onClick = { vm.onEvent(ItemsEvent.ToggleLow) },
                label = { Text(t("Low stock")) },
                leadingIcon = { Icon(Icons.Default.Warning, null, Modifier.size(16.dp)) },
            )
            FilterChip(
                selected = ui.archivedOnly,
                onClick = { vm.onEvent(if (ui.archivedOnly) ItemsEvent.ShowAll else ItemsEvent.ShowArchived) },
                label = { Text(t("Archived")) },
                leadingIcon = { Icon(Icons.Default.Inventory2, null, Modifier.size(16.dp)) },
            )
            ui.categories.forEach { c ->
                FilterChip(selected = ui.category == c.id, onClick = {
                    vm.onEvent(ItemsEvent.Category(c.id))
                }, label = { Text(c.name) })
            }
            AssistChip(
                onClick = { nav.navigate(Routes.CATEGORIES) },
                label = { Text(t("Category")) },
                leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(16.dp)) },
            )
        }
        Text(
            tn(list.size, "{0} item", "{0} items") + "  •  " + t("Stock value {0}", money(ui.listValue)),
            fontSize = 12.sp,
            color = TextMuted,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
            // Inside the list, so its button can be scrolled to on a small screen or with large text.
            if (list.isEmpty()) {
                item(key = "empty") {
                    if (ui.storeEmpty) {
                        EmptyState(
                            Icons.Default.Inventory2,
                            t("No items in this store yet"),
                            t("Add the items you sell or buy to keep their stock"),
                            action = if (ui.canManage) {
                                t("Add your first item") to {
                                    nav.navigate(Routes.itemEdit())
                                }
                            } else {
                                null
                            },
                        )
                    } else {
                        EmptyState(
                            Icons.Default.SearchOff,
                            t("Nothing matches"),
                            t("Try other words, or clear the search and filter"),
                            t("Clear search and filter") to {
                                vm.onEvent(ItemsEvent.Search(""))
                                vm.onEvent(ItemsEvent.ShowAll)
                            },
                        )
                    }
                }
            }
            items(list, key = { it.first.id }) { (i, st) -> ItemRow(i, st) { nav.navigate(Routes.itemDetail(i.id)) } }
        }
    }
    if (catalog) {
        CatalogDialog(onDismiss = { catalog = false }) { options ->
            catalog = false
            val list = Catalog.items(app.shop, options)
            if (list.isEmpty()) {
                toast(ctx, t("No items to show"))
            } else {
                shareFile(ctx, "application/pdf", t("Share catalogue")) {
                    Catalog.pdf(ctx, app.shop, list, options.showPrice)
                }
            }
        }
    }
    importText?.let { text ->
        ConfirmDialog(
            t("Import items?"),
            "Items will be added to ${ui.storeName}. Items with the same name get their prices and details " +
                "updated; their stock is not changed. " +
                "In Excel, use File → Save As → CSV. Columns: " + ITEM_CSV_HEADERS.joinToString(", "),
            "Import",
            onDismiss = { importText = null },
        ) {
            val r = vm.importCsv(text)
            toast(
                ctx,
                t("{0} added, {1} updated", r.added, r.updated) +
                    if (r.skipped.isNotEmpty()) ", " + t("{0} skipped", r.skipped.size) else "",
            )
        }
    }
}

/** Item photo, or the first letter of its name when there is no photo. */
@Composable
fun ItemThumb(i: Item, size: Int = 44) {
    val v = Photos.version.intValue
    val bmp = remember(i.id, v) { Photos.load(i.id, size * 3)?.asImageBitmap() }
    if (bmp != null) {
        Image(bmp, i.name, Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
    } else {
        LetterChip(i.name)
    }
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
