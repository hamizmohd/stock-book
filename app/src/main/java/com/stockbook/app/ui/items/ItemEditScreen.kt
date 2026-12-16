@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import android.content.Context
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
import androidx.compose.runtime.saveable.listSaver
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
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import java.io.File

@Composable
fun ItemEditScreen(nav: NavController, id: String, scannedBarcode: String = "", newName: String = "") {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel(key = "item-edit-$id") { ItemEditViewModel(app.shop, app.items, app.entries, app.policy, id) }
    val existing = vm.existing
    val isNew = existing == null
    val base = existing ?: remember { Item(storeId = vm.storeId, name = newName) }
    // A new item shows the everyday fields; the rest (wholesale, stock alert, batches, IMEI, sizes, raw materials,
    // barcode) open with "More details". An item being edited shows everything.
    val form = rememberSaveable(saver = ItemForm.saver(base, scannedBarcode, isNew)) {
        ItemForm(base, scannedBarcode, isNew)
    }
    val formAtStart = remember { form.snapshot() }
    val changed = form.snapshot() != formAtStart
    val leave = discardGuard(changed = changed) { nav.back() }
    // Fix units (F8) changes the item itself, so this form closes rather than stay open with the old unit and prices.
    var askFix by remember { mutableStateOf(false) }
    val goFix = {
        val here = nav.currentBackStackEntry?.destination?.id
        nav.navigate(Routes.unitFix(base.id)) { if (here != null) popUpTo(here) { inclusive = true } }
    }
    if (askFix) {
        ConfirmDialog(t("Discard changes?"), t("What you typed will be lost."), t("Discard"), { askFix = false }) {
            askFix = false
            goFix()
        }
    }
    var pickCat by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scan = rememberScanner { form.barcode = it }

    fun save(andNew: Boolean) {
        val saved = form.save(vm, base, ctx)
        if (saved == ItemSaved.NO) return
        nav.back()
        if (andNew && saved == ItemSaved.ONE) nav.navigate(Routes.itemEdit())
    }

    Scaffold(
        topBar = {
            BackBar(t(if (isNew) "Add item" else "Edit item"), { leave() }) {
                // Deleting an item also removes it from its bills: owner / admin only, like deleting a bill.
                if (vm.canDelete) {
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, t("Delete")) }
                }
            }
        },
        bottomBar = { ItemSaveBar(isNew, onSave = ::save) },
    ) { pad ->
        val fixUnits = { if (changed) askFix = true else goFix() }
        ItemFormFields(
            form, vm, base.id, Modifier.padding(pad),
            onPickCategory = { pickCat = true },
            onFixUnits = fixUnits.takeIf { vm.canFixUnits },
            onScan = scan,
        )
    }
    if (pickCat) CategoryPicker(vm, onDismiss = { pickCat = false }) { form.categoryId = it }
    if (confirmDelete) {
        ItemDeleteDialog(vm.billCount, onDismiss = { confirmDelete = false }) {
            if (vm.delete()) nav.popBackStack("home", false)
        }
    }
}

/** Photo, name, category, units, prices and tax; the rest under "More details". */
@Composable
private fun ItemFormFields(
    form: ItemForm,
    vm: ItemEditViewModel,
    itemId: String,
    modifier: Modifier,
    onPickCategory: () -> Unit,
    onFixUnits: (() -> Unit)?,
    onScan: () -> Unit,
) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(Space.L),
        verticalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        PhotoPicker(itemId)
        Field(form.name, {
            form.name = it
            form.nameErr = null
        }, t("Item name *"), error = form.nameErr)
        PickField(t("Category"), vm.category(form.categoryId)?.name ?: t("None"), onClick = onPickCategory)
        UnitFields(form, onFixUnits = onFixUnits)
        PriceFields(form, vm.currency)
        CustomFieldInputs(vm.fieldDefs, form.fieldValues) { form.fieldValues = it }
        MoreDetailsButton(form.showDetails) { form.showDetails = !form.showDetails }
        if (form.showDetails) {
            StockOptions(form, vm.currency)
            VariantFields(form)
            BomFields(form, vm, itemId)
            CodeFields(form, onScan = onScan)
        }
        TaxFields(form, vm.currency)
        Spacer(Modifier.height(Space.Huge))
    }
}

/** What Save did: nothing (a problem was shown), made the size / colour variants, or saved the one item. */
private enum class ItemSaved { NO, VARIANTS, ONE }

/** Checks and saves the form; a new item with sizes or colours becomes one item per variant. */
private fun ItemForm.save(vm: ItemEditViewModel, base: Item, ctx: Context): ItemSaved {
    val others = vm.others(base.id)
    val problem = problem(others, vm.fieldDefs)
    if (problem != null) {
        if (problem.isNotEmpty()) toast(ctx, problem)
        return ItemSaved.NO
    }
    val combos = variantCombos()
    val item = item(base, making = combos.isNotEmpty())
    if (combos.isNotEmpty()) {
        val made = combos.count { (sz, c) -> saveVariant(vm, item, others, sz, c) }
        toast(ctx, tn(made, "{0} variant added", "{0} variants added"))
        return ItemSaved.VARIANTS
    }
    if (!vm.save(item).ok) return ItemSaved.NO // refused: the reason is on screen, the form stays open
    // Opening pieces are recorded as a Stock In so each serial is known; opening stock itself stays 0.
    if (wantsOpeningSerials()) vm.recordOpeningSerials(item, openingSerialList())
    toast(ctx, t("Saved"))
    return ItemSaved.ONE
}

/** Saves one size × colour of a new item, e.g. "T-Shirt - M - Red", unless the store already has that name. */
private fun saveVariant(vm: ItemEditViewModel, item: Item, others: List<Item>, size: String, color: String): Boolean {
    val group = item.name
    val n = listOf(group, size, color).filter { it.isNotBlank() }.joinToString(" - ")
    return others.none { it.name.equals(n, true) } &&
        vm.save(item.copy(id = newId(), name = n, size = size, color = color, variantGroup = group, barcode = "")).ok
}

/** The item as it is being typed. What was typed is kept when the phone turns ([saver]). */
private class ItemForm(base: Item, scannedBarcode: String, val isNew: Boolean) {
    var name by mutableStateOf(base.name)
    var categoryId by mutableStateOf(base.categoryId ?: "")
    var unit by mutableStateOf(base.unit)
    var hasSec by mutableStateOf(base.hasSecUnit)
    var secUnit by mutableStateOf(base.secUnit)
    var conversion by mutableStateOf(base.conversion.field())
    var purchase by mutableStateOf(base.purchasePrice.field())
    var sale by mutableStateOf(base.salePrice.field())
    var wholesale by mutableStateOf(base.wholesalePrice.field())
    var mrp by mutableStateOf(base.mrp.field())
    var gst by mutableDoubleStateOf(base.gst)
    var inclGst by mutableStateOf(base.priceInclGst)
    var code by mutableStateOf(base.code)
    var hsn by mutableStateOf(base.hsn)
    var barcode by mutableStateOf(base.barcode.ifBlank { scannedBarcode })
    var opening by mutableStateOf(base.openingStock.field())
    var low by mutableStateOf(base.lowStock.field())
    var location by mutableStateOf(base.location)
    var trackBatch by mutableStateOf(base.trackBatch)
    var openingBatch by mutableStateOf(base.openingBatch)
    var openingExpiry by mutableLongStateOf(base.openingExpiry)
    var cess by mutableStateOf(base.cess.field())
    var trackSerial by mutableStateOf(base.trackSerial)
    var openingSerials by mutableStateOf("")
    var size by mutableStateOf(base.size)
    var color by mutableStateOf(base.color)
    var sizes by mutableStateOf("")
    var colors by mutableStateOf("")
    var showVariants by mutableStateOf(base.variantGroup.isNotBlank())
    val bom = mutableStateListOf<BomLine>().apply { addAll(base.bom) }
    var showBom by mutableStateOf(base.bom.isNotEmpty())

    // The owner's own fields (Settings → Custom fields); values of fields deleted since stay on the item.
    var fieldValues by mutableStateOf(base.fields)
    var showDetails by mutableStateOf(!isNew)
    var showMore by mutableStateOf(!isNew && (base.gst > 0 || base.hsn.isNotBlank() || base.mrp > 0))
    var nameErr by mutableStateOf<String?>(null)
    var barErr by mutableStateOf<String?>(null)
    var codeErr by mutableStateOf<String?>(null)

    /** Everything typed, to tell whether Back would lose changes (opening sections does not count). */
    fun snapshot(): List<Any?> = TEXTS.map { it.get(this) } + EDIT_FLAGS.map { it.get(this) } +
        listOf(gst, openingExpiry, bom.toList(), fieldValues)

    /**
     * Checks what was typed against the store's [others] items. Null when it can be saved; otherwise what to tell
     * the owner, or "" when the field's own error says it.
     */
    fun problem(others: List<Item>, fieldDefs: List<CustomField>): String? {
        barErr = null
        nameErr = when {
            name.isBlank() -> "Item name can't be empty"
            others.any { it.name.equals(name.trim(), true) } -> "This store already has an item with this name"
            else -> null
        }
        val missing = missingRequired(fieldDefs, fieldValues).firstOrNull()
        return when {
            nameErr != null -> ""

            missing != null -> t("Fill in {0}", missing)

            barcode.isNotBlank() && others.any { it.barcode == barcode.trim() } -> {
                barErr = "This barcode already exists"
                ""
            }

            else -> {
                codeErr = "Another item already has this code".takeIf {
                    code.isNotBlank() && others.any { !it.archived && it.code.equals(code.trim(), true) }
                }
                if (codeErr != null) "" else unitProblem()
            }
        }
    }

    private fun unitProblem(): String? = when {
        !hasSec -> null
        secUnit.isBlank() || num(conversion) <= 0 -> t("Enter secondary unit and a valid conversion rate")
        secUnit.equals(unit, true) -> t("Secondary unit can't be same as primary unit")
        else -> null
    }

    private fun commaList(text: String) = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** For a new item with sizes or colours: every size × colour to make (one may be ""); otherwise none. */
    fun variantCombos(): List<Pair<String, String>> {
        val sizeList = commaList(sizes)
        val colorList = commaList(colors)
        if (!isNew || sizeList.size + colorList.size == 0) return emptyList()
        return sizeList.ifEmpty { listOf("") }
            .flatMap { sz -> colorList.ifEmpty { listOf("") }.map { c -> sz to c } }
    }

    /** The item as typed, tidied; [making] when it is the pattern for new size / colour variants. */
    fun item(base: Item, making: Boolean): Item {
        val inGroup = making || size.isNotBlank() || color.isNotBlank()
        return base.copy(
            name = name.trim(), categoryId = categoryId.ifBlank { null }, unit = unit.ifBlank { "PCS" },
            secUnit = if (hasSec) secUnit.trim() else "", conversion = if (hasSec) num(conversion) else 0.0,
            purchasePrice = num(purchase),
            salePrice = num(sale), wholesalePrice = num(wholesale), mrp = num(mrp), gst = gst, hsn = hsn.trim(),
            priceInclGst = inclGst,
            code = code.trim().uppercase(),
            barcode = barcode.trim(), openingStock = num(opening), lowStock = num(low), location = location.trim(),
            trackBatch = trackBatch, openingBatch = if (trackBatch) openingBatch.trim() else "",
            openingExpiry = if (trackBatch) openingExpiry else 0L,
            cess = num(cess).coerceAtLeast(0.0), trackSerial = trackSerial,
            variantGroup = if (showVariants && inGroup) base.variantGroup.ifBlank { name.trim() } else "",
            size = size.trim(), color = color.trim(),
            bom = bom.filter { it.qty > 0 && it.itemId != base.id }.toList(),
            fields = fieldValues.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() },
        )
    }

    /** A new item tracking serials, with opening stock and its serial numbers typed. */
    fun wantsOpeningSerials(): Boolean = isNew && trackSerial && openingSerials.isNotBlank() && num(opening) > 0

    fun openingSerialList(): List<String> =
        openingSerials.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    companion object {
        private val TEXTS = listOf(
            ItemForm::name, ItemForm::categoryId, ItemForm::unit, ItemForm::secUnit, ItemForm::conversion,
            ItemForm::purchase, ItemForm::sale, ItemForm::wholesale, ItemForm::mrp, ItemForm::code, ItemForm::hsn,
            ItemForm::barcode, ItemForm::opening, ItemForm::low, ItemForm::location, ItemForm::openingBatch,
            ItemForm::cess, ItemForm::openingSerials, ItemForm::size, ItemForm::color, ItemForm::sizes,
            ItemForm::colors,
        )
        private val EDIT_FLAGS = listOf(
            ItemForm::hasSec, ItemForm::inclGst, ItemForm::trackBatch, ItemForm::trackSerial, ItemForm::showVariants,
        )
        private val VIEW_FLAGS = listOf(ItemForm::showBom, ItemForm::showDetails, ItemForm::showMore)

        fun saver(base: Item, scannedBarcode: String, isNew: Boolean) = listSaver<ItemForm, Any>(
            save = { f ->
                listOf<Any>(f.gst, f.openingExpiry) + (EDIT_FLAGS + VIEW_FLAGS).map { it.get(f) } +
                    TEXTS.map { it.get(f) }
            },
            restore = { v ->
                ItemForm(base, scannedBarcode, isNew).apply {
                    gst = v[0] as Double
                    openingExpiry = v[1] as Long
                    val flags = EDIT_FLAGS + VIEW_FLAGS
                    flags.forEachIndexed { i, p -> p.set(this, v[2 + i] as Boolean) }
                    TEXTS.forEachIndexed { i, p -> p.set(this, v[2 + flags.size + i] as String) }
                }
            },
        )
    }
}

/** Save, and for a new item also "Save & new". */
@Composable
private fun ItemSaveBar(isNew: Boolean, onSave: (andNew: Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Surface2).navigationBarsPadding().imePadding().padding(Space.M),
        horizontalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        if (isNew) {
            OutlinedButton(onClick = { onSave(true) }, Modifier.weight(1f).height(52.dp)) { Text(t("Save & new")) }
        }
        Button(onClick = { onSave(false) }, Modifier.weight(1f).height(52.dp)) { Text(t("Save")) }
    }
}

/** Main unit and opening stock, the optional second unit, and (for a saved item) "Fix units". */
@Composable
private fun UnitFields(form: ItemForm, onFixUnits: (() -> Unit)?) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        if (form.isNew) {
            UnitField(form.unit, { form.unit = it }, t("Primary unit *"), Modifier.weight(1f))
        } else {
            // Every quantity of a saved item is kept in its main unit, so changing it is a correction of
            // them all (F8), not a new name typed here.
            OutlinedTextField(
                form.unit,
                {},
                Modifier.weight(1f),
                readOnly = true,
                label = { Text(t("Primary unit *")) },
                singleLine = true,
                colors = fieldColors(),
            )
        }
        Field(form.opening, { form.opening = it }, t("Opening stock"), Modifier.weight(1f), number = true)
    }
    Row(
        Modifier.fillMaxWidth().checkRow(form.hasSec) { form.hasSec = it },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(form.hasSec, null)
        Text(t("Add a second unit (main unit BOX, second unit PCS: 1 BOX = 12 PCS)"))
    }
    if (onFixUnits != null) {
        TextButton(onClick = onFixUnits) { Text(t("Main unit wrong? Fix units")) }
    }
    if (form.hasSec) SecondUnitFields(form)
}

/** "1 BOX = 12 PCS", with a warning (and, on a new item, a swap) when it reads the wrong way round. */
@Composable
private fun SecondUnitFields(form: ItemForm) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S), verticalAlignment = Alignment.CenterVertically) {
        Text("1 ${form.unit.ifBlank { t("unit") }} =", fontWeight = FontWeight.Medium)
        Field(form.conversion, { form.conversion = it }, t("Rate"), Modifier.weight(1f), number = true)
        UnitField(form.secUnit, { form.secUnit = it }, t("Secondary unit"), Modifier.weight(1.3f))
    }
    // "1 PCS = 0.08 BOX" is nearly always the units the wrong way round: say so, and swap them on a new item
    // (an item with stock or bills keeps its main unit, as its quantities are kept in it).
    val rate = num(form.conversion)
    if (rate > 0 && rate < 1 && form.secUnit.isNotBlank()) {
        Text(
            t(
                "Is 1 {0} really less than 1 {1}? The main unit is usually the bigger one: 1 BOX = 12 PCS.",
                form.unit,
                form.secUnit,
            ),
            style = SbType.BodySmall,
            color = Amber,
        )
        if (form.isNew) {
            TextButton(onClick = {
                val old = form.unit
                form.unit = form.secUnit
                form.secUnit = old
                form.conversion = (1 / rate).field()
            }) { Text(t("Swap units")) }
        }
    }
}

/** Purchase and sale price side by side. */
@Composable
private fun PriceFields(form: ItemForm, currency: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Field(form.purchase, {
            form.purchase = it
        }, t("Purchase price"), Modifier.weight(1f), number = true, prefix = currency)
        Field(form.sale, {
            form.sale = it
        }, t("Sale price"), Modifier.weight(1f), number = true, prefix = currency)
    }
}

/** Wholesale price, stock alert, rack, and batch / serial tracking with their opening stock. */
@Composable
private fun StockOptions(form: ItemForm, currency: String) {
    var pickOpenExp by remember { mutableStateOf(false) }
    Field(form.wholesale, {
        form.wholesale = it
    }, t("Wholesale price (for wholesale parties)"), number = true, prefix = currency)
    // One per row: side by side these two labels wrapped onto two lines on a normal phone.
    Field(form.low, { form.low = it }, t("Low stock alert qty"), number = true)
    Field(form.location, { form.location = it }, t("Item location / rack"))
    CheckRow(form.trackBatch, {
        form.trackBatch = it
    }, t("Track batch & expiry"), t("For medicines, food, cosmetics. Stock is kept per batch."))
    if (form.trackBatch && num(form.opening) > 0) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            Field(form.openingBatch, { form.openingBatch = it }, t("Opening stock batch"), Modifier.weight(1f))
            PickField(
                t("Expiry"),
                if (form.openingExpiry > 0) form.openingExpiry.dateStr() else "Set date",
                Modifier.weight(1f),
            ) { pickOpenExp = true }
        }
    }
    if (pickOpenExp) {
        DatePick(
            if (form.openingExpiry > 0) form.openingExpiry else System.currentTimeMillis(),
            { pickOpenExp = false },
        ) { form.openingExpiry = it }
    }
    CheckRow(
        form.trackSerial,
        { form.trackSerial = it },
        t("Track serial no. / IMEI"),
        t("For mobiles and electronics. Each piece has its own number on bills."),
    )
    if (form.trackSerial && form.isNew && num(form.opening) > 0) {
        Field(form.openingSerials, {
            form.openingSerials = it
        }, t("Serial no. / IMEI of opening stock (comma or new line)"), singleLine = false)
    }
}

/** Sizes and colours: on a new item, the lists to make one item each; on a saved one, its own size and colour. */
@Composable
private fun VariantFields(form: ItemForm) {
    CheckRow(
        form.showVariants,
        { form.showVariants = it },
        t("Sizes / colours (variants)"),
        t("For clothes, shoes, paint. Each size and colour has its own stock."),
    )
    if (!form.showVariants) return
    if (form.isNew) {
        Field(form.sizes, { form.sizes = it }, t("Sizes, comma separated (e.g. S, M, L, XL)"))
        Field(form.colors, { form.colors = it }, t("Colours, comma separated (e.g. Red, Blue)"))
        val n = maxOf(1, form.sizes.split(',').count { it.isNotBlank() }) *
            maxOf(1, form.colors.split(',').count { it.isNotBlank() })
        if (form.sizes.isNotBlank() || form.colors.isNotBlank()) {
            Text(
                t("{0} items will be made, one for each size and colour", n),
                style = SbType.Caption,
                color = TextMuted,
            )
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            Field(form.size, { form.size = it }, t("Size"), Modifier.weight(1f))
            Field(form.color, { form.color = it }, t("Colour"), Modifier.weight(1f))
        }
    }
}

/** The raw materials used to make one unit of the item, with how much of each. */
@Composable
private fun BomFields(form: ItemForm, vm: ItemEditViewModel, itemId: String) {
    var pickBom by remember { mutableStateOf(false) }
    val bomHint = t("Bill of materials: what is used to make 1 unit. Use Make / Production on the item page.")
    CheckRow(form.showBom, { form.showBom = it }, t("Made from raw materials"), bomHint)
    if (form.showBom) {
        val bom = form.bom
        bom.forEachIndexed { idx, b ->
            val r = vm.item(b.itemId)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                Text(r?.name ?: "?", Modifier.weight(1.4f))
                Field(b.qty.field(), { v ->
                    bom[idx] = b.copy(qty = num(v))
                }, r?.unit ?: "", Modifier.weight(1f), number = true)
                IconButton(onClick = {
                    bom.removeAt(idx)
                }) { Icon(Icons.Default.Close, t("Remove"), tint = TextMuted) }
            }
        }
        TextButton(onClick = { pickBom = true }) {
            Icon(Icons.Default.Add, null)
            Text(t("Add raw material"))
        }
    }
    if (pickBom) {
        PickerDialog(
            t("Raw material"),
            vm.materials(itemId, form.bom.map { it.itemId }),
            { it.name },
            { it.unit },
            onDismiss = { pickBom = false },
        ) { form.bom.add(BomLine(it.id, 1.0)) }
    }
}

/** Barcode (typed or scanned) and the short code typed at a busy counter. */
@Composable
private fun CodeFields(form: ItemForm, onScan: () -> Unit) {
    Field(
        form.barcode,
        {
            form.barcode = it
            form.barErr = null
        },
        t("Barcode / item code"),
        error = form.barErr,
        trailing = { IconButton(onClick = onScan) { Icon(Icons.Default.QrCodeScanner, t("Scan")) } },
    )
    // B3: typed at a busy counter to find the item at once.
    Field(
        form.code,
        {
            form.code = it.take(8)
            form.codeErr = null
        },
        t("Short code for quick billing (e.g. R1)"),
        error = form.codeErr,
    )
}

/** HSN, MRP, GST rate, cess and whether the sale price includes GST, behind "Add HSN, GST & MRP". */
@Composable
private fun TaxFields(form: ItemForm, currency: String) {
    TextButton(onClick = {
        form.showMore = !form.showMore
    }) { Text(t(if (form.showMore) "Hide HSN, GST & MRP" else "Add HSN, GST & MRP ›")) }
    if (!form.showMore) return
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Field(form.hsn, { form.hsn = it }, t("HSN code"), Modifier.weight(1f))
        Field(form.mrp, { form.mrp = it }, t("MRP"), Modifier.weight(1f), number = true, prefix = currency)
    }
    Text(t("HSN code: the item's tax code, printed on GST bills."), style = SbType.Caption, color = TextMuted)
    Text(t("GST rate"), style = SbType.BodySmall, color = TextMuted)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        // An item saved at a rate GST 2.0 dropped (12%, 28%) keeps it on show until the owner picks another.
        (GST_RATES + form.gst).distinct().sorted().forEach { r ->
            FilterChip(selected = form.gst == r, onClick = { form.gst = r }, label = {
                Text(if (r == 0.0) t("None") else "${r.q()}%")
            })
        }
    }
    Field(form.cess, { form.cess = it }, t("Cess % (tobacco, aerated drinks…)"), number = true)
    // F5: retail shops think in prices with GST (MRP); the purchase price stays before tax.
    CheckRow(
        form.inclGst,
        { form.inclGst = it },
        t("Sale price includes GST"),
        if (form.inclGst) {
            t(
                "Sale bills charge the sale price as it is; the GST in it is worked out. " +
                    "The purchase price is before GST.",
            )
        } else {
            t("Prices are entered without GST. GST is added on bills.")
        },
    )
}

/** Choose a category, or add a new one and choose it. */
@Composable
private fun CategoryPicker(vm: ItemEditViewModel, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var newCat by remember { mutableStateOf(false) }
    PickerDialog(
        t("Select category"),
        listOf(Category(id = "", name = t("None"))) + vm.categories,
        { it.name },
        onDismiss = onDismiss,
        onAddNew = { newCat = true },
        addLabel = t("Add category"),
    ) { onPick(it.id) }
    if (newCat) {
        NameDialog(t("New category"), label = "Category name", onDismiss = { newCat = false }) { n ->
            val c = Category(name = n)
            vm.saveCategory(c)
            onPick(c.id)
        }
    }
}

/** Delete an item that is on no bill; an item on saved bills stays, as the bills do. */
@Composable
private fun ItemDeleteDialog(bills: Int, onDismiss: () -> Unit, onDelete: () -> Unit) {
    if (bills > 0) {
        // Saved bills stay as they were (docs/AUDIT.md finding 1), so an item on bills stays too.
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(t("This item can't be deleted")) },
            text = {
                Text(
                    tn(
                        bills,
                        "It is on {0} saved bill. Saved bills stay as they were; renaming it doesn't change them.",
                        "It is on {0} saved bills. Saved bills stay as they were; renaming it doesn't change them.",
                    ),
                )
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text(t("OK")) } },
        )
    } else {
        ConfirmDialog(
            t("Delete item?"),
            t("It is on no bill. Its details and photo are deleted and can't be brought back."),
            onDismiss = onDismiss,
            onConfirm = onDelete,
        )
    }
}
