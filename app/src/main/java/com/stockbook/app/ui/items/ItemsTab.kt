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
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import java.io.File

@Composable
fun ItemsTab(nav: NavController) {
    val ctx = LocalContext.current
    var q by rememberSaveable { mutableStateOf("") }
    var cat by rememberSaveable { mutableStateOf("") }
    var lowOnly by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    val scan = rememberScanner { code ->
        val m = Db.storeItems().firstOrNull { it.barcode == code }
        if (m != null) {
            nav.navigate(Routes.itemDetail(m.id))
        } else {
            q = code
            toast(ctx, t("No item with barcode {0}", code))
        }
    }
    var importText by remember { mutableStateOf<String?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }
            .onSuccess { importText = it }.onFailure { toast(ctx, t("Could not read the file")) }
    }
    val stock = Db.stockMap()
    val avg = Db.avgCostMap()
    val list = remember(Db.revision, Db.storeId, q, cat, lowOnly, sort) {
        Db.storeItems()
            .filter { q.isBlank() || it.name.contains(q, true) || it.barcode.contains(q) || it.hsn.contains(q) }
            .filter { cat.isEmpty() || it.categoryId == cat }
            .filter { !lowOnly || isLow(it, stock[it.id] ?: 0.0) }
            .let { l ->
                when (sort) {
                    1 -> l.sortedBy { stock[it.id] ?: 0.0 }
                    2 -> l.sortedByDescending { stock[it.id] ?: 0.0 }
                    3 -> l.sortedByDescending { it.createdAt }
                    else -> l.sortedBy { it.name.lowercase() }
                }
            }
    }
    val listValue = remember(list) { list.sumOf { (stock[it.id] ?: 0.0) * (avg[it.id] ?: 0.0) } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 12.dp, top = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(q, { q = it }, t("Search item name, barcode"), Modifier.weight(1f), onScan = scan)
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
                        if (sort == i) {
                            Icon(Icons.Default.Check, null)
                        }
                    }, onClick = {
                        sort = i
                        close()
                    })
                }
                HorizontalDivider()
                if (Session.canManageItems) {
                    DropdownMenuItem(text = { Text(t("Manage Categories")) }, leadingIcon = {
                        Icon(
                            Icons.Default.Category,
                            null,
                        )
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
                        shareFile(ctx, "text/csv", "Save or send template") { itemTemplateCsv(ctx) }
                    })
                }
                DropdownMenuItem(
                    text = {
                        Text(t("Print barcode labels"))
                    },
                    leadingIcon = { Icon(Icons.Default.QrCode, null) },
                    onClick = {
                        close()
                        nav.navigate(Routes.LABELS)
                    },
                )
                if (Session.canManageItems) {
                    DropdownMenuItem(
                        text = { Text(t("Price lists")) },
                        leadingIcon = { Icon(Icons.Default.Sell, null) },
                        onClick = {
                            close()
                            nav.navigate(Routes.PRICE_LISTS)
                        },
                    )
                }
                if (Db.stores.size > 1 && Session.canManageItems) {
                    DropdownMenuItem(
                        text = { Text(t("Copy items from another store")) },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                        onClick = {
                            close()
                            nav.navigate(Routes.COPY_ITEMS)
                        },
                    )
                }
                if (Session.canSeeCost) {
                    DropdownMenuItem(text = {
                        Text(t("Stock Summary PDF"))
                    }, leadingIcon = { Icon(Icons.Default.PictureAsPdf, null) }, onClick = {
                        close()
                        openFile(ctx, "application/pdf") {
                            reportPdf(
                                Db.queries,
                                ctx,
                                buildReport(Db.queries, "stock", Period.ALL.range(), "As of today"),
                            )
                        }
                    })
                }
                if (Session.canSeeCost) {
                    DropdownMenuItem(
                        text = { Text(t("Export items (CSV / Excel)")) },
                        leadingIcon = { Icon(Icons.Default.TableChart, null) },
                        onClick = {
                            close()
                            shareFile(ctx, "text/csv") {
                                reportCsv(ctx, buildReport(Db.queries, "stock", Period.ALL.range(), "As of today"))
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
            FilterChip(selected = cat.isEmpty() && !lowOnly, onClick = {
                cat = ""
                lowOnly = false
            }, label = { Text(t("All")) })
            FilterChip(
                selected = lowOnly,
                onClick = { lowOnly = !lowOnly },
                label = { Text(t("Low Stock")) },
                leadingIcon = { Icon(Icons.Default.Warning, null, Modifier.size(16.dp)) },
            )
            Db.categories.sortedBy { it.name.lowercase() }.forEach { c ->
                FilterChip(selected = cat == c.id, onClick = {
                    cat = if (cat == c.id) "" else c.id
                }, label = { Text(c.name) })
            }
            AssistChip(
                onClick = { nav.navigate(Routes.CATEGORIES) },
                label = { Text(t("Category")) },
                leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(16.dp)) },
            )
        }
        Text(
            tn(list.size, "{0} item", "{0} items") + "  •  " + t("Stock value {0}", money(listValue)),
            fontSize = 12.sp,
            color = TextMuted,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (list.isEmpty()) {
            EmptyState(
                Icons.Default.Inventory2,
                if (Db.storeItems().isEmpty()) "No items in this store" else "No item found",
                if (Db.storeItems().isEmpty()) "Tap Add Item to add your first item" else "",
            )
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
            items(list, key = {
                it.id
            }) { i -> ItemRow(i, stock[i.id] ?: 0.0) { nav.navigate(Routes.itemDetail(i.id)) } }
        }
    }
    importText?.let { text ->
        ConfirmDialog(
            t("Import items?"),
            "Items will be added to ${Db.currentStore.name}. Items with the same name get their prices and details " +
                "updated; their stock is not changed. " +
                "In Excel, use File → Save As → CSV. Columns: " + ITEM_CSV_HEADERS.joinToString(", "),
            "Import",
            onDismiss = { importText = null },
        ) {
            val r = importItemsCsv(Db.queries, Db.itemsRepo, text)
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
            trailingIcon = { IconButton(onClick = { open = true }) { Icon(Icons.Default.ArrowDropDown, "Units") } },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 320.dp)) {
            val used = Db.items.map { it.unit } + Db.items.map { it.secUnit }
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
