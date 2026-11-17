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
        if (m !=
            null
        ) {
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
                        if (sort ==
                            i
                        ) {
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
                if (Db.stores.size > 1 &&
                    Session.canManageItems
                ) {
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
                            reportPdf(ctx, buildReport("stock", Period.ALL.range(), "As of today"))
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
                                reportCsv(ctx, buildReport("stock", Period.ALL.range(), "As of today"))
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
                    cat = if (cat ==
                        c.id
                    ) {
                        ""
                    } else {
                        c.id
                    }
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
            val r = importItemsCsv(text)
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
    if (bmp !=
        null
    ) {
        Image(bmp, i.name, Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
    } else {
        LetterChip(i.name)
    }
}

/** Photo box with Camera / Gallery / Remove for the item form. */
@Composable
private fun PhotoPicker(itemId: String) {
    val ctx = LocalContext.current
    val v = Photos.version.intValue
    val bmp = remember(itemId, v) { Photos.load(itemId, 600)?.asImageBitmap() }
    var camUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && !Photos.save(ctx, itemId, uri)) toast(ctx, t("Could not use this photo"))
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = camUri
        if (ok && u != null && !Photos.save(ctx, itemId, u)) toast(ctx, t("Could not save the photo"))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(96.dp).clip(RoundedCornerShape(16.dp)).background(CardGray),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bmp, "Item photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(Icons.Default.AddAPhoto, null, tint = TextMuted, modifier = Modifier.size(32.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            run {
                OutlinedButton(onClick = {
                    runCatching {
                        val f = File(ctx.cacheDir, "camera_tmp.jpg")
                        FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", f)
                    }.onSuccess {
                        camUri = it
                        camera.launch(it)
                    }.onFailure { toast(ctx, t("Camera not available, use Gallery")) }
                }, Modifier.widthIn(min = 150.dp)) {
                    Icon(Icons.Default.PhotoCamera, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("Camera"), maxLines = 1)
                }
                OutlinedButton(onClick = {
                    gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }, Modifier.widthIn(min = 150.dp)) {
                    Icon(Icons.Default.Image, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("Gallery"), maxLines = 1)
                }
            }
            if (bmp != null) TextButton(onClick = { Photos.delete(itemId) }) { Text(t("Remove photo"), color = OutRed) }
        }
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

@Composable
fun ItemEditScreen(nav: NavController, id: String) {
    val ctx = LocalContext.current
    val existing = remember { Db.item(id) }
    val base = existing ?: Item(storeId = Db.storeId)
    var name by rememberSaveable { mutableStateOf(base.name) }
    var categoryId by rememberSaveable { mutableStateOf(base.categoryId ?: "") }
    var unit by rememberSaveable { mutableStateOf(base.unit) }
    var hasSec by rememberSaveable { mutableStateOf(base.hasSecUnit) }
    var secUnit by rememberSaveable { mutableStateOf(base.secUnit) }
    var conversion by rememberSaveable { mutableStateOf(base.conversion.field()) }
    var purchase by rememberSaveable { mutableStateOf(base.purchasePrice.field()) }
    var sale by rememberSaveable { mutableStateOf(base.salePrice.field()) }
    var wholesale by rememberSaveable { mutableStateOf(base.wholesalePrice.field()) }
    var mrp by rememberSaveable { mutableStateOf(base.mrp.field()) }
    var gst by rememberSaveable { mutableDoubleStateOf(base.gst) }
    var hsn by rememberSaveable { mutableStateOf(base.hsn) }
    var barcode by rememberSaveable { mutableStateOf(base.barcode) }
    var opening by rememberSaveable { mutableStateOf(base.openingStock.field()) }
    var low by rememberSaveable { mutableStateOf(base.lowStock.field()) }
    var location by rememberSaveable { mutableStateOf(base.location) }
    var trackBatch by rememberSaveable { mutableStateOf(base.trackBatch) }
    var openingBatch by rememberSaveable { mutableStateOf(base.openingBatch) }
    var openingExpiry by rememberSaveable { mutableLongStateOf(base.openingExpiry) }
    var pickOpenExp by remember { mutableStateOf(false) }
    var cess by rememberSaveable { mutableStateOf(base.cess.field()) }
    var trackSerial by rememberSaveable { mutableStateOf(base.trackSerial) }
    var openingSerials by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableStateOf(base.size) }
    var color by rememberSaveable { mutableStateOf(base.color) }
    var sizes by rememberSaveable { mutableStateOf("") }
    var colors by rememberSaveable { mutableStateOf("") }
    var showVariants by rememberSaveable { mutableStateOf(base.variantGroup.isNotBlank()) }
    val bom = remember { mutableStateListOf<BomLine>().apply { addAll(base.bom) } }
    var showBom by rememberSaveable { mutableStateOf(base.bom.isNotEmpty()) }
    var pickBom by remember { mutableStateOf(false) }
    var showMore by rememberSaveable {
        mutableStateOf(existing != null && (base.gst > 0 || base.hsn.isNotBlank() || base.mrp > 0))
    }
    var pickCat by remember { mutableStateOf(false) }
    var newCat by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var nameErr by remember { mutableStateOf<String?>(null) }
    var barErr by remember { mutableStateOf<String?>(null) }
    val scan = rememberScanner { barcode = it }

    fun save(andNew: Boolean) {
        nameErr = null
        barErr = null
        val others = Db.items.filter { it.storeId == base.storeId && it.id != base.id }
        if (name.isBlank()) {
            nameErr = "Item name can't be empty"
            return
        }
        if (others.any { it.name.equals(name.trim(), true) }) {
            nameErr =
                "This store already has an item with this name"
            return
        }
        if (barcode.isNotBlank() &&
            others.any { it.barcode == barcode.trim() }
        ) {
            barErr = "This barcode already exists"
            return
        }
        if (hasSec &&
            (secUnit.isBlank() || num(conversion) <= 0)
        ) {
            toast(ctx, t("Enter secondary unit and a valid conversion rate"))
            return
        }
        if (hasSec &&
            secUnit.equals(unit, true)
        ) {
            toast(ctx, t("Secondary unit can't be same as primary unit"))
            return
        }
        val sizeList = sizes.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val colorList = colors.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val making = existing == null && (sizeList.size + colorList.size) > 0
        val item = base.copy(
            name = name.trim(), categoryId = categoryId.ifBlank { null }, unit = unit.ifBlank { "PCS" },
            secUnit = if (hasSec) secUnit.trim() else "", conversion = if (hasSec) num(conversion) else 0.0,
            purchasePrice = num(
                purchase,
            ),
            salePrice = num(sale), wholesalePrice = num(wholesale), mrp = num(mrp), gst = gst, hsn = hsn.trim(),
            barcode = barcode.trim(), openingStock = num(opening), lowStock = num(low), location = location.trim(),
            trackBatch = trackBatch, openingBatch = if (trackBatch) openingBatch.trim() else "",
            openingExpiry = if (trackBatch) {
                openingExpiry
            } else {
                0L
            },
            cess = num(cess).coerceAtLeast(0.0), trackSerial = trackSerial,
            variantGroup = if (showVariants &&
                (size.isNotBlank() || color.isNotBlank() || making)
            ) {
                base.variantGroup.ifBlank { name.trim() }
            } else {
                ""
            },
            size = size.trim(), color = color.trim(),
            bom = bom.filter { it.qty > 0 && it.itemId != base.id }.toList(),
        )
        if (making) {
            // One item per size × colour, e.g. "T-Shirt - M - Red", all in the same variant group.
            val combos = (sizeList.ifEmpty { listOf("") }).flatMap { sz ->
                (colorList.ifEmpty { listOf("") }).map { c ->
                    sz to
                        c
                }
            }
            var made = 0
            combos.forEach { (sz, c) ->
                val n = listOf(name.trim(), sz, c).filter { it.isNotBlank() }.joinToString(" - ")
                if (others.none { it.name.equals(n, true) }) {
                    if (Db.saveItem(
                            item.copy(
                                id = newId(),
                                name = n,
                                size = sz,
                                color = c,
                                variantGroup = name.trim(),
                                barcode = "",
                            ),
                        ).ok
                    ) {
                        made++
                    }
                }
            }
            toast(ctx, tn(made, "{0} variant added", "{0} variants added"))
            nav.back()
            return
        }
        if (!Db.saveItem(item).ok) return // refused: the reason is on screen, the form stays open
        if (trackSerial && existing == null && openingSerials.isNotBlank() && num(opening) > 0) {
            val sn = openingSerials.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            // Opening pieces are recorded as a Stock In so each serial is known; opening stock itself stays 0.
            Db.saveItem(item.copy(openingStock = 0.0))
            Db.saveEntry(
                Entry(
                    type = EntryType.STOCK_IN,
                    storeId = item.storeId,
                    lines = listOf(
                        EntryLine(
                            item.id,
                            item.name,
                            sn.size.toDouble(),
                            item.purchasePrice,
                            0.0,
                            item.unit,
                            serials = sn.joinToString(", "),
                        ),
                    ),
                    remark = "Opening stock",
                ),
            )
        }
        toast(ctx, t("Saved"))
        nav.back()
        if (andNew) nav.navigate(Routes.itemEdit())
    }

    Scaffold(
        topBar = {
            BackBar(if (existing == null) "Add Item" else "Edit Item", { nav.back() }) {
                // Deleting an item also removes it from its bills: owner / admin only, like deleting a bill.
                if (existing != null &&
                    Session.canDelete
                ) {
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete") }
                }
            }
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().imePadding().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (existing ==
                    null
                ) {
                    OutlinedButton(onClick = {
                        save(true)
                    }, Modifier.weight(1f).height(52.dp)) { Text(t("Save & New")) }
                }
                Button(onClick = { save(false) }, Modifier.weight(1f).height(52.dp)) { Text(t("Save")) }
            }
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PhotoPicker(base.id)
            Field(name, {
                name = it
                nameErr = null
            }, t("Item name *"), error = nameErr)
            PickField(t("Category"), Db.category(categoryId)?.name ?: "None") { pickCat = true }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                UnitField(unit, { unit = it }, "Primary unit *", Modifier.weight(1f))
                Field(
                    opening,
                    { opening = it },
                    if (existing ==
                        null
                    ) {
                        "Opening stock"
                    } else {
                        "Opening stock"
                    },
                    Modifier.weight(1f),
                    number = true,
                )
            }
            Row(
                Modifier.fillMaxWidth().clickable {
                    hasSec = !hasSec
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(hasSec, { hasSec = it })
                Text(t("Add secondary unit (e.g. 1 BOX = 12 PCS)"))
            }
            if (hasSec) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("1 ${unit.ifBlank { t("unit") }} =", fontWeight = FontWeight.Medium)
                    Field(conversion, { conversion = it }, t("Rate"), Modifier.weight(1f), number = true)
                    UnitField(secUnit, { secUnit = it }, "Secondary unit", Modifier.weight(1.3f))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(purchase, {
                    purchase = it
                }, t("Purchase price"), Modifier.weight(1f), number = true, prefix = Db.settings.currency)
                Field(sale, {
                    sale = it
                }, t("Sale price"), Modifier.weight(1f), number = true, prefix = Db.settings.currency)
            }
            Field(wholesale, {
                wholesale = it
            }, t("Wholesale price (for wholesale parties)"), number = true, prefix = Db.settings.currency)
            // One per row: side by side these two labels wrapped onto two lines on a normal phone.
            Field(low, { low = it }, t("Low stock alert qty"), number = true)
            Field(location, { location = it }, t("Item location / rack"))
            Row(
                Modifier.fillMaxWidth().clickable {
                    trackBatch = !trackBatch
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(trackBatch, { trackBatch = it })
                Column {
                    Text(t("Track batch & expiry"), fontWeight = FontWeight.Medium)
                    Text(
                        t("For medicines, food, cosmetics. Stock is kept per batch."),
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                }
            }
            if (trackBatch && num(opening) > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(openingBatch, { openingBatch = it }, t("Opening stock batch"), Modifier.weight(1f))
                    PickField(
                        t("Expiry"),
                        if (openingExpiry >
                            0
                        ) {
                            openingExpiry.dateStr()
                        } else {
                            "Set date"
                        },
                        Modifier.weight(1f),
                    ) { pickOpenExp = true }
                }
            }
            if (pickOpenExp) {
                DatePick(
                    if (openingExpiry >
                        0
                    ) {
                        openingExpiry
                    } else {
                        System.currentTimeMillis()
                    },
                    { pickOpenExp = false },
                ) { openingExpiry = it }
            }
            Row(
                Modifier.fillMaxWidth().clickable {
                    trackSerial = !trackSerial
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(trackSerial, { trackSerial = it })
                Column {
                    Text(t("Track serial no. / IMEI"), fontWeight = FontWeight.Medium)
                    Text(
                        t("For mobiles and electronics. Each piece has its own number on bills."),
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                }
            }
            if (trackSerial && existing == null && num(opening) > 0) {
                Field(openingSerials, {
                    openingSerials = it
                }, t("Serial no. / IMEI of opening stock (comma or new line)"), singleLine = false)
            }
            Row(
                Modifier.fillMaxWidth().clickable {
                    showVariants = !showVariants
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(showVariants, { showVariants = it })
                Column {
                    Text(t("Sizes / colours (variants)"), fontWeight = FontWeight.Medium)
                    Text(
                        t("For clothes, shoes, paint. Each size and colour has its own stock."),
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                }
            }
            if (showVariants) {
                if (existing == null) {
                    Field(sizes, { sizes = it }, t("Sizes, comma separated (e.g. S, M, L, XL)"))
                    Field(colors, { colors = it }, t("Colours, comma separated (e.g. Red, Blue)"))
                    val n =
                        maxOf(1, sizes.split(',').count { it.isNotBlank() }) *
                            maxOf(1, colors.split(',').count { it.isNotBlank() })
                    if (sizes.isNotBlank() ||
                        colors.isNotBlank()
                    ) {
                        Text(
                            t("{0} items will be made, one for each size and colour", n),
                            fontSize = 12.sp,
                            color = TextMuted,
                        )
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Field(size, { size = it }, t("Size"), Modifier.weight(1f))
                        Field(color, { color = it }, t("Colour"), Modifier.weight(1f))
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().clickable {
                    showBom = !showBom
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(showBom, { showBom = it })
                Column {
                    Text(t("Made from raw materials"), fontWeight = FontWeight.Medium)
                    Text(
                        t("Bill of materials: what is used to make 1 unit. Use Make / Production on the item page."),
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                }
            }
            if (showBom) {
                bom.forEachIndexed { idx, b ->
                    val r = Db.item(b.itemId)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(r?.name ?: "?", Modifier.weight(1.4f))
                        Field(b.qty.field(), { v ->
                            bom[idx] = b.copy(qty = num(v))
                        }, r?.unit ?: "", Modifier.weight(1f), number = true)
                        IconButton(onClick = {
                            bom.removeAt(idx)
                        }) { Icon(Icons.Default.Close, "Remove", tint = TextMuted) }
                    }
                }
                TextButton(onClick = { pickBom = true }) {
                    Icon(Icons.Default.Add, null)
                    Text(t("Add raw material"))
                }
            }
            Field(
                barcode,
                {
                    barcode = it
                    barErr = null
                },
                t("Barcode / item code"),
                error = barErr,
                trailing = { IconButton(onClick = scan) { Icon(Icons.Default.QrCodeScanner, "Scan") } },
            )
            TextButton(onClick = {
                showMore = !showMore
            }) { Text(if (showMore) "Hide HSN, GST & MRP" else "Add HSN, GST & MRP ›") }
            if (showMore) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(hsn, { hsn = it }, t("HSN code"), Modifier.weight(1f))
                    Field(mrp, {
                        mrp = it
                    }, t("MRP"), Modifier.weight(1f), number = true, prefix = Db.settings.currency)
                }
                Text(t("GST rate"), fontSize = 13.sp, color = TextMuted)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GST_RATES.forEach { r ->
                        FilterChip(selected = gst == r, onClick = { gst = r }, label = {
                            Text(
                                if (r ==
                                    0.0
                                ) {
                                    "None"
                                } else {
                                    "${r.q()}%"
                                },
                            )
                        })
                    }
                }
                Field(cess, { cess = it }, t("Cess % (tobacco, aerated drinks…)"), number = true)
                Text(t("Prices are entered without GST. GST is added on bills."), fontSize = 12.sp, color = TextMuted)
            }
            Spacer(Modifier.height(40.dp))
        }
    }
    if (pickBom) {
        PickerDialog(
            t("Raw material"),
            Db.storeItems().filter {
                it.id != base.id &&
                    bom.none { b -> b.itemId == it.id }
            }.sortedBy { it.name.lowercase() },
            { it.name },
            { it.unit },
            onDismiss = { pickBom = false },
        ) { bom.add(BomLine(it.id, 1.0)) }
    }
    if (pickCat) {
        PickerDialog(
            t("Select Category"),
            listOf(Category(id = "", name = "None")) + Db.categories.sortedBy { it.name.lowercase() },
            { it.name },
            onDismiss = { pickCat = false },
            onAddNew = { newCat = true },
            addLabel = "Add Category",
        ) { categoryId = it.id }
    }
    if (newCat) {
        NameDialog(t("New Category"), label = "Category name", onDismiss = { newCat = false }) { n ->
            val c = Category(name = n)
            Db.saveCategory(c)
            categoryId = c.id
        }
    }
    if (confirmDelete) {
        ConfirmDialog(
            t("Delete item?"),
            t(
                "You will lose all the data of this item (it will also be removed from its entries) and will not be able to get it back.",
            ),
            onDismiss = { confirmDelete = false },
        ) { if (Db.deleteItem(base.id).ok) nav.popBackStack("home", false) }
    }
}
