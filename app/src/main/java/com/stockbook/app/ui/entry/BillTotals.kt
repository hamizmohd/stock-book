@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PriceKind
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.*

// Pieces of the bill editor's totals card (EntryEditScreen): each shows what it is given and reports changes.

/** "Use loyalty points (has N)" and what the points typed are worth. */
@Composable
internal fun PointsField(text: String, onChange: (String) -> Unit, available: Double, worth: Double) {
    Spacer(Modifier.height(Space.Xs))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Field(text, onChange, t("Use loyalty points (has {0})", available.q()), Modifier.weight(1f), number = true)
        Text("= " + money(worth), color = TextMuted)
    }
}

/** The profit on the bill being made, at average purchase cost; only for those who may see costs. */
@Composable
internal fun BillProfitRow(p: com.stockbook.app.data.ledger.BillProfit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(t("Profit on this bill"), Modifier.weight(1f), style = SbType.BodySmall, color = TextMuted)
        Text(
            money(p.amount) + " (" + onePlace(p.percent) + "%)",
            style = SbType.BodySmall,
            color = if (p.amount < 0) OutRed else InGreen,
            fontWeight = FontWeight.SemiBold,
        )
    }
    if (!p.costKnown) {
        Text(
            t("Some items have no purchase price yet, so the profit shows too high."),
            style = SbType.Caption,
            color = Amber,
        )
    }
}

/** A percentage to one decimal place, without a trailing ".0": 5.595 → "5.6", 50.0 → "50". */
private fun onePlace(v: Double): String = if (!v.isFinite()) {
    "0"
} else {
    java.math.BigDecimal(v).setScale(1, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

/** The round-off line, shown only when the total was rounded. */
@Composable
internal fun RoundOffRow(roundOff: Paise) {
    if (kotlin.math.abs(roundOff.rupees()) <= 0.004) return
    Row {
        Text(t("Round Off"), Modifier.weight(1f), color = TextMuted)
        Text((if (roundOff > Paise.ZERO) "+ " else "- ") + money(kotlin.math.abs(roundOff.rupees())), color = TextMuted)
    }
}

/** What the transport section of a bill holds: printed on the bill; vehicle and distance also go to the e-way bill. */
internal class TransportDraft(val vehicleNo: String, val distance: String, val transporter: String, val lrNo: String) {
    val isEmpty: Boolean get() = vehicleNo.isBlank() && distance.isBlank() && transporter.isBlank() && lrNo.isBlank()
}

/**
 * Transport details: transporter, LR number, vehicle number and distance. Printed on the bill; vehicle and distance
 * are also needed for the e-way bill (sales above Rs 50,000). Distance takes up to 4 digits.
 */
@Composable
internal fun TransportFields(d: TransportDraft, onChange: (TransportDraft) -> Unit, ewayNeeded: Boolean) {
    Text(
        t(if (ewayNeeded) "E-way bill details (needed above ₹50,000)" else "Transport details"),
        style = SbType.BodySmall,
        color = TextMuted,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Field(
            d.transporter,
            { onChange(TransportDraft(d.vehicleNo, d.distance, it, d.lrNo)) },
            t("Transporter"),
            Modifier.weight(1.3f),
        )
        Field(
            d.lrNo,
            { onChange(TransportDraft(d.vehicleNo, d.distance, d.transporter, it)) },
            t("LR no."),
            Modifier.weight(1f),
            capitals = true,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Field(
            d.vehicleNo,
            { onChange(TransportDraft(it, d.distance, d.transporter, d.lrNo)) },
            t("Vehicle no."),
            Modifier.weight(1.3f),
            capitals = true,
        )
        Field(d.distance, { v ->
            if (v.all(Char::isDigit) && v.length <= 4) onChange(TransportDraft(d.vehicleNo, v, d.transporter, d.lrNo))
        }, t("Distance km"), Modifier.weight(1f), number = true)
    }
}

/**
 * Amount received (or paid) now with a "Full" button, the cash or bank account, the payment mode for a bank, and the
 * balance still due.
 */
@Composable
internal fun PaymentFields(
    paid: String,
    onPaid: (String) -> Unit,
    label: String,
    currency: String,
    billTotal: Paise,
    due: Paise,
    hasParty: Boolean,
    account: String,
    onAccount: (String) -> Unit,
    mode: String,
    onMode: (String) -> Unit,
    isCashAccount: Boolean,
    showAccountPicker: Boolean = true,
    dueLabel: String = "Balance due: {0}",
) {
    Spacer(Modifier.height(Space.S))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Field(paid, onPaid, label, Modifier.weight(1f), number = true, prefix = currency)
        // Always a dot as the decimal mark: "12,50" would be read back as 1250 on comma-decimal phones.
        TextButton(onClick = {
            onPaid("%.2f".format(java.util.Locale.US, billTotal.coerceAtLeast(Paise.ZERO).rupees()))
        }) { Text(t("Full")) }
    }
    if (showAccountPicker) {
        AccountChips(account, onChange = onAccount)
        if (!isCashAccount) ModeChips(mode, onMode)
    }
    if (due > Paise.of(0.004)) {
        Text(
            t(dueLabel, money(due.rupees())) +
                if (hasParty) "" else "  " + t("(select a party to track dues)"),
            color = Amber,
            style = SbType.BodySmall,
        )
    }
}

/**
 * Under the party on a bill: its balance before this bill, IGST for another state, wholesale prices, the due date,
 * the credit limit (red once this bill crosses it by [extraDue]) and its price list.
 */
@Composable
internal fun PartyNotes(
    shop: ShopQueries,
    p: Party,
    type: EntryType,
    igst: Boolean,
    balance: Double,
    dueDate: Long,
    extraDue: Double,
) {
    val sale = type.priceKind == PriceKind.SALE
    Text(
        t("Current balance: ") + balanceLabel(balance),
        style = SbType.Caption,
        color = TextMuted,
        modifier = Modifier.padding(top = Space.Xs),
    )
    if (igst) Note(t("Party in another state ({0}): GST is charged as IGST instead of CGST + SGST", p.state))
    if (p.wholesale && sale) Note(t("Wholesale party: wholesale prices are used"))
    if (dueDate > 0) {
        Note(
            tn(
                p.creditDays,
                "Payment due by {1} ({0} day credit)",
                "Payment due by {1} ({0} days credit)",
                dueDate.dateStr(),
            ),
        )
    }
    if (p.creditLimit.v > 0 && type == EntryType.SALE) {
        val over = shop.overCreditLimit(p, extraDue)
        Text(
            t("Credit limit: {0}", money(p.creditLimit.rupees())) +
                if (over > 0.004) " · " + t("crossed by {0}", money(over)) else "",
            style = SbType.Caption,
            color = if (over > 0.004) OutRed else TextMuted,
        )
    }
    if (p.priceListId != null && sale) {
        Note(t("Price list: {0}", shop.priceLists.firstOrNull { it.id == p.priceListId }?.name ?: ""))
    }
}

@Composable
private fun Note(text: String) = Text(text, style = SbType.Caption, color = TextMuted)
