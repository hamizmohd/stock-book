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

// Adding or changing a party: short form first, "More details" for the rest; Back asks before losing changes.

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
    var shipAddress by rememberSaveable { mutableStateOf(base.shipAddress) }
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
    var group by rememberSaveable { mutableStateOf(base.group) }
    // The owner's own fields (Settings → Custom fields); values of fields deleted since stay on the party.
    var fieldValues by remember { mutableStateOf(base.fields) }
    var err by remember { mutableStateOf<String?>(null) }
    var gstinError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    // A new party shows type, name, phone and opening balance; address, GST, credit and prices open with "More details".
    var showDetails by rememberSaveable { mutableStateOf(existing != null) }
    val formNow = listOf<Any?>(
        name, phone, type, opening, openingReceive, address, gstin, state, pan, creditDays, wholesale, creditLimit,
        priceList, city, pincode, fieldValues, shipAddress, group,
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
        missingRequired(vm.fieldDefs, fieldValues).firstOrNull()?.let {
            toast(ctx, t("Fill in {0}", it))
            return
        }
        val ob = num(opening).let { if (openingReceive) it else -it }
        val result = vm.save(
            base.copy(
                name = name.trim(), phone = phone.trim(), type = type,
                openingBalance = Paise.of(ob),
                address = address.trim(),
                gstin = Gstin.normalized(gstin),
                state = Gstin.state(gstin) ?: state, city = city.trim(), pincode = pincode.trim(),
                pan = Gstin.pan(gstin) ?: pan.trim().uppercase(),
                creditDays =
                creditDays.toIntOrNull()?.coerceIn(0, 365) ?: 0,
                wholesale = wholesale,
                creditLimit = Paise.of(num(creditLimit).coerceAtLeast(0.0)), priceListId = priceList.ifBlank { null },
                fields = fieldValues.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() },
                shipAddress = shipAddress.trim(),
                // An existing group typed in other capitals joins that group.
                group = group.trim().let { g -> vm.groups.firstOrNull { it.equals(g, true) } ?: g },
            ),
        )
        when (result) {
            PartySave.NO_NAME -> err = "Please enter party name"

            PartySave.DUPLICATE -> err = "This party already exists"

            PartySave.INVALID_GSTIN -> {
                gstinError = Gstin.problem(gstin)?.let(::t)
                showDetails = true
            }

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
            BackBar(t(if (existing == null) "Add party" else "Edit party"), { leave() }) {
                // Deleting a party deletes all its bills: owner / admin only, like deleting a bill.
                if (vm.canDelete) {
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, t("Delete")) }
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
                }) { Icon(Icons.Default.Contacts, t("Add from contacts")) }
            })
            Text(t("Opening balance"), fontSize = 13.sp, color = TextMuted)
            Text(
                t("Money owed before you started using Stock Book"),
                fontSize = 12.sp,
                color = TextMuted,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(opening, {
                    opening = it
                }, t("Amount"), Modifier.weight(1f), number = true, prefix = vm.currency)
                FilterChip(selected = openingReceive, onClick = {
                    openingReceive = true
                }, label = { Text(t("To receive")) })
                FilterChip(selected = !openingReceive, onClick = {
                    openingReceive = false
                }, label = { Text(t("To pay")) })
            }
            GroupInput(group, vm.groups) { group = it.take(40) }
            CustomFieldInputs(vm.fieldDefs, fieldValues) { fieldValues = it }
            MoreDetailsButton(showDetails) { showDetails = !showDetails }
            if (showDetails) {
                Field(address, { address = it }, t("Billing address"), singleLine = false, minLines = 2)
                Field(
                    shipAddress,
                    { shipAddress = it },
                    t("Shipping address (if different)"),
                    singleLine = false,
                    minLines = 2,
                )
                Field(gstin, {
                    gstin = it
                    gstinError = null
                }, t("GSTIN (optional)"), error = gstinError)
                if (Gstin.problem(gstin) == null && gstin.isNotBlank()) {
                    Text(t("State and PAN will be filled from GSTIN when saved."), color = TextMuted)
                }
                PickField(t("State"), state.ifBlank { t("Select state (for IGST)") }) { pickState = true }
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
        PickerDialog(t("Select state"), INDIAN_STATES, { it }, onDismiss = { pickState = false }) {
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

/**
 * The party's group (backlog 12): typed freely, with the groups already in use offered as chips so the same
 * group isn't spelt two ways.
 */
@Composable
private fun GroupInput(group: String, groups: List<String>, onChange: (String) -> Unit) {
    Field(group, onChange, t("Group (optional, e.g. Retailers, North area)"))
    val offered = groups.filter { it != group && (group.isBlank() || it.contains(group.trim(), true)) }.take(8)
    if (offered.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            offered.forEach { g ->
                AssistChip(onClick = { onChange(g) }, label = { Text(g) })
            }
        }
    }
}
