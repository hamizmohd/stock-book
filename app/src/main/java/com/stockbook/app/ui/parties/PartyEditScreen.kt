@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.stockbook.app.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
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
import androidx.compose.runtime.saveable.listSaver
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
fun PartyEditScreen(nav: NavController, id: String, type: String = "") {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel(key = "party-edit-$id") { PartyEditViewModel(app.shop, app.parties, app.policy, id) }
    val existing = vm.existing
    val base = existing ?: Party(type = partyTypeNamed(type))
    // A new party shows type, name, phone and opening balance; address, GST, credit and prices open with "More details".
    val form = rememberSaveable(saver = PartyForm.saver(base)) { PartyForm(base, details = existing != null) }
    var pickState by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val formAtStart = remember { form.snapshot() }
    val leave = discardGuard(changed = form.snapshot() != formAtStart) { nav.back() }
    val contactPicker = rememberContactPicker { phone, name ->
        form.phone = phone
        if (form.name.isBlank()) form.name = name
    }

    fun save() {
        if (form.name.isBlank()) {
            form.err = "Please enter party name"
            return
        }
        missingRequired(vm.fieldDefs, form.fieldValues).firstOrNull()?.let {
            toast(ctx, t("Fill in {0}", it))
            return
        }
        if (form.saved(vm.save(form.party(base, vm.groups)))) {
            toast(ctx, t("Saved"))
            // A bill that opened this form picks the new party.
            nav.previousBackStackEntry?.savedStateHandle?.set(
                Routes.ADDED_PARTY,
                base.id.takeIf {
                    existing == null
                } ?: "",
            )
            nav.back()
        }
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
            PartyBasics(form, vm.currency) {
                contactPicker.launch(
                    Intent(Intent.ACTION_PICK).setType(ContactsContract.CommonDataKinds.Phone.CONTENT_TYPE),
                )
            }
            GroupInput(form.group, vm.groups) { form.group = it.take(40) }
            CustomFieldInputs(vm.fieldDefs, form.fieldValues) { form.fieldValues = it }
            MoreDetailsButton(form.showDetails) { form.showDetails = !form.showDetails }
            if (form.showDetails) PartyMoreDetails(form, vm) { pickState = true }
        }
    }
    if (pickState) {
        PickerDialog(t("Select state"), INDIAN_STATES, { it }, onDismiss = { pickState = false }) {
            form.state = it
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

/** The party as it is being typed. What was typed is kept when the phone turns ([saver]). */
private class PartyForm(base: Party, details: Boolean) {
    var name by mutableStateOf(base.name)
    var phone by mutableStateOf(base.phone)
    var type by mutableStateOf(base.type)
    var opening by mutableStateOf(abs(base.openingBalance.rupees()).field())

    // With no amount yet a supplier's opening balance is usually money to pay, a customer's money to receive.
    var openingReceive by mutableStateOf(
        if (base.openingBalance == Paise.ZERO) base.type != PartyType.SUPPLIER else base.openingBalance.v > 0,
    )
    var address by mutableStateOf(base.address)
    var shipAddress by mutableStateOf(base.shipAddress)
    var gstin by mutableStateOf(base.gstin)
    var state by mutableStateOf(base.state)
    var pan by mutableStateOf(base.pan)
    var creditDays by mutableStateOf(if (base.creditDays > 0) base.creditDays.toString() else "")
    var wholesale by mutableStateOf(base.wholesale)
    var creditLimit by mutableStateOf(base.creditLimit.rupees().field())
    var priceList by mutableStateOf(base.priceListId ?: "")
    var city by mutableStateOf(base.city)
    var pincode by mutableStateOf(base.pincode)
    var group by mutableStateOf(base.group)

    // The owner's own fields (Settings → Custom fields); values of fields deleted since stay on the party.
    var fieldValues by mutableStateOf(base.fields)
    var showDetails by mutableStateOf(details)
    var err by mutableStateOf<String?>(null)
    var gstinError by mutableStateOf<String?>(null)

    private fun texts() = listOf(
        name, phone, opening, address, shipAddress, gstin, state, pan, creditDays, creditLimit, priceList, city,
        pincode, group,
    )

    private fun setTexts(v: List<String>) {
        name = v[0]
        phone = v[1]
        opening = v[2]
        address = v[3]
        shipAddress = v[4]
        gstin = v[5]
        state = v[6]
        pan = v[7]
        creditDays = v[8]
        creditLimit = v[9]
        priceList = v[10]
        city = v[11]
        pincode = v[12]
        group = v[13]
    }

    /** Everything typed, to tell whether Back would lose changes. */
    fun snapshot(): List<Any?> = texts() + listOf(type, openingReceive, wholesale, fieldValues)

    /** The party as typed, tidied; a group typed in other capitals joins the existing one in [groups]. */
    fun party(base: Party, groups: List<String>): Party = base.copy(
        name = name.trim(),
        phone = phone.trim(),
        type = type,
        openingBalance = Paise.of(num(opening).let { if (openingReceive) it else -it }),
        address = address.trim(),
        gstin = Gstin.normalized(gstin),
        state = Gstin.state(gstin) ?: state,
        city = city.trim(),
        pincode = pincode.trim(),
        pan = Gstin.pan(gstin) ?: pan.trim().uppercase(),
        creditDays = creditDays.toIntOrNull()?.coerceIn(0, 365) ?: 0,
        wholesale = wholesale,
        creditLimit = Paise.of(num(creditLimit).coerceAtLeast(0.0)),
        priceListId = priceList.ifBlank { null },
        fields = fieldValues.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() },
        shipAddress = shipAddress.trim(),
        group = group.trim().let { g -> groups.firstOrNull { it.equals(g, true) } ?: g },
    )

    /** Shows why [result] was not saved, if it was not; true when the party was saved. */
    fun saved(result: PartySave): Boolean {
        when (result) {
            PartySave.NO_NAME -> err = "Please enter party name"

            PartySave.DUPLICATE -> err = "This party already exists"

            PartySave.INVALID_GSTIN -> {
                gstinError = Gstin.problem(gstin)?.let(::t)
                showDetails = true
            }

            // Refused: the reason is on screen and the form stays open.
            PartySave.REFUSED, PartySave.SAVED -> Unit
        }
        return result == PartySave.SAVED
    }

    companion object {
        fun saver(base: Party) = listSaver<PartyForm, Any>(
            save = { f -> listOf(f.type, f.openingReceive, f.wholesale, f.showDetails) + f.texts() },
            restore = { v ->
                PartyForm(base, v[3] as Boolean).apply {
                    type = v[0] as PartyType
                    openingReceive = v[1] as Boolean
                    wholesale = v[2] as Boolean
                    setTexts(v.drop(4).map { it as String })
                }
            },
        )
    }
}

/** A picker for a phone contact; [onPick] gets its number (spaces and dashes removed) and name. */
@Composable
private fun rememberContactPicker(
    onPick: (phone: String, name: String) -> Unit,
): ManagedActivityResultLauncher<Intent, ActivityResult> {
    val ctx = LocalContext.current
    return rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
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
                    onPick(c.getString(0).orEmpty().replace(" ", "").replace("-", ""), c.getString(1).orEmpty())
                }
            }
        }
    }
}

/** Customer or supplier, name, phone (or a contact) and the opening balance. */
@Composable
private fun PartyBasics(form: PartyForm, currency: String, onContacts: () -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        PartyType.entries.forEachIndexed { i, t ->
            SegmentedButton(selected = form.type == t, onClick = {
                form.type = t
                if (num(form.opening) == 0.0) form.openingReceive = t != PartyType.SUPPLIER
            }, shape = SegmentedButtonDefaults.itemShape(i, PartyType.entries.size)) { Text(t.label) }
        }
    }
    Field(form.name, {
        form.name = it
        form.err = null
    }, t("Party name *"), error = form.err)
    Field(form.phone, { form.phone = it }, t("Mobile number"), phone = true, trailing = {
        IconButton(onClick = onContacts) { Icon(Icons.Default.Contacts, t("Add from contacts")) }
    })
    Text(t("Opening balance"), fontSize = 13.sp, color = TextMuted)
    Text(
        t("Money owed before you started using Stock Book"),
        fontSize = 12.sp,
        color = TextMuted,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(form.opening, {
            form.opening = it
        }, t("Amount"), Modifier.weight(1f), number = true, prefix = currency)
        FilterChip(selected = form.openingReceive, onClick = {
            form.openingReceive = true
        }, label = { Text(t("To receive")) })
        FilterChip(selected = !form.openingReceive, onClick = {
            form.openingReceive = false
        }, label = { Text(t("To pay")) })
    }
}

/** Addresses, GST, credit terms, price list and wholesale, behind "More details" for a new party. */
@Composable
private fun PartyMoreDetails(form: PartyForm, vm: PartyEditViewModel, onPickState: () -> Unit) {
    Field(form.address, { form.address = it }, t("Billing address"), singleLine = false, minLines = 2)
    Field(
        form.shipAddress,
        { form.shipAddress = it },
        t("Shipping address (if different)"),
        singleLine = false,
        minLines = 2,
    )
    Field(form.gstin, {
        form.gstin = it
        form.gstinError = null
    }, t("GSTIN (optional)"), error = form.gstinError)
    if (Gstin.problem(form.gstin) == null && form.gstin.isNotBlank()) {
        Text(t("State and PAN will be filled from GSTIN when saved."), color = TextMuted)
    }
    PickField(t("State"), form.state.ifBlank { t("Select state (sets which GST applies)") }, onClick = onPickState)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Field(form.city, { form.city = it }, t("City"), Modifier.weight(1f))
        Field(form.pincode, { v ->
            if (v.length <= 6 && v.all(Char::isDigit)) {
                form.pincode = v
            }
        }, t("Pincode"), Modifier.weight(1f), number = true)
    }
    Field(form.pan, { form.pan = it }, t("PAN (optional)"))
    Field(form.creditDays, { v ->
        if (v.all(Char::isDigit) && v.length <= 3) {
            form.creditDays = v
        }
    }, t("Credit days (payment due after bill date)"), number = true)
    Field(form.creditLimit, {
        form.creditLimit = it
    }, t("Credit limit (0 = no limit)"), number = true, prefix = vm.currency)
    if (vm.priceLists.isNotEmpty()) PriceListField(vm.priceLists, form.priceList) { form.priceList = it }
    WholesaleRow(form.wholesale) { form.wholesale = it }
}

/** The party's price list ("" for normal prices). */
@Composable
private fun PriceListField(lists: List<PriceList>, chosen: String, onChoose: (String) -> Unit) {
    var pickList by remember { mutableStateOf(false) }
    PickField(t("Price list"), lists.firstOrNull { it.id == chosen }?.name ?: t("Normal prices")) { pickList = true }
    if (pickList) {
        PickerDialog(
            t("Price list"),
            listOf(PriceList(id = "", name = t("Normal prices"))) + lists,
            { it.name },
            onDismiss = { pickList = false },
        ) { onChoose(it.id) }
    }
}

/** Wholesale parties get the items' wholesale prices on their bills. */
@Composable
private fun WholesaleRow(on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().checkRow(on, onChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(on, null)
        Column {
            Text(t("Wholesale party"), fontWeight = FontWeight.Medium)
            Text(t("Use item wholesale prices on this party's bills"), fontSize = 12.sp, color = TextMuted)
        }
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

/** The party type a new party's form starts with: [name] as in [PartyType], a customer when blank or unknown. */
private fun partyTypeNamed(name: String) = PartyType.entries.firstOrNull { it.name == name } ?: PartyType.CUSTOMER
