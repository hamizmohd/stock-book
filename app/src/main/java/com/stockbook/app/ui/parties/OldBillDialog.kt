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

/** A pre-app bill contributes a dated debt, but never new stock, revenue, tax or cash. */
@Composable
@Suppress("CyclomaticComplexMethod")
fun OldBillDialog(party: Party, shop: ShopQueries, onDismiss: () -> Unit, onSave: (Entry) -> SaveResult) {
    val applied = shop.entries.filter { it.partyId == party.id && it.type.isOldDue }
        .sumOf { it.openingApplied.rupees() }
    val openingHasDebt = if (party.type == PartyType.SUPPLIER) {
        party.openingBalance < Paise.ZERO
    } else {
        party.openingBalance > Paise.ZERO
    }
    val availableOpening = if (openingHasDebt) {
        (abs(party.openingBalance.rupees()) - applied).coerceAtLeast(0.0)
    } else {
        0.0
    }
    var reference by remember(party.id) { mutableStateOf("") }
    var amount by remember(party.id) { mutableStateOf("") }
    var billDate by remember(party.id) { mutableStateOf(shop.now()) }
    var dueDate by remember(party.id) { mutableStateOf(shop.now()) }
    var datePicker by remember { mutableStateOf(false) }
    var duePicker by remember { mutableStateOf(false) }
    var inOpening by remember(party.id) { mutableStateOf(availableOpening > 0.0) }
    var error by remember { mutableStateOf("") }

    if (datePicker) DatePick(billDate, { datePicker = false }) { billDate = it }
    if (duePicker) DatePick(dueDate, { duePicker = false }) { dueDate = it }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Add old unpaid bill")) },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(t("Record an unpaid bill from before StockBook. It will not change sales, tax, stock or cash."))
                Field(reference, {
                    reference = it
                    error = ""
                }, t("Original bill number"))
                Field(amount, {
                    amount = it
                    error = ""
                }, t("Amount still unpaid"), number = true)
                PickField(t("Bill date"), billDate.dateStr()) { datePicker = true }
                PickField(t("Due date"), dueDate.dateStr()) { duePicker = true }
                if (availableOpening > 0.0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = inOpening, onCheckedChange = { inOpening = it })
                        Text(t("Already included in opening balance ({0})", money(availableOpening)))
                    }
                }
                if (error.isNotBlank()) Text(error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val value = amount.toDoubleOrNull()
                error = when {
                    reference.isBlank() -> t("Enter the original bill number")
                    value == null || !value.isFinite() || value <= 0.0 -> t("Enter a valid unpaid amount")
                    billDate > shop.now() -> t("Bill date cannot be in the future")
                    dueDate < billDate -> t("Due date cannot be before bill date")
                    inOpening && value > availableOpening + 0.004 -> t("Amount exceeds the remaining opening balance")
                    else -> ""
                }
                if (error.isBlank() && value != null) {
                    val type = if (party.type == PartyType.SUPPLIER) EntryType.OLD_PAYABLE else EntryType.OLD_RECEIVABLE
                    val e = Entry(
                        type = type, storeId = shop.storeId, partyId = party.id, date = billDate,
                        dueDate = dueDate, oldDueAmount = Paise.of(value), oldBillRef = reference.trim(),
                        openingApplied = if (inOpening) Paise.of(value) else Paise.ZERO,
                    )
                    when (val result = onSave(e)) {
                        SaveResult.Ok -> onDismiss()
                        is SaveResult.Denied -> error = result.reason
                    }
                }
            }) { Text(t("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
