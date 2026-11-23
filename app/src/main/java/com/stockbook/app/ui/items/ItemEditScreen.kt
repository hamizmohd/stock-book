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
fun ItemEditScreen(nav: NavController, id: String) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel(key = "item-edit-$id") { ItemEditViewModel(app.shop, app.items, app.entries, app.policy, id) }
    val existing = vm.existing
    val base = existing ?: remember { Item(storeId = vm.storeId) }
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
    // A new item shows the everyday fields; the rest (wholesale, stock alert, batches, IMEI, sizes, raw materials,
    // barcode) open with "More details". An item being edited shows everything.
    var showDetails by rememberSaveable { mutableStateOf(existing != null) }
    val bomHint = t("Bill of materials: what is used to make 1 unit. Use Make / Production on the item page.")
    var showMore by rememberSaveable {
        mutableStateOf(existing != null && (base.gst > 0 || base.hsn.isNotBlank() || base.mrp > 0))
    }
    val formNow = listOf<Any?>(
        name, categoryId, unit, hasSec, secUnit, conversion, purchase, sale, wholesale, mrp, gst, hsn, barcode, opening,
        low, location, trackBatch, openingBatch, openingExpiry, cess, trackSerial, openingSerials, size, color, sizes,
        colors, showVariants, bom.toList(),
    )
    val formAtStart = remember { formNow }
    val leave = discardGuard(changed = formNow != formAtStart) { nav.back() }
    var pickCat by remember { mutableStateOf(false) }
    var newCat by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var nameErr by remember { mutableStateOf<String?>(null) }
    var barErr by remember { mutableStateOf<String?>(null) }
    val scan = rememberScanner { barcode = it }

    fun save(andNew: Boolean) {
        nameErr = null
        barErr = null
        val others = vm.others(base.id)
        if (name.isBlank()) {
            nameErr = "Item name can't be empty"
            return
        }
        if (others.any { it.name.equals(name.trim(), true) }) {
            nameErr = "This store already has an item with this name"
            return
        }
        if (barcode.isNotBlank() && others.any { it.barcode == barcode.trim() }) {
            barErr = "This barcode already exists"
            return
        }
        if (hasSec && (secUnit.isBlank() || num(conversion) <= 0)) {
            toast(ctx, t("Enter secondary unit and a valid conversion rate"))
            return
        }
        if (hasSec && secUnit.equals(unit, true)) {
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
            openingExpiry = if (trackBatch) openingExpiry else 0L,
            cess = num(cess).coerceAtLeast(0.0), trackSerial = trackSerial,
            variantGroup = if (showVariants && (size.isNotBlank() || color.isNotBlank() || making)) {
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
                    if (vm.save(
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
        if (!vm.save(item).ok) return // refused: the reason is on screen, the form stays open
        if (trackSerial && existing == null && openingSerials.isNotBlank() && num(opening) > 0) {
            val sn = openingSerials.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            // Opening pieces are recorded as a Stock In so each serial is known; opening stock itself stays 0.
            vm.recordOpeningSerials(item, sn)
        }
        toast(ctx, t("Saved"))
        nav.back()
        if (andNew) nav.navigate(Routes.itemEdit())
    }

    Scaffold(
        topBar = {
            BackBar(if (existing == null) "Add Item" else "Edit Item", { leave() }) {
                // Deleting an item also removes it from its bills: owner / admin only, like deleting a bill.
                if (vm.canDelete) {
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete") }
                }
            }
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().imePadding().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (existing == null) {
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
            PickField(t("Category"), vm.category(categoryId)?.name ?: "None") { pickCat = true }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                UnitField(unit, { unit = it }, "Primary unit *", Modifier.weight(1f))
                Field(
                    opening,
                    { opening = it },
                    "Opening stock",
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
                }, t("Purchase price"), Modifier.weight(1f), number = true, prefix = vm.currency)
                Field(sale, {
                    sale = it
                }, t("Sale price"), Modifier.weight(1f), number = true, prefix = vm.currency)
            }
            MoreDetailsButton(showDetails) { showDetails = !showDetails }
            if (showDetails) {
                Field(wholesale, {
                    wholesale = it
                }, t("Wholesale price (for wholesale parties)"), number = true, prefix = vm.currency)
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
                            if (openingExpiry > 0) openingExpiry.dateStr() else "Set date",
                            Modifier.weight(1f),
                        ) { pickOpenExp = true }
                    }
                }
                if (pickOpenExp) {
                    DatePick(
                        if (openingExpiry > 0) openingExpiry else System.currentTimeMillis(),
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
                        if (sizes.isNotBlank() || colors.isNotBlank()) {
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
                            bomHint,
                            fontSize = 12.sp,
                            color = TextMuted,
                        )
                    }
                }
                if (showBom) {
                    bom.forEachIndexed { idx, b ->
                        val r = vm.item(b.itemId)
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
            }
            TextButton(onClick = {
                showMore = !showMore
            }) { Text(if (showMore) "Hide HSN, GST & MRP" else "Add HSN, GST & MRP ›") }
            if (showMore) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(hsn, { hsn = it }, t("HSN code"), Modifier.weight(1f))
                    Field(mrp, {
                        mrp = it
                    }, t("MRP"), Modifier.weight(1f), number = true, prefix = vm.currency)
                }
                Text(t("GST rate"), fontSize = 13.sp, color = TextMuted)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GST_RATES.forEach { r ->
                        FilterChip(selected = gst == r, onClick = { gst = r }, label = {
                            Text(
                                if (r == 0.0) "None" else "${r.q()}%",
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
            vm.materials(base.id, bom.map { it.itemId }),
            { it.name },
            { it.unit },
            onDismiss = { pickBom = false },
        ) { bom.add(BomLine(it.id, 1.0)) }
    }
    if (pickCat) {
        PickerDialog(
            t("Select Category"),
            listOf(Category(id = "", name = "None")) + vm.categories,
            { it.name },
            onDismiss = { pickCat = false },
            onAddNew = { newCat = true },
            addLabel = "Add Category",
        ) { categoryId = it.id }
    }
    if (newCat) {
        NameDialog(t("New Category"), label = "Category name", onDismiss = { newCat = false }) { n ->
            val c = Category(name = n)
            vm.saveCategory(c)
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
        ) { if (vm.delete()) nav.popBackStack("home", false) }
    }
}
