package com.stockbook.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.money
import com.stockbook.app.util.t
import kotlin.math.abs

/** How much of [party]'s opening balance old bills can still take: none when the opening balance isn't a debt. */
private fun openingLeft(party: Party, shop: ShopQueries): Double {
    val applied = shop.entries.filter { it.partyId == party.id && it.type.isOldDue }
        .sumOf { it.openingApplied.rupees() }
    val supplier = party.type == PartyType.SUPPLIER
    val openingHasDebt = if (supplier) party.openingBalance < Paise.ZERO else party.openingBalance > Paise.ZERO
    return if (openingHasDebt) (abs(party.openingBalance.rupees()) - applied).coerceAtLeast(0.0) else 0.0
}

/** The old bill being typed, and what is wrong with it. */
private class OldBillForm(today: Long, inOpening: Boolean) {
    var reference by mutableStateOf("")
    var amount by mutableStateOf("")
    var billDate by mutableLongStateOf(today)
    var dueDate by mutableLongStateOf(today)
    var inOpening by mutableStateOf(inOpening)
    var error by mutableStateOf("")

    /** Why it can't be saved yet, or "" when it can; [openingLeft] is what the opening balance can still take. */
    fun problem(now: Long, openingLeft: Double): String {
        val value = amount.toDoubleOrNull()
        return when {
            reference.isBlank() -> t("Enter the original bill number")
            value == null || !value.isFinite() || value <= 0.0 -> t("Enter a valid unpaid amount")
            billDate > now -> t("Bill date cannot be in the future")
            dueDate < billDate -> t("Due date cannot be before bill date")
            inOpening && value > openingLeft + 0.004 -> t("Amount exceeds the remaining opening balance")
            else -> ""
        }
    }

    /** The old bill as an entry: owed to a supplier, or by a customer. */
    fun entry(party: Party, storeId: String): Entry {
        val value = Paise.of(amount.toDouble())
        return Entry(
            type = if (party.type == PartyType.SUPPLIER) EntryType.OLD_PAYABLE else EntryType.OLD_RECEIVABLE,
            storeId = storeId, partyId = party.id, date = billDate,
            dueDate = dueDate, oldDueAmount = value, oldBillRef = reference.trim(),
            openingApplied = if (inOpening) value else Paise.ZERO,
        )
    }
}

/** A pre-app bill contributes a dated debt, but never new stock, revenue, tax or cash. */
@Composable
fun OldBillDialog(party: Party, shop: ShopQueries, onDismiss: () -> Unit, onSave: (Entry) -> SaveResult) {
    val availableOpening = openingLeft(party, shop)
    val form = remember(party.id) { OldBillForm(shop.now(), inOpening = availableOpening > 0.0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Add old unpaid bill")) },
        text = { OldBillFields(form, availableOpening) },
        confirmButton = {
            TextButton(onClick = {
                form.error = form.problem(shop.now(), availableOpening)
                if (form.error.isBlank()) {
                    when (val result = onSave(form.entry(party, shop.storeId))) {
                        SaveResult.Ok -> onDismiss()
                        is SaveResult.Denied -> form.error = result.reason
                    }
                }
            }) { Text(t("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

@Composable
private fun OldBillFields(form: OldBillForm, availableOpening: Double) {
    var datePicker by remember { mutableStateOf(false) }
    var duePicker by remember { mutableStateOf(false) }
    if (datePicker) DatePick(form.billDate, { datePicker = false }) { form.billDate = it }
    if (duePicker) DatePick(form.dueDate, { duePicker = false }) { form.dueDate = it }
    Column(
        Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Space.M),
    ) {
        Text(t("Record an unpaid bill from before StockBook. It will not change sales, tax, stock or cash."))
        Field(form.reference, {
            form.reference = it
            form.error = ""
        }, t("Original bill number"))
        Field(form.amount, {
            form.amount = it
            form.error = ""
        }, t("Amount still unpaid"), number = true)
        PickField(t("Bill date"), form.billDate.dateStr()) { datePicker = true }
        PickField(t("Due date"), form.dueDate.dateStr()) { duePicker = true }
        if (availableOpening > 0.0) {
            Row(
                Modifier.fillMaxWidth().checkRow(form.inOpening) { form.inOpening = it },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(form.inOpening, null)
                Text(t("Already included in opening balance ({0})", money(availableOpening)))
            }
        }
        if (form.error.isNotBlank()) Text(form.error)
    }
}
