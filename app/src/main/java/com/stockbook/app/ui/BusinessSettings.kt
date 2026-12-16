@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import java.io.File

// Business & bill settings (logo, signature, bill design, GST scheme, loyalty) and stores.

@Composable
fun BusinessScreen(nav: NavController) {
    val ctx = LocalContext.current
    val vm = viewModel { BusinessViewModel(ctx.container.settings, ctx.container.entries) }
    val f = vm.form

    fun edit(change: (BusinessForm) -> BusinessForm) = vm.onEvent(BusinessEvent.Edit(change))
    var pickState by remember { mutableStateOf(false) }
    var pickKind by remember { mutableStateOf(false) }
    var pickUpiBank by remember { mutableStateOf(false) }
    val bankAccounts = ctx.container.shop.accounts.filter { it.type == AccountType.BANK }
    var showPreview by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            BackBar(t("Business & bill settings"), { nav.back() }) {
                TextButton(onClick = { showPreview = !showPreview }) {
                    Icon(if (showPreview) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                    Spacer(Modifier.width(Space.Xs))
                    Text(t(if (showPreview) "Hide preview" else "Preview"))
                }
            }
        },
        bottomBar = {
            Button(onClick = {
                if (vm.save()) {
                    toast(ctx, t("Saved"))
                    nav.back()
                } else {
                    toast(ctx, vm.gstinProblem ?: vm.numberProblem.orEmpty())
                }
            }, modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(Space.M).height(48.dp)) {
                Text(t("Save"))
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (showPreview) BillPreviewPanel(f)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(Space.L),
                verticalArrangement = Arrangement.spacedBy(Space.S),
            ) {
                BusinessInfoSection(f, vm.gstinProblem, ::edit, onPickKind = { pickKind = true }) { pickState = true }
                PaymentSection(f, bankAccounts, ::edit) { pickUpiBank = true }
                BillDesignSection(f, ::edit)
                BillNumbersSection(f, vm.nextSaleNumber, vm.numberProblem, ::edit)
                SchemeAndLoyaltySection(f, ::edit)
            }
        }
    }
    if (pickState) {
        PickerDialog(t("Select state"), INDIAN_STATES, { it }, onDismiss = { pickState = false }) {
            edit { c -> c.copy(state = it) }
        }
    }
    ShopKindPicker(pickKind, onDismiss = { pickKind = false }) { kind ->
        edit { c -> c.copy(shopKind = kind) }
    }
    UpiBankPicker(pickUpiBank, bankAccounts, onDismiss = { pickUpiBank = false }) { id ->
        edit { c -> c.copy(upiAccountId = id) }
    }
}

/** The shop's name, owner, contacts, GSTIN and state. */
@Composable
private fun BusinessInfoSection(
    f: BusinessForm,
    gstinProblem: String?,
    edit: ((BusinessForm) -> BusinessForm) -> Unit,
    onPickKind: () -> Unit,
    onPickState: () -> Unit,
) {
    Text(t("Business information"), fontWeight = FontWeight.SemiBold)
    Field(f.name, { edit { c -> c.copy(name = it) } }, t("Business name"))
    val kindLabel = shopKinds.firstOrNull { it.first == f.shopKind }?.second?.let(::t) ?: t("Other")
    PickField(t("Shop type"), kindLabel, onClick = onPickKind)
    Field(f.owner, { edit { c -> c.copy(owner = it) } }, t("Owner name"))
    Field(f.phone, { edit { c -> c.copy(phone = it) } }, t("Phone number (shown on bill)"), phone = true)
    Field(f.email, { edit { c -> c.copy(email = it) } }, t("Email"))
    Field(f.address, {
        edit { c -> c.copy(address = it) }
    }, t("Business address"), singleLine = false, minLines = 2)
    Field(
        f.gstin,
        { value -> edit { form -> form.copy(gstin = value) } },
        t("GSTIN (optional)"),
        error = gstinProblem?.let(::t),
    )
    PickField(t("State (sets which GST applies)"), f.state.ifBlank { t("Select state") }, onClick = onPickState)
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Field(f.city, { edit { c -> c.copy(city = it) } }, t("City"), Modifier.weight(1f))
        Field(f.pincode, { v ->
            if (v.length <= 6 && v.all(Char::isDigit)) {
                edit { c -> c.copy(pincode = v) }
            }
        }, t("Pincode"), Modifier.weight(1f), number = true)
    }
}

/** UPI, bank details and footer printed on bills. */
@Composable
private fun PaymentSection(
    f: BusinessForm,
    bankAccounts: List<Account>,
    edit: ((BusinessForm) -> BusinessForm) -> Unit,
    onPickUpiBank: () -> Unit,
) {
    Spacer(Modifier.height(Space.Xs))
    Text(t("Payment details on bill"), fontWeight = FontWeight.SemiBold)
    Field(f.upi, { edit { c -> c.copy(upi = it) } }, t("UPI ID"))
    PickField(
        t("UPI bank account"),
        bankAccounts.firstOrNull { it.id == f.upiAccountId }?.name?.let(::t) ?: t("Bank account"),
        onClick = onPickUpiBank,
    )
    Field(f.bank, {
        edit { c -> c.copy(bank = it) }
    }, t("Bank details (name, account no., IFSC)"), singleLine = false, minLines = 3)
    Field(f.footer, {
        edit { c -> c.copy(footer = it) }
    }, t("Bill footer / terms"), singleLine = false, minLines = 2)
}

/** Design, logo, signature and what the bill shows. */
@Composable
private fun BillDesignSection(f: BusinessForm, edit: ((BusinessForm) -> BusinessForm) -> Unit) {
    Spacer(Modifier.height(Space.Xs))
    Text(t("Bill design"), fontWeight = FontWeight.SemiBold)
    BillDesignPicker(f, edit)
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        BrandImage(LOGO, t("Logo"), Modifier.weight(1f))
        SignatureBox(Modifier.weight(1f))
    }
    CheckRow(f.roundOff, {
        edit { c -> c.copy(roundOff = it) }
    }, t("Round off bill totals"), t("Grand total to the nearest rupee, shown as Round Off on the bill"))
    CheckRow(
        f.showBalance,
        { edit { c -> c.copy(showBalance = it) } },
        t("Show old balance on bills"),
        t("Bills for a party show what they owed before and the total due after the bill"),
    )
    BillLayoutOptions(f, edit)
}

/** Sale bill prefix and yearly numbering. */
@Composable
private fun BillNumbersSection(
    f: BusinessForm,
    nextSaleNumber: String,
    numberProblem: String?,
    edit: ((BusinessForm) -> BusinessForm) -> Unit,
) {
    Spacer(Modifier.height(Space.Xs))
    Text(t("Bill numbers"), fontWeight = FontWeight.SemiBold)
    Field(
        f.salePrefix,
        // Kept as typed (changing the text while typing confuses some keyboards); tidied when saved,
        // and the next number below shows it tidied.
        { v -> edit { c -> c.copy(salePrefix = v.take(12)) } },
        t("Sale bill prefix (optional, e.g. GM/)"),
        capitals = true,
    )
    CheckRow(
        f.yearlyNumbers,
        { edit { c -> c.copy(yearlyNumbers = it) } },
        t("Start again every financial year"),
        t("Numbers restart at 1 on 1 April, with the year in the number"),
    )
    Text(
        t("Next sale bill: {0}", nextSaleNumber) + " · " + t("Bills already made keep their numbers."),
        style = SbType.BodySmall,
        color = TextMuted,
    )
    numberProblem?.let { Text(it, style = SbType.BodySmall, color = OutRed) }
}

/** Composition scheme and loyalty points. */
@Composable
private fun SchemeAndLoyaltySection(f: BusinessForm, edit: ((BusinessForm) -> BusinessForm) -> Unit) {
    Spacer(Modifier.height(Space.Xs))
    Text(t("GST scheme"), fontWeight = FontWeight.SemiBold)
    CheckRow(
        f.composition,
        { edit { c -> c.copy(composition = it) } },
        t("Composition scheme"),
        t("No GST on sales bills (Bill of Supply). Pay a flat rate on turnover every quarter (CMP-08)."),
    )
    if (f.composition) {
        Field(f.compRate, {
            edit { c -> c.copy(compRate = it) }
        }, t("Composition rate % (traders 1%, restaurants 5%)"), number = true)
    }

    Spacer(Modifier.height(Space.Xs))
    Text(t("Loyalty points"), fontWeight = FontWeight.SemiBold)
    CheckRow(
        f.loyalty,
        { edit { c -> c.copy(loyalty = it) } },
        t("Give loyalty points to customers"),
        t("Customers earn points on sales and use them as a discount"),
    )
    if (f.loyalty) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            Field(f.per100, {
                edit { c -> c.copy(per100 = it) }
            }, t("Points per ₹100"), Modifier.weight(1f), number = true)
            Field(f.pointValue, {
                edit { c -> c.copy(pointValue = it) }
            }, t("₹ value of 1 point"), Modifier.weight(1f), number = true)
        }
    }
}

@Composable
private fun ShopKindPicker(open: Boolean, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    if (open) {
        PickerDialog(t("Shop type"), shopKinds, { t(it.second) }, onDismiss = onDismiss) { onSelect(it.first) }
    }
}

@Composable
private fun UpiBankPicker(open: Boolean, accounts: List<Account>, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    if (open) {
        PickerDialog(t("UPI bank account"), accounts, { t(it.name) }, onDismiss = onDismiss) { onSelect(it.id) }
    }
}

/** The nine bill designs and the brand colour (12 ready ones or any #RRGGBB). The preview shows the result. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BillDesignPicker(f: BusinessForm, edit: ((BusinessForm) -> BusinessForm) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        BILL_DESIGNS.forEach { (k, l) -> FilterChip(f.theme == k, { edit { c -> c.copy(theme = k) } }, { Text(t(l)) }) }
    }
    Text(t("Bill colour"), style = SbType.BodySmall, modifier = Modifier.padding(top = Space.Xs))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Space.S),
        verticalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        BILL_COLORS.forEach { rgb ->
            val picked = f.color == rgb || (rgb == DEFAULT_BILL_COLOR && f.color == 0)
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF000000 or rgb.toLong()))
                    .border(if (picked) 3.dp else 0.dp, Ink, CircleShape)
                    .clickable { edit { c -> c.copy(color = if (rgb == DEFAULT_BILL_COLOR) 0 else rgb) } }
                    .semantics { contentDescription = "#%06X".format(rgb) },
                contentAlignment = Alignment.Center,
            ) { if (picked) Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
        }
    }
    var hex by remember(f.color) { mutableStateOf(if (f.color == 0) "" else "#%06X".format(f.color)) }
    Field(hex, { v ->
        hex = v.take(7)
        parseHexColor(hex)?.let { rgb -> edit { c -> c.copy(color = rgb) } }
    }, t("Custom colour (e.g. #1A56DB)"), capitals = true)
}

/** The designs, as stored in the settings and as shown. */
private val BILL_DESIGNS = listOf(
    "classic" to "Classic",
    "modern" to "Modern",
    "simple" to "Simple",
    "bold" to "Bold",
    "elegant" to "Elegant",
    "minimal" to "Minimal",
    "retail" to "Retail",
    "wholesale" to "Wholesale",
    "stripe" to "Stripe",
)

/** The designs' own blue; choosing it stores 0 (no custom colour). */
private const val DEFAULT_BILL_COLOR = 0x1A56DB

/** Ready colours: blue, indigo, teal, green, olive, orange, red, maroon, purple, brown, slate, black. */
private val BILL_COLORS = listOf(
    DEFAULT_BILL_COLOR, 0x3730A3, 0x0F766E, 0x15803D, 0x4D7C0F, 0xC2410C,
    0xB91C1C, 0x9F1239, 0x7E22CE, 0x92400E, 0x334155, 0x111827,
)

/** "#1A56DB" or "1a56db" as 0xRRGGBB; null until it is a full 6-digit colour. */
internal fun parseHexColor(s: String): Int? = s.trim().removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)

/** Tax summary, MRP column, copies to print and terms & conditions. */
@Composable
private fun BillLayoutOptions(f: BusinessForm, edit: ((BusinessForm) -> BusinessForm) -> Unit) {
    CheckRow(
        f.taxSummary,
        { edit { c -> c.copy(taxSummary = it) } },
        t("Tax summary on bills"),
        t("Taxable value and GST for each HSN code and rate, under the items"),
    )
    CheckRow(
        f.showMrp,
        { edit { c -> c.copy(showMrp = it) } },
        t("MRP column on bills"),
        t("For items that have an MRP"),
    )
    Text(t("Copies of each sale bill"), style = SbType.BodySmall, modifier = Modifier.padding(top = Space.Xs))
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        listOf(1 to "1", 2 to "2 (Original + Duplicate)", 3 to "3 (+ Triplicate)").forEach { (n, l) ->
            FilterChip(f.copies == n, { edit { c -> c.copy(copies = n) } }, { Text(t(l), style = SbType.Caption) })
        }
    }
    Field(f.terms, {
        edit { c -> c.copy(terms = it) }
    }, t("Terms & conditions (one per line)"), singleLine = false, minLines = 3)
}

@Composable
fun StoresScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { StoresViewModel(app.shop, app.stores, app.settings) }
    val ui = vm.state
    var edit by remember { mutableStateOf<Store?>(null) }
    var del by remember { mutableStateOf<Store?>(null) }
    Scaffold(
        topBar = { BackBar(t("Manage stores"), { nav.back() }) },
        floatingActionButton = {
            AddFab(t("Add new store"), Icons.Default.Add) { edit = Store(name = "") }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            item {
                HowItWorks(
                    "stores",
                    "Keep separate stock for each shop, godown or warehouse. Tap a store to switch to it.",
                    "Move goods from one store to another with a Stock Transfer.",
                    modifier = Modifier.padding(Space.L),
                )
            }
            items(ui.rows, key = { it.store.id }) { row ->
                val s = row.store
                ListRow(
                    t(s.name),
                    supporting = tn(row.items, "{0} item", "{0} items") + " • " + t("stock {0}", row.stock.q()) +
                        (if (s.address.isNotBlank()) " • ${s.address}" else ""),
                    onClick = {
                        vm.onEvent(StoresEvent.Select(s.id))
                        nav.back()
                    },
                    leading = {
                        if (row.current) {
                            IconChip(Icons.Default.CheckCircle, InGreen, description = t("Current"))
                        } else {
                            IconChip(Icons.Default.Store)
                        }
                    },
                ) {
                    IconButton(onClick = { edit = s }) { Icon(Icons.Default.Edit, t("Rename")) }
                    if (ui.canDelete) {
                        IconButton(onClick = { del = s }) { Icon(Icons.Default.Delete, t("Delete")) }
                    }
                }
                HorizontalDivider()
            }
        }
    }
    edit?.let { s -> StoreEditDialog(s, onSave = { vm.onEvent(StoresEvent.Save(it)) }) { edit = null } }
    del?.let { s -> StoreDeleteDialog(s, onDelete = { vm.onEvent(StoresEvent.Delete(s.id)) }) { del = null } }
}

/** Add or rename a store (name and address). */
@Composable
private fun StoreEditDialog(s: Store, onSave: (Store) -> Unit, onDismiss: () -> Unit) {
    var name by remember(s.id) { mutableStateOf(s.name) }
    var address by remember(s.id) { mutableStateOf(s.address) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(if (s.name.isEmpty()) "Add Store" else "Edit Store")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Field(name, { name = it }, t("Store or godown name *"))
                Field(address, { address = it }, t("Store address & city"))
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                onSave(s.copy(name = name.trim(), address = address.trim()))
                onDismiss()
            }) { Text(t("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

/** Delete a store, only after the owner ticks that its data goes for good. */
@Composable
private fun StoreDeleteDialog(s: Store, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var agree by remember(s.id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Delete {0}?", s.name)) },
        text = {
            Column {
                Text(
                    t(
                        "You will lose all the items and entries of this store and will not be able to get them back.",
                    ),
                )
                Row(Modifier.checkRow(agree) { agree = it }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(agree, null)
                    Text(t("I agree to delete the store and its data permanently"), style = SbType.BodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = agree, onClick = {
                onDelete()
                onDismiss()
            }) {
                // Faded until the box is ticked, so it never looks ready while it can't be pressed.
                Text(t("Delete"), color = OutRed.copy(alpha = if (agree) 1f else .38f), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

/** Logo or signature picker for bills (stored next to item photos). */
@Composable
private fun BrandImage(key: String, label: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp = rememberPhoto(key, 300)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) keepPhoto(ctx, key, uri) { if (!it) toast(ctx, t("Couldn't read this picture")) }
    }
    Column(
        modifier.background(CardGray, Corners.Small).clickable { pick.launch("image/*") }.padding(Space.S),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.height(64.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (bmp != null) {
                Image(bmp, label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else {
                Icon(Icons.Default.AddPhotoAlternate, null, tint = TextMuted)
            }
        }
        Text(label, style = SbType.BodySmall, fontWeight = FontWeight.Medium)
        if (bmp != null) {
            Text(
                t("Remove"),
                style = SbType.Caption,
                color = OutRed,
                modifier = Modifier.clickable {
                    Photos.delete(key)
                }.padding(2.dp),
            )
        } else {
            Text(t("Tap to add"), style = SbType.Caption, color = TextMuted)
        }
    }
}

/**
 * Live preview: the real bill PDF for a sample sale with the settings as typed (not saved yet), made again after
 * each change (and when the logo or signature changes), shown above the form while typing.
 */
@Composable
private fun BillPreviewPanel(f: BusinessForm) {
    val ctx = LocalContext.current
    var preview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    val photos = Photos.version.intValue
    LaunchedEffect(f, photos) {
        kotlinx.coroutines.delay(300) // typing: wait for a pause
        val typed = f.applyTo(ctx.container.settings.current)
        val bmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            billPreview(ctx, typed, 900)
        }
        preview = bmp?.asImageBitmap()
        failed = bmp == null
    }
    Box(
        Modifier.fillMaxWidth().height(300.dp).background(Surface2).verticalScroll(rememberScrollState())
            .padding(Space.M),
        contentAlignment = Alignment.TopCenter,
    ) {
        val image = preview
        when {
            image != null -> Image(
                image,
                t("Bill preview"),
                Modifier.fillMaxWidth().background(Color.White),
                contentScale = ContentScale.FillWidth,
            )

            failed -> Text(t("Preview not available"), color = TextMuted, modifier = Modifier.padding(Space.Xxl))

            else -> CircularProgressIndicator(Modifier.padding(Space.Xxl), color = Brand)
        }
    }
    HorizontalDivider()
}

/** The bill's signature: draw it with a finger or stylus, or use a photo of a signature or stamp. */
@Composable
private fun SignatureBox(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp = rememberPhoto(SIGNATURE, 300)
    var drawing by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) keepPhoto(ctx, SIGNATURE, uri) { if (!it) toast(ctx, t("Couldn't read this picture")) }
    }
    Column(
        modifier.background(CardGray, Corners.Small).padding(Space.S),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.height(64.dp).fillMaxWidth().clickable { drawing = true }, contentAlignment = Alignment.Center) {
            if (bmp != null) {
                Image(bmp, t("Signature / stamp"), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else {
                Icon(Icons.Default.Draw, t("Signature / stamp"), tint = TextMuted)
            }
        }
        Text(t("Signature / stamp"), style = SbType.BodySmall, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            Text(
                t("Draw"), style = SbType.Caption, color = Brand,
                modifier = Modifier.clickable {
                    drawing = true
                }.padding(Space.Xs),
            )
            Text(
                t("Photo"), style = SbType.Caption, color = Brand,
                modifier = Modifier.clickable {
                    pick.launch("image/*")
                }.padding(Space.Xs),
            )
            if (bmp != null) {
                Text(
                    t("Remove"), style = SbType.Caption, color = OutRed,
                    modifier = Modifier.clickable {
                        Photos.delete(SIGNATURE)
                    }.padding(Space.Xs),
                )
            }
        }
    }
    if (drawing) {
        SignaturePadDialog(onDismiss = { drawing = false }) { picture ->
            if (!Photos.save(SIGNATURE, picture)) toast(ctx, t("Couldn't save the signature"))
            drawing = false
        }
    }
}

/** A checkbox row whose whole line is tappable. */
@Composable
fun CheckRow(checked: Boolean, onChange: (Boolean) -> Unit, title: String, sub: String = "") {
    Row(
        Modifier.fillMaxWidth().checkRow(checked, onChange = onChange).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, null)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            if (sub.isNotBlank()) Text(sub, style = SbType.Caption, color = TextMuted)
        }
    }
}
