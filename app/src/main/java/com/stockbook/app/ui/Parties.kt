@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.stockbook.app.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlin.math.abs

@Composable
fun PartiesTab(nav: NavController) {
    val ctx = LocalContext.current
    val vm = viewModel { PartiesViewModel(ctx.container.shop) }
    val ui = vm.state

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatBox(t("Total To Receive"), money(ui.toReceive), Modifier.weight(1f), InGreen)
            StatBox(t("Total To Pay"), money(ui.toPay), Modifier.weight(1f), OutRed)
        }
        Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(ui.query, {
                vm.onEvent(PartiesEvent.Search(it))
            }, t("Search party name / phone"), Modifier.weight(1f))
            MenuButton { close ->
                DropdownMenuItem(text = {
                    Text(t("Party balances PDF"))
                }, leadingIcon = { Icon(Icons.Default.PictureAsPdf, null) }, onClick = {
                    close()
                    openFile(ctx, "application/pdf") {
                        reportPdf(ctx.container.shop, ctx, vm.balancesReport())
                    }
                })
                DropdownMenuItem(text = {
                    Text(t("Party-wise report"))
                }, leadingIcon = { Icon(Icons.Default.Assessment, null) }, onClick = {
                    close()
                    nav.navigate(Routes.report("partywise"))
                })
            }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("All", "Customers", "Suppliers", "To Receive", "To Pay").map { t(it) }.forEachIndexed { i, s ->
                FilterChip(selected = ui.filter == i, onClick = {
                    vm.onEvent(PartiesEvent.Filter(i))
                }, label = { Text(s) })
            }
        }
        if (ui.rows.isEmpty()) {
            EmptyState(
                Icons.Default.People,
                if (ui.noParties) "No party added yet" else "Results not found",
                if (ui.noParties) "Add customers and suppliers to track dues" else "",
            )
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
            items(ui.rows, key = {
                it.first.id
            }) { (p, b) -> PartyRow(p, b) { nav.navigate(Routes.partyDetail(p.id)) } }
        }
    }
}

@Composable
fun PartyRow(p: Party, balance: Double, onClick: () -> Unit) {
    val balColor = when {
        balance > 0.004 -> InGreen
        balance < -0.004 -> OutRed
        else -> TextMuted
    }
    Row(Modifier.listCard(onClick), verticalAlignment = Alignment.CenterVertically) {
        LetterChip(p.name, if (p.type == PartyType.SUPPLIER) Amber else Brand, CircleShape)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(p.type.label, p.phone).filter {
                    it.isNotBlank()
                }.joinToString(" • "),
                fontSize = 12.sp,
                color = TextMuted,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(moneyAbs(balance), fontWeight = FontWeight.Bold, color = balColor)
            TagBadge(
                t(
                    when {
                        balance > 0.004 -> "To Receive"
                        balance < -0.004 -> "To Pay"
                        else -> "Settled"
                    },
                ),
                balColor,
            )
        }
    }
}

@Composable
fun PartyEditScreen(nav: NavController, id: String) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel(key = "party-edit-$id") { PartyEditViewModel(app.shop, app.parties, app.policy, id) }
    val existing = vm.existing
    val base = existing ?: Party()
    var name by rememberSaveable { mutableStateOf(base.name) }
    var phone by rememberSaveable { mutableStateOf(base.phone) }
    var type by rememberSaveable { mutableStateOf(base.type) }
    var opening by rememberSaveable { mutableStateOf(abs(base.openingBalance.rupees()).field()) }
    var openingReceive by rememberSaveable { mutableStateOf(base.openingBalance.v >= 0) }
    var address by rememberSaveable { mutableStateOf(base.address) }
    var gstin by rememberSaveable { mutableStateOf(base.gstin) }
    var state by rememberSaveable { mutableStateOf(base.state) }
    var pan by rememberSaveable { mutableStateOf(base.pan) }
    var creditDays by rememberSaveable { mutableStateOf(if (base.creditDays > 0) base.creditDays.toString() else "") }
    var wholesale by rememberSaveable { mutableStateOf(base.wholesale) }
    var creditLimit by rememberSaveable { mutableStateOf(base.creditLimit.rupees().field()) }
    var priceList by rememberSaveable { mutableStateOf(base.priceListId ?: "") }
    var pickList by remember { mutableStateOf(false) }
    var pickState by remember { mutableStateOf(false) }
    var city by rememberSaveable { mutableStateOf(base.city) }
    var pincode by rememberSaveable { mutableStateOf(base.pincode) }
    var err by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    // A new party shows type, name, phone and opening balance; address, GST, credit and prices open with "More details".
    var showDetails by rememberSaveable { mutableStateOf(existing != null) }
    val formNow = listOf<Any?>(
        name, phone, type, opening, openingReceive, address, gstin, state, pan, creditDays, wholesale, creditLimit,
        priceList, city, pincode,
    )
    val formAtStart = remember { formNow }
    val leave = discardGuard(changed = formNow != formAtStart) { nav.back() }

    val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri: Uri = r.data?.data ?: return@rememberLauncherForActivityResult
        if (r.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.query(
                uri,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ),
                null,
                null,
                null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    phone = c.getString(0).orEmpty().replace(" ", "").replace("-", "")
                    if (name.isBlank()) name = c.getString(1).orEmpty()
                }
            }
        }
    }

    fun save() {
        if (name.isBlank()) {
            err = "Please enter party name"
            return
        }
        val ob = num(opening).let { if (openingReceive) it else -it }
        val result = vm.save(
            base.copy(
                name = name.trim(), phone = phone.trim(), type = type,
                openingBalance = Paise.of(
                    ob,
                ),
                address = address.trim(),
                gstin = gstin.trim().uppercase(),
                state = state, city = city.trim(), pincode = pincode.trim(), pan = pan.trim().uppercase(),
                creditDays =
                creditDays.toIntOrNull()?.coerceIn(
                    0,
                    365,
                ) ?: 0,
                wholesale = wholesale,
                creditLimit = Paise.of(num(creditLimit).coerceAtLeast(0.0)), priceListId = priceList.ifBlank { null },
            ),
        )
        when (result) {
            PartySave.NO_NAME -> err = "Please enter party name"

            PartySave.DUPLICATE -> err = "This party already exists"

            PartySave.REFUSED -> Unit

            // the reason is on screen, the form stays open
            PartySave.SAVED -> Unit
        }
        if (result != PartySave.SAVED) return
        toast(ctx, t("Saved"))
        nav.back()
    }

    Scaffold(
        topBar = {
            BackBar(if (existing == null) "Add Party" else "Edit Party", { leave() }) {
                // Deleting a party deletes all its bills: owner / admin only, like deleting a bill.
                if (vm.canDelete) {
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete") }
                }
            }
        },
        bottomBar = {
            Button(onClick = {
                save()
            }, modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(12.dp).height(52.dp)) {
                Text(t("Save"))
            }
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                PartyType.entries.forEachIndexed { i, t ->
                    SegmentedButton(selected = type == t, onClick = {
                        type = t
                    }, shape = SegmentedButtonDefaults.itemShape(i, PartyType.entries.size)) { Text(t.label) }
                }
            }
            Field(name, {
                name = it
                err = null
            }, t("Party name *"), error = err)
            Field(phone, { phone = it }, t("Mobile number"), phone = true, trailing = {
                IconButton(onClick = {
                    contactPicker.launch(
                        Intent(Intent.ACTION_PICK).setType(ContactsContract.CommonDataKinds.Phone.CONTENT_TYPE),
                    )
                }) { Icon(Icons.Default.Contacts, "Add from contacts") }
            })
            Text(t("Opening balance"), fontSize = 13.sp, color = TextMuted)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(opening, {
                    opening = it
                }, t("Amount"), Modifier.weight(1f), number = true, prefix = vm.currency)
                FilterChip(selected = openingReceive, onClick = {
                    openingReceive = true
                }, label = { Text(t("To Receive")) })
                FilterChip(selected = !openingReceive, onClick = {
                    openingReceive = false
                }, label = { Text(t("To Pay")) })
            }
            MoreDetailsButton(showDetails) { showDetails = !showDetails }
            if (showDetails) {
                Field(address, { address = it }, t("Billing address"), singleLine = false, minLines = 2)
                Field(gstin, { gstin = it }, t("GSTIN (optional)"))
                PickField(t("State"), state.ifBlank { "Select state (for IGST)" }) { pickState = true }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(city, { city = it }, t("City"), Modifier.weight(1f))
                    Field(pincode, { v ->
                        if (v.length <= 6 && v.all(Char::isDigit)) {
                            pincode = v
                        }
                    }, t("Pincode"), Modifier.weight(1f), number = true)
                }
                Field(pan, { pan = it }, t("PAN (optional)"))
                Field(creditDays, { v ->
                    if (v.all(Char::isDigit) && v.length <= 3) {
                        creditDays = v
                    }
                }, t("Credit days (payment due after bill date)"), number = true)
                Field(creditLimit, {
                    creditLimit = it
                }, t("Credit limit (0 = no limit)"), number = true, prefix = vm.currency)
                if (vm.priceLists.isNotEmpty()) {
                    PickField(
                        t("Price list"),
                        vm.priceLists.firstOrNull { it.id == priceList }?.name ?: t("Normal prices"),
                    ) { pickList = true }
                }
                if (pickList) {
                    PickerDialog(
                        t("Price list"),
                        listOf(PriceList(id = "", name = t("Normal prices"))) + vm.priceLists,
                        { it.name },
                        onDismiss = { pickList = false },
                    ) { priceList = it.id }
                }
                Row(
                    Modifier.fillMaxWidth().clickable {
                        wholesale = !wholesale
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(wholesale, { wholesale = it })
                    Column {
                        Text(t("Wholesale party"), fontWeight = FontWeight.Medium)
                        Text(t("Use item wholesale prices on this party's bills"), fontSize = 12.sp, color = TextMuted)
                    }
                }
            }
        }
    }
    if (pickState) {
        PickerDialog(t("Select State"), INDIAN_STATES, { it }, onDismiss = { pickState = false }) {
            state = it
        }
    }
    if (confirmDelete) {
        ConfirmDialog(
            t("Delete party?"),
            t(
                "You will lose all the data of this party, including all of its entries, and will not be able to get it back.",
            ),
            onDismiss = { confirmDelete = false },
        ) { if (vm.delete()) nav.popBackStack("home", false) }
    }
}

@Composable
fun PartyDetailScreen(nav: NavController, id: String) {
    val ctx = LocalContext.current
    val vm = viewModel(key = "party-$id") { PartyDetailViewModel(ctx.container.shop, ctx.container.policy, id) }
    val ui = vm.state ?: run {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val p = ui.party
    val balance = ui.balance
    val list = ui.entries

    fun statement() {
        val r = vm.statement() ?: return
        openFile(ctx, "application/pdf") { reportPdf(ctx.container.shop, ctx, r) }
    }

    fun reminderText() = vm.reminderText()

    Scaffold(
        topBar = {
            BackBar(p.name, { nav.back() }, subtitle = p.phone.ifBlank { p.type.label }) {
                IconButton(onClick = { statement() }) { Icon(Icons.Default.PictureAsPdf, "Statement PDF") }
                if (ui.canManage) {
                    IconButton(onClick = {
                        nav.navigate(Routes.partyEdit(p.id))
                    }) { Icon(Icons.Default.Edit, "Edit") }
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
            item {
                InfoCard(Modifier.fillMaxWidth()) {
                    Text(
                        t(
                            when {
                                balance > 0.004 -> "You will receive"
                                balance < -0.004 -> "You will pay"
                                else -> "Balance"
                            },
                        ),
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                    Text(
                        moneyAbs(balance),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            balance > 0.004 -> InGreen
                            balance < -0.004 -> OutRed
                            else -> Color.Unspecified
                        },
                    )
                    if (p.address.isNotBlank()) Text(p.address, fontSize = 13.sp, color = TextMuted)
                    if (p.gstin.isNotBlank()) Text("GSTIN: ${p.gstin}", fontSize = 13.sp, color = TextMuted)
                    if (p.phone.isNotBlank()) {
                        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Tablets without a phone or SMS app have nothing to open these: do nothing instead of crashing.
                            AssistChip(onClick = {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(
                                            Intent.ACTION_DIAL,
                                            "tel:${p.phone}".toUri(),
                                        ),
                                    )
                                }
                            }, label = {
                                Text(t("Call"))
                            }, leadingIcon = { Icon(Icons.Default.Call, null, Modifier.size(16.dp)) })
                            if (abs(balance) > 0.004) {
                                AssistChip(onClick = {
                                    val digits = p.phone.filter { it.isDigit() }.let {
                                        if (it.length == 10) {
                                            "91$it"
                                        } else {
                                            it
                                        }
                                    }
                                    runCatching {
                                        ctx.startActivity(
                                            Intent(
                                                Intent.ACTION_VIEW,
                                                (
                                                    "https://wa.me/$digits?text=" +
                                                        Uri.encode(reminderText())
                                                    ).toUri(),
                                            ),
                                        )
                                    }
                                        .onFailure { toast(ctx, t("WhatsApp is not installed")) }
                                }, label = {
                                    Text(t("WhatsApp Reminder"))
                                }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Chat, null, Modifier.size(16.dp)) })
                                AssistChip(onClick = {
                                    runCatching {
                                        ctx.startActivity(
                                            Intent(
                                                Intent.ACTION_SENDTO,
                                                "smsto:${p.phone}".toUri(),
                                            ).putExtra("sms_body", reminderText()),
                                        )
                                    }
                                }, label = {
                                    Text(t("SMS"))
                                }, leadingIcon = { Icon(Icons.Default.Sms, null, Modifier.size(16.dp)) })
                            }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ui.actions.forEach { t ->
                        OutlinedButton(
                            onClick = { nav.navigate(Routes.entryEdit(type = t.name, party = p.id)) },
                            Modifier.weight(1f),
                            contentPadding = PaddingValues(4.dp),
                        ) {
                            Text(t.label, color = typeColor(t), fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
            }
            val overdue = ui.overdue
            if (overdue.isNotEmpty()) {
                item {
                    InfoCard(Modifier.fillMaxWidth()) {
                        Text(
                            t(
                                "Overdue: {0}",
                                money(
                                    overdue.sumOf {
                                        it.second
                                    },
                                ),
                            ),
                            fontWeight = FontWeight.Bold,
                            color = OutRed,
                        )
                        overdue.forEach { (b, o) ->
                            Text(
                                "${b.numberStr} · " + t("due {0}", b.dueDate.dateStr()) + " · ${money(o)}",
                                fontSize = 13.sp,
                                color = TextMuted,
                                modifier = Modifier.clickable { nav.navigate(Routes.entryView(b.id)) },
                            )
                        }
                    }
                }
            }
            item {
                Text(t("Entries ({0})", list.size), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(4.dp))
            }
            if (list.isEmpty()) item { EmptyState(Icons.Default.Receipt, t("No transaction added")) }
            items(list, key = {
                it.id
            }) { e -> EntryRow(e, showStore = ui.showStore) { nav.navigate(Routes.entryView(e.id)) } }
        }
    }
}
