@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.*
import com.stockbook.app.util.*

// The bill / entry editor: items, prices, GST, payments, and the item picker.

/**
 * A quantity or price for an editable box with up to 6 decimals ("0.083333"), where [field] keeps only 3.
 * Opening a saved bill and saving it again must not change it: 1 PCS of a 12-PCS box is 0.083333 BOX, not 0.083.
 */
private fun Double.exact(): String = if (this == 0.0 ||
    !isFinite()
) {
    ""
} else {
    java.math.BigDecimal(this).setScale(6, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

private fun isRound(v: Double, decimals: Int): Boolean {
    val s = v * Math.pow(10.0, decimals.toDouble())
    return kotlin.math.abs(s - Math.rint(s)) < 1e-6
}

/**
 * The editor line for a line of a saved bill, shown the way it was typed. Bills store quantity in the primary unit
 * and price before tax, so a line typed as "1 PCS" or "₹100 incl. GST" is stored as 0.083333 BOX or ₹84.745763;
 * it is shown again in the secondary unit / as a GST-inclusive price whenever that gives round numbers.
 */
private fun savedLine(item: Item, l: EntryLine): LineState {
    var qty = l.qty
    var price = l.price
    val useSec = item.hasSecUnit && !isRound(qty, 3) && isRound(qty * item.conversion, 3)
    if (useSec) {
        qty = Math.rint(qty * item.conversion * 1000) / 1000
        price /= item.conversion
    }
    val rate = l.gst + l.cess
    val incl = rate > 0 && !isRound(price, 2) && isRound(price * (1 + rate / 100), 2)
    if (incl) price = Math.rint(price * (1 + rate / 100) * 100) / 100
    return LineState(item, qty, price, l.gst, useSec, l.discPct, l.batch, l.expiry, l.cess, l.serials, incl)
}

private class LineState(
    item: Item,
    qty: Double,
    price: Double,
    gst: Double,
    useSec: Boolean,
    disc: Double = 0.0,
    batch: String = "",
    expiry: Long = 0,
    cess: Double = 0.0,
    serials: String = "",
    incl: Boolean = false,
) {
    var cess by mutableDoubleStateOf(cess)

    /** Serial numbers / IMEIs, one per piece. */
    var serials by mutableStateOf(serials)

    /** Unique per line: the same item can appear twice with different batches. */
    val uid = newId()
    val itemId = item.id
    var batch by mutableStateOf(batch)
    var expiry by mutableLongStateOf(expiry)
    var qty by mutableStateOf(qty.exact())
    var price by mutableStateOf(price.exact())
    var gst by mutableDoubleStateOf(gst)
    var useSec by mutableStateOf(useSec)

    /** Line discount in percent. */
    var disc by mutableStateOf(disc.field())

    /** The typed price already includes GST. */
    var incl by mutableStateOf(incl)
}

@Composable
fun EntryEditScreen(
    nav: NavController,
    typeName: String,
    editId: String,
    partyId: String,
    itemId: String,
    fromId: String,
    bankLineId: String = "",
) {
    val ctx = LocalContext.current
    val editing = remember { Db.entry(editId) }
    val source = remember { Db.entry(fromId) }
    val type = editing?.type ?: runCatching { EntryType.valueOf(typeName) }.getOrDefault(EntryType.SALE)
    val storeId = editing?.storeId ?: Db.storeId
    val settings = Db.settings

    // Creating an entry for an unmatched bank statement line: date, amount, account and narration come from the line.
    val bankLine = remember { Db.bankLine(bankLineId) }
    // One id per editor: a double tap on Save updates the same bill instead of making two.
    val newEntryId = remember { newId() }
    var saving by remember { mutableStateOf(false) }
    var party by remember { mutableStateOf(editing?.partyId ?: source?.partyId ?: partyId.ifBlank { null }) }
    var date by remember { mutableLongStateOf(editing?.date ?: bankLine?.date ?: System.currentTimeMillis()) }
    var discount by remember {
        mutableStateOf(
            (
                (
                    editing?.let {
                        it.discount -
                            it.pointsUsed * (settings.pointValue.takeIf { v -> v > 0 } ?: 1.0)
                    }
                        ?: source?.discount
                        ?: 0.0
                    )
                ).field(),
        )
    }
    var charges by remember { mutableStateOf((editing?.charges ?: source?.charges ?: 0.0).field()) }
    var paid by remember {
        mutableStateOf((editing?.paid ?: bankLine?.amount?.let { kotlin.math.abs(it) } ?: 0.0).field())
    }
    var paidTouched by remember { mutableStateOf(editing != null || bankLine != null) }
    var mode by remember { mutableStateOf(editing?.mode?.takeIf { it != "Cash" } ?: "UPI") }
    var account by remember {
        mutableStateOf(
            editing?.accountId
                ?: bankLine?.let { if (type == EntryType.CONTRA && it.amount > 0) CASH_ACCOUNT else it.accountId }
                ?: CASH_ACCOUNT,
        )
    }
    var toAccount by remember {
        mutableStateOf(
            editing?.toAccountId ?: bankLine?.let {
                if (it.amount > 0) it.accountId else CASH_ACCOUNT
            } ?: BANK_ACCOUNT,
        )
    }
    var category by remember { mutableStateOf(editing?.category ?: "") }
    var remark by remember {
        mutableStateOf(editing?.remark ?: source?.let { "Against ${it.numberStr}" } ?: bankLine?.desc?.take(120) ?: "")
    }
    var toStore by remember { mutableStateOf(Db.stores.firstOrNull { it.id != storeId }?.id) }
    val lines = remember {
        mutableStateListOf<LineState>().apply {
            val init = editing?.lines ?: source?.lines
            init?.forEach { l -> Db.item(l.itemId)?.let { add(savedLine(it, l)) } }
            if (init == null) Db.item(itemId)?.let { add(newLine(it, 1.0, type, Db.party(party))) }
        }
    }
    val isCashAccount = Db.account(account)?.type != AccountType.BANK
    var pickParty by remember { mutableStateOf(false) }
    var pickItems by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var pickStore by remember { mutableStateOf(false) }
    var confirmNeg by remember { mutableStateOf<List<String>?>(null) }
    val stock = Db.stockMap()

    fun lineQtyPrimary(ls: LineState): Double {
        val it = Db.item(ls.itemId) ?: return 0.0
        return if (ls.useSec && it.hasSecUnit) num(ls.qty) / it.conversion else num(ls.qty)
    }
    fun linePricePrimary(ls: LineState): Double {
        val it = Db.item(ls.itemId) ?: return 0.0
        val p = if (ls.useSec && it.hasSecUnit) num(ls.price) * it.conversion else num(ls.price)
        return if (ls.incl && ls.gst + ls.cess > 0) p / (1 + (ls.gst + ls.cess) / 100) else p
    }
    val built = lines.mapNotNull { ls ->
        val it = Db.item(ls.itemId) ?: return@mapNotNull null
        EntryLine(
            it.id, it.name,
            lineQtyPrimary(
                ls,
            ),
            linePricePrimary(ls), ls.gst, it.unit, num(ls.disc).coerceIn(0.0, 100.0),
            if (it.trackBatch) ls.batch.trim() else "", if (it.trackBatch) ls.expiry else 0L,
            ls.cess,
            if (it.trackSerial) {
                ls.serials.split(',', '\n').map { s ->
                    s.trim()
                }.filter { s -> s.isNotEmpty() }.joinToString(", ")
            } else {
                ""
            },
        )
    }
    val partyObj = Db.party(party)
    val pv = settings.pointValue.takeIf { it > 0 } ?: 1.0
    var pointsTxt by remember { mutableStateOf((editing?.pointsUsed ?: 0.0).field()) }
    var vehicleNo by remember { mutableStateOf(editing?.vehicleNo ?: "") }
    var distance by remember { mutableStateOf(editing?.distanceKm?.takeIf { it > 0 }?.toString() ?: "") }
    var confirmCredit by remember { mutableStateOf<Double?>(null) }
    // The owner has agreed to go over the credit limit; "Save & View" is remembered while a question is on screen.
    var creditOk by remember { mutableStateOf(false) }
    var viewAfterSave by remember { mutableStateOf(false) }
    val pointsAvail = if (type == EntryType.SALE) Db.points(partyObj, editing) else 0.0
    val pointsUsed = num(pointsTxt).coerceIn(0.0, pointsAvail)
    val dueDate = when {
        editing != null && editing.dueDate > 0 && editing.date == date -> editing.dueDate

        type == EntryType.SALE && partyObj != null && partyObj.creditDays > 0 ->
            date +
                partyObj.creditDays * 86_400_000L

        else -> 0L
    }
    val draft0 = Entry(
        id = editing?.id ?: newEntryId, type = type, number = editing?.number ?: 0, storeId = storeId, partyId = party,
        date = date, lines = if (type.noItems) emptyList() else built.filter { it.qty > 0 },
        discount =
        num(discount) + pointsUsed * pv,
        charges = num(charges),
        paid = num(paid), mode = if (isCashAccount) "Cash" else mode, remark = remark.trim(),
        linkId =
        editing?.linkId ?: source?.id,
        otherStoreId = if (type == EntryType.TRANSFER_OUT) toStore else editing?.otherStoreId,
        createdAt = editing?.createdAt ?: System.currentTimeMillis(),
        accountId = account, toAccountId = if (type == EntryType.CONTRA) toAccount else null,
        category = if (type.usesCategory) category.trim().ifBlank { "Other" } else "",
        igst = Db.isInterState(partyObj), dueDate = dueDate,
        createdBy = editing?.createdBy ?: Session.name,
        pointsUsed = pointsUsed, vehicleNo = vehicleNo.trim().uppercase(), distanceKm = distance.toIntOrNull() ?: 0,
    )
    // Round the grand total to the nearest rupee (bills, not stock vouchers).
    val rounds = settings.roundOff && !type.isTransfer && type != EntryType.STOCK_IN && type != EntryType.STOCK_OUT
    val draft = if (rounds &&
        !type.noItems
    ) {
        draft0.copy(roundOff = kotlin.math.round(draft0.rawTotal) - draft0.rawTotal)
    } else {
        draft0
    }
    // For cash sales without a party the full amount is considered received.
    LaunchedEffect(draft.billTotal, party) {
        // Always a dot as the decimal mark: on phones set to a comma-decimal language "12,50" would be read back as 1250.
        if (type.tracksPayment && !paidTouched &&
            party == null
        ) {
            paid =
                draft.billTotal.takeIf { it > 0 }?.let { "%.2f".format(java.util.Locale.US, it) } ?: ""
        }
        if (type.tracksPayment && !paidTouched && party != null) paid = ""
    }

    fun doSave(view: Boolean) {
        if (saving) return
        saving = true
        val before = Db.stockMap()
        val transfer = type == EntryType.TRANSFER_OUT && editing == null
        // Refused (the reason is shown on screen): stay on the bill so nothing typed is lost.
        if (!(if (transfer) Db.saveTransfer(draft) else Db.saveEntry(draft)).ok) {
            saving = false
            return
        }
        val saved = if (transfer) null else draft.id
        notifyLowStock(ctx, before)
        if (bankLine != null && saved != null) Db.matchBankLine(bankLine.id, saved)
        toast(ctx, t("Saved successfully"))
        nav.back()
        if (view && saved != null) nav.navigate(Routes.entryView(saved))
    }

    fun trySave(view: Boolean) {
        viewAfterSave = view
        when (val r = BillRules.check(draft, editing, source, typedDiscount = num(discount), creditAgreed = creditOk)) {
            is BillRules.Result.Stop -> toast(ctx, r.message)
            is BillRules.Result.AskCredit -> confirmCredit = r.over
            is BillRules.Result.AskStock -> confirmNeg = r.short
            BillRules.Result.Ok -> doSave(view)
        }
    }

    Scaffold(
        topBar = {
            BackBar(
                t(
                    if (editing !=
                        null
                    ) {
                        "Edit {0}"
                    } else {
                        "New {0}"
                    },
                    if (type ==
                        EntryType.TRANSFER_OUT
                    ) {
                        t("Stock Transfer")
                    } else {
                        type.label
                    },
                ),
                { nav.back() },
                subtitle =
                (editing?.numberStr ?: (type.prefix + Db.nextNumber(type))) + "  •  " +
                    (Db.store(storeId)?.name ?: ""),
            )
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().imePadding()) {
                HorizontalDivider()
                if (!type.noItems) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(
                            tn(
                                draft.lines.size,
                                "Total ({0} item, qty {1})",
                                "Total ({0} items, qty {1})",
                                draft.totalQty.q(),
                            ),
                            Modifier.weight(1f),
                            color = TextMuted,
                        )
                        Text(money(draft.billTotal), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                }
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(onClick = { trySave(false) }, Modifier.weight(1f).height(52.dp)) { Text(t("Save")) }
                    if (type != EntryType.TRANSFER_OUT ||
                        editing != null
                    ) {
                        Button(onClick = { trySave(true) }, Modifier.weight(1f).height(52.dp)) {
                            Text(t(if (type.noItems) "Save & View" else "Save & View Bill"), maxLines = 1)
                        }
                    }
                }
            }
        },
        containerColor = Surface2,
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                InfoCard(Modifier.fillMaxWidth()) {
                    // Party (or target store) first and full width: names are long; the date is short.
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (type.usesParty) {
                            PickField(
                                t(if (type.isPayment) "Party *" else "Party"),
                                Db.party(party)?.name ?: t(
                                    if (type ==
                                        EntryType.SALE
                                    ) {
                                        "Cash Sale"
                                    } else {
                                        "Select party"
                                    },
                                ),
                            ) { pickParty = true }
                        }
                        if (type ==
                            EntryType.TRANSFER_OUT
                        ) {
                            PickField(t("To store *"), Db.store(toStore)?.name ?: t("Select")) {
                                pickStore =
                                    true
                            }
                        }
                        PickField(t("Date"), date.dateStr()) { pickDate = true }
                    }
                    Db.party(party)?.let { p ->
                        Text(
                            t("Current balance: ") + balanceLabel(Db.partyBalance(p) - (editing?.partyDelta ?: 0.0)),
                            fontSize = 12.sp,
                            color = TextMuted,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        if (draft.igst) {
                            Text(
                                t("Inter-state party ({0}): GST will be shown as IGST", p.state),
                                fontSize = 12.sp,
                                color = TextMuted,
                            )
                        }
                        if (p.wholesale &&
                            type.priceKind == PriceKind.SALE
                        ) {
                            Text(
                                t("Wholesale party: wholesale prices are used"),
                                fontSize = 12.sp,
                                color = TextMuted,
                            )
                        }
                        if (dueDate >
                            0
                        ) {
                            Text(
                                t("Payment due by {0} ({1} days credit)", dueDate.dateStr(), p.creditDays),
                                fontSize = 12.sp,
                                color = TextMuted,
                            )
                        }
                        if (p.creditLimit > 0 && type == EntryType.SALE) {
                            val over = Db.overCreditLimit(p, draft.due - (editing?.due ?: 0.0))
                            Text(
                                t("Credit limit: {0}", money(p.creditLimit)) +
                                    if (over > 0.004) " · " + t("crossed by {0}", money(over)) else "",
                                fontSize = 12.sp,
                                color = if (over > 0.004) OutRed else TextMuted,
                            )
                        }
                        if (p.priceListId != null && type.priceKind == PriceKind.SALE) {
                            Text(
                                t(
                                    "Price list: {0}",
                                    Db.priceLists.firstOrNull {
                                        it.id == p.priceListId
                                    }?.name ?: "",
                                ),
                                fontSize = 12.sp,
                                color = TextMuted,
                            )
                        }
                    }
                }
            }
            if (type.noItems) {
                item {
                    InfoCard(Modifier.fillMaxWidth()) {
                        if (type.usesCategory) {
                            Text(t("Category"), fontSize = 13.sp, color = TextMuted)
                            val cats = (
                                (if (type == EntryType.EXPENSE) EXPENSE_CATEGORIES else INCOME_CATEGORIES) +
                                    Db.entries.filter {
                                        it.type == type
                                    }.map { it.category }
                                ).filter { it.isNotBlank() }.distinct()
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                cats.forEach { c ->
                                    FilterChip(selected = category == c, onClick = {
                                        category = c
                                    }, label = { Text(c) })
                                }
                            }
                            Field(category, { category = it }, t("Category (or type a new one)"))
                            Spacer(Modifier.height(8.dp))
                        }
                        Field(
                            paid,
                            { paid = it },
                            when (type) {
                                EntryType.PAYMENT_IN, EntryType.INCOME -> "Amount received *"
                                EntryType.CONTRA -> "Amount to move *"
                                else -> "Amount paid *"
                            },
                            number = true,
                            prefix = settings.currency,
                        )
                        Spacer(Modifier.height(8.dp))
                        if (type == EntryType.CONTRA) {
                            Text(t("From"), fontSize = 13.sp, color = TextMuted)
                            AccountChips(account) { account = it }
                            Text(t("To"), fontSize = 13.sp, color = TextMuted)
                            AccountChips(toAccount) { toAccount = it }
                        } else {
                            Text(
                                if (type.cashSign >
                                    0
                                ) {
                                    "Received in"
                                } else {
                                    "Paid from"
                                },
                                fontSize = 13.sp,
                                color = TextMuted,
                            )
                            AccountChips(account) { account = it }
                            if (!isCashAccount) ModeChips(mode) { mode = it }
                        }
                    }
                }
            } else {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t("Items"), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Button(onClick = { pickItems = true }) {
                            Icon(Icons.Default.Add, null)
                            Spacer(Modifier.width(4.dp))
                            Text(t("Add Items"))
                        }
                    }
                }
                if (lines.isEmpty()) {
                    item {
                        InfoCard(Modifier.fillMaxWidth().clickable { pickItems = true }) {
                            Text(t("No items added"), fontWeight = FontWeight.Medium)
                            Text(
                                t("Tap Add Items, search or scan a barcode to add items to this entry"),
                                fontSize = 13.sp,
                                color = TextMuted,
                            )
                        }
                    }
                }
                itemsIndexed(lines, key = { _, l -> l.uid }) { idx, ls ->
                    val item = Db.item(ls.itemId) ?: return@itemsIndexed
                    LineCard(item, ls, stock[item.id] ?: 0.0, type, onRemove = { lines.removeAt(idx) })
                }
                item {
                    InfoCard(Modifier.fillMaxWidth()) {
                        Row {
                            Text(t("Taxable amount"), Modifier.weight(1f))
                            Text(money(draft.subtotal))
                        }
                        taxSplit(draft).forEach { (k, v) ->
                            Row {
                                Text(k, Modifier.weight(1f))
                                Text(money(v))
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Field(discount, {
                                discount = it
                            }, t("Discount"), Modifier.weight(1f), number = true, prefix = settings.currency)
                            Field(charges, {
                                charges = it
                            }, t("Extra charges"), Modifier.weight(1f), number = true, prefix = settings.currency)
                        }
                        if (pointsAvail > 0 || pointsUsed > 0) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Field(
                                    pointsTxt,
                                    {
                                        pointsTxt = it
                                    },
                                    t(
                                        "Use loyalty points (has {0})",
                                        pointsAvail.q(),
                                    ),
                                    Modifier.weight(1f),
                                    number = true,
                                )
                                Text("= " + money(pointsUsed * pv), color = TextMuted)
                            }
                        }
                        if (kotlin.math.abs(draft.roundOff) > 0.004) {
                            Row {
                                Text(
                                    t("Round Off"),
                                    Modifier.weight(1f),
                                    color = TextMuted,
                                )
                                Text(
                                    (
                                        if (draft.roundOff >
                                            0
                                        ) {
                                            "+ "
                                        } else {
                                            "- "
                                        }
                                        ) + money(kotlin.math.abs(draft.roundOff)),
                                    color = TextMuted,
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row {
                            Text(t("Grand Total"), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            Text(money(draft.billTotal), fontWeight = FontWeight.Bold)
                        }
                        if (type == EntryType.SALE && (draft.billTotal >= 50_000 || vehicleNo.isNotBlank())) {
                            Spacer(Modifier.height(6.dp))
                            Text(t("E-way bill details (needed above ₹50,000)"), fontSize = 13.sp, color = TextMuted)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Field(vehicleNo, { vehicleNo = it }, t("Vehicle no."), Modifier.weight(1.3f))
                                Field(distance, { v ->
                                    if (v.all(Char::isDigit) &&
                                        v.length <= 4
                                    ) {
                                        distance = v
                                    }
                                }, t("Distance km"), Modifier.weight(1f), number = true)
                            }
                        }
                        if (type.tracksPayment) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Field(
                                    paid,
                                    {
                                        paid = it
                                        paidTouched = true
                                    },
                                    t(
                                        if (type.partySign >
                                            0
                                        ) {
                                            "Received now"
                                        } else {
                                            "Paid now"
                                        },
                                    ),
                                    Modifier.weight(1f),
                                    number = true,
                                    prefix = settings.currency,
                                )
                                TextButton(onClick = {
                                    paid =
                                        "%.2f".format(java.util.Locale.US, draft.billTotal.coerceAtLeast(0.0))
                                    paidTouched =
                                        true
                                }) { Text(t("Full")) }
                            }
                            AccountChips(account) { account = it }
                            if (!isCashAccount) ModeChips(mode) { mode = it }
                            if (draft.due > 0.004) {
                                Text(
                                    t(
                                        "Balance due: {0}",
                                        money(draft.due),
                                    ) +
                                        (
                                            if (party ==
                                                null
                                            ) {
                                                "  " + t("(select a party to track dues)")
                                            } else {
                                                ""
                                            }
                                            ),
                                    color = Amber,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }
                }
            }
            if (settings.showRemark) {
                item {
                    Field(remark, { remark = it }, t("Remark / note (optional)"), singleLine = false)
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (pickDate) DatePick(date, { pickDate = false }, restrictPast = !settings.allowBackDate) { date = it }
    if (pickParty) {
        val preferred = if (type.priceKind == PriceKind.SALE) PartyType.CUSTOMER else PartyType.SUPPLIER
        PickerDialog(
            t("Select Party"),
            (if (type == EntryType.SALE) listOf(Party(id = "", name = "Cash Sale (no party)")) else emptyList()) +
                Db.parties.sortedWith(compareBy<Party> { it.type != preferred }.thenBy { it.name.lowercase() }),
            {
                it.name
            },
            {
                if (it.id.isEmpty()) {
                    ""
                } else {
                    listOf(it.type.label, it.phone).filter { s ->
                        s.isNotBlank()
                    }.joinToString(" • ")
                }
            },
            onDismiss = {
                pickParty = false
            },
            onAddNew = { nav.navigate(Routes.partyEdit()) },
            addLabel = "Add New Party",
        ) { party = it.id.ifEmpty { null } }
    }
    if (pickStore) {
        PickerDialog(t("Transfer to store"), Db.stores.filter { it.id != storeId }, { it.name }, onDismiss = {
            pickStore =
                false
        }) { toStore = it.id }
    }
    if (pickItems) {
        ItemPickerDialog(
            type = type,
            storeId = storeId,
            stock = stock,
            party = partyObj,
            already = lines.map { it.itemId }.toSet(),
            onDismiss = { pickItems = false },
            onAddItem = {
                pickItems = false
                nav.navigate(Routes.itemEdit())
            },
        ) { picked ->
            picked.forEach { (it, q) ->
                val existing = lines.firstOrNull { l -> l.itemId == it.id }
                if (existing != null && !it.trackBatch) {
                    existing.qty = (num(existing.qty) + q).q()
                } else {
                    lines.add(newLine(it, q, type, partyObj))
                }
            }
        }
    }
    confirmCredit?.let { over ->
        AlertDialog(
            onDismissRequest = { confirmCredit = null },
            title = { Text(t("Credit limit crossed")) },
            text = {
                Text(
                    t(
                        "{0} will owe {1} more than the credit limit of {2}. Save anyway?",
                        partyObj?.name ?: "",
                        money(over),
                        money(partyObj?.creditLimit ?: 0.0),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmCredit = null
                    creditOk = true
                    trySave(viewAfterSave)
                    creditOk =
                        false
                }) { Text(t("Save anyway")) }
            },
            dismissButton = { TextButton(onClick = { confirmCredit = null }) { Text(t("Cancel")) } },
        )
    }
    confirmNeg?.let { list ->
        AlertDialog(
            onDismissRequest = { confirmNeg = null },
            title = { Text(t("Low stock")) },
            text = {
                Text(
                    t("These items are less in stock:\n\n") + list.joinToString("\n") +
                        "\n\nStock will go negative. Save anyway?",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmNeg = null
                    doSave(viewAfterSave)
                }) { Text(t("Save anyway")) }
            },
            dismissButton = { TextButton(onClick = { confirmNeg = null }) { Text(t("Cancel")) } },
        )
    }
}

/** New bill line with default price, GST and (for batch items going out) the earliest-expiring batch. */
private fun newLine(i: Item, qty: Double, type: EntryType, party: Party?): LineState {
    // Composition dealers can't charge GST on sales.
    val noTax = type.isTransfer || type == EntryType.STOCK_IN || type == EntryType.STOCK_OUT ||
        (Db.settings.composition && type.priceKind == PriceKind.SALE)
    val fefo = if (i.trackBatch && type.stockSign < 0) Db.batches(i).firstOrNull { it.qty > 0.0001 } else null
    return LineState(
        i, qty, defaultPrice(i, type, party), if (noTax) 0.0 else i.gst, false, 0.0, fefo?.name ?: "",
        fefo?.expiry ?: 0L,
        if (noTax) 0.0 else i.cess,
    )
}

fun defaultPrice(i: Item, t: EntryType, p: Party? = null): Double =
    if (t.priceKind != PriceKind.SALE) i.purchasePrice else Db.salePriceFor(i, p)

/** Payment method for bank accounts (UPI, cheque, ...). */
@Composable
private fun ModeChips(mode: String, onChange: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PAYMENT_MODES.filter {
            it != "Cash"
        }.forEach { m -> FilterChip(selected = mode == m, onClick = { onChange(m) }, label = { Text(m) }) }
    }
}

/** Choose which cash or bank account the money goes into / comes out of. */
@Composable
fun AccountChips(selected: String, onChange: (String) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Db.accounts.forEach { a ->
            FilterChip(
                selected = selected == a.id,
                onClick = { onChange(a.id) },
                label = { Text(t(a.name)) },
                leadingIcon = {
                    Icon(
                        if (a.type ==
                            AccountType.CASH
                        ) {
                            Icons.Default.Payments
                        } else {
                            Icons.Default.AccountBalance
                        },
                        null,
                        Modifier.size(16.dp),
                    )
                },
            )
        }
    }
}

@Composable
private fun LineCard(item: Item, ls: LineState, stock: Double, type: EntryType, onRemove: () -> Unit) {
    val unit = if (ls.useSec && item.hasSecUnit) item.secUnit else item.unit
    InfoCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    t("Stock: {0}", "${stock.q()} ${item.unit}"),
                    fontSize = 12.sp,
                    color = if (isLow(item, stock)) OutRed else TextMuted,
                )
            }
            IconButton(onClick = onRemove) { Icon(Icons.Default.Close, "Remove", tint = TextMuted) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                ls.qty = (num(ls.qty) - 1).coerceAtLeast(0.0).q()
            }) { Icon(Icons.Default.RemoveCircleOutline, "Less") }
            Field(ls.qty, { ls.qty = it }, t("Qty"), Modifier.weight(1f), number = true)
            IconButton(onClick = { ls.qty = (num(ls.qty) + 1).q() }) { Icon(Icons.Default.AddCircleOutline, "More") }
            Field(ls.price, { ls.price = it }, "Price/$unit", Modifier.weight(1.2f), number = true)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Field(ls.disc, { ls.disc = it }, t("Disc %"), Modifier.width(96.dp), number = true)
            if (ls.gst >
                0
            ) {
                FilterChip(selected = ls.incl, onClick = {
                    ls.incl = !ls.incl
                }, label = { Text(t("Price incl. GST")) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.hasSecUnit) {
                FilterChip(selected = !ls.useSec, onClick = {
                    if (ls.useSec) {
                        ls.qty = (num(ls.qty) / item.conversion).exact()
                        ls.price =
                            (num(ls.price) * item.conversion).exact()
                        ls.useSec = false
                    }
                }, label = { Text(item.unit) })
                Spacer(Modifier.width(6.dp))
                FilterChip(selected = ls.useSec, onClick = {
                    if (!ls.useSec) {
                        ls.qty = (num(ls.qty) * item.conversion).exact()
                        ls.price =
                            (num(ls.price) / item.conversion).exact()
                        ls.useSec = true
                    }
                }, label = { Text(item.secUnit) })
            }
            Spacer(Modifier.weight(1f))
            val gross = num(ls.qty) * num(ls.price) * (1 - num(ls.disc).coerceIn(0.0, 100.0) / 100)
            val taxable = if (ls.incl) gross / (1 + (ls.gst + ls.cess) / 100) else gross
            val tax = taxable * (ls.gst + ls.cess) / 100
            Column(horizontalAlignment = Alignment.End) {
                Text(money(taxable + tax), fontWeight = FontWeight.SemiBold)
                if (ls.gst > 0) {
                    Text(
                        t("incl. {0}% GST", ls.gst.q()) + (
                            if (ls.cess > 0) {
                                " + " + t(
                                    "{0}% cess",
                                    ls.cess.q(),
                                )
                            } else {
                                ""
                            }
                            ) + " ${money(tax)}",
                        fontSize = 11.sp,
                        color = TextMuted,
                    )
                }
                if (num(ls.disc) >
                    0
                ) {
                    Text(t("after {0}% discount", num(ls.disc).q()), fontSize = 11.sp, color = TextMuted)
                }
            }
        }
        if (item.trackBatch && type.stockSign > 0) {
            var pickExp by remember { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(ls.batch, { ls.batch = it }, t("Batch no. *"), Modifier.weight(1f))
                PickField(
                    t("Expiry"),
                    if (ls.expiry >
                        0
                    ) {
                        ls.expiry.dateStr()
                    } else {
                        "Set date"
                    },
                    Modifier.weight(1f),
                ) { pickExp = true }
            }
            if (pickExp) {
                DatePick(
                    if (ls.expiry >
                        0
                    ) {
                        ls.expiry
                    } else {
                        System.currentTimeMillis()
                    },
                    { pickExp = false },
                ) { ls.expiry = it }
            }
        }
        if (item.trackBatch && type.stockSign < 0) {
            val bs = Db.batches(item).filter { it.qty > 0.0001 || it.name == ls.batch }
            Text(t("Batch (earliest expiry first)"), fontSize = 12.sp, color = TextMuted)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                bs.forEach { b ->
                    val expired = b.expiry in 1 until System.currentTimeMillis()
                    FilterChip(
                        selected = ls.batch == b.name,
                        onClick = {
                            ls.batch = b.name
                            ls.expiry = b.expiry
                        },
                        label = {
                            Text(
                                b.name.ifBlank { "No batch" } + " · ${b.qty.q()}" +
                                    (if (b.expiry > 0) " · exp ${b.expiry.dateStr()}" else ""),
                                color = if (expired) OutRed else Color.Unspecified,
                            )
                        },
                    )
                }
                if (bs.isEmpty()) Text(t("No batch in stock"), fontSize = 12.sp, color = OutRed)
            }
            bs.firstOrNull { it.name == ls.batch }?.let { b ->
                if (b.expiry in
                    1 until System.currentTimeMillis()
                ) {
                    Text(t("This batch has expired"), fontSize = 12.sp, color = OutRed)
                }
                if (num(ls.qty) >
                    b.qty + 1e-9
                ) {
                    Text(t("Only {0} left in this batch", b.qty.q()), fontSize = 12.sp, color = Amber)
                }
            }
        }
        if (item.trackSerial && type.stockSign != 0) {
            Field(ls.serials, { ls.serials = it }, t("Serial no. / IMEI (comma or new line)"), singleLine = false)
            val entered = ls.serials.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (type.stockSign < 0) {
                val free = Db.serialsInStock(item.id).filter { it !in entered }
                if (free.isNotEmpty()) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        free.take(30).forEach { sn ->
                            AssistChip(onClick = {
                                ls.serials = (entered + sn).joinToString(", ")
                            }, label = { Text(sn) })
                        }
                    }
                }
            }
            Text(
                t("{0} of {1} entered", entered.size, num(ls.qty).q()),
                fontSize = 11.sp,
                color = if (entered.size.toDouble() ==
                    num(ls.qty)
                ) {
                    TextMuted
                } else {
                    Amber
                },
            )
        }
        if (num(ls.qty) <=
            0
        ) {
            Text(t("Quantity can't be empty, this item will not be saved"), fontSize = 11.sp, color = OutRed)
        }
    }
}

@Composable
private fun ItemPickerDialog(
    type: EntryType,
    storeId: String,
    stock: Map<String, Double>,
    already: Set<String>,
    party: Party?,
    onDismiss: () -> Unit,
    onAddItem: () -> Unit,
    onDone: (List<Pair<Item, Double>>) -> Unit,
) {
    val ctx = LocalContext.current
    var q by remember { mutableStateOf("") }
    val chosen = remember { mutableStateMapOf<String, Double>() }
    val all = Db.items.filter { it.storeId == storeId }.sortedBy { it.name.lowercase() }
    val scan = rememberScanner { code ->
        val m = all.firstOrNull { it.barcode == code }
        if (m !=
            null
        ) {
            chosen[m.id] = (chosen[m.id] ?: 0.0) + 1
            toast(ctx, t("{0} added", m.name))
        } else {
            toast(ctx, t("No item with barcode {0}", code))
        }
    }
    val filtered = all.filter { q.isBlank() || it.name.contains(q, true) || it.barcode.contains(q) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Select items")) },
        text = {
            Column {
                SearchBox(q, { q = it }, t("Search item name, barcode"), onScan = scan)
                TextButton(onClick = onAddItem) {
                    Icon(Icons.Default.Add, null)
                    Text(t("Add new item"))
                }
                if (all.isEmpty()) Text(t("No items available. Please add items in this store."), color = TextMuted)
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(filtered, key = { it.id }) { i ->
                        val c = chosen[i.id] ?: 0.0
                        Row(
                            Modifier.fillMaxWidth().clickable { chosen[i.id] = c + 1 }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    i.name + if (i.id in
                                        already
                                    ) {
                                        "  ✓"
                                    } else {
                                        ""
                                    },
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    t(
                                        "Stock {0}",
                                        "${(stock[i.id] ?: 0.0).q()} ${i.unit}",
                                    ) +
                                        " • ${money(defaultPrice(i, type, party))}",
                                    fontSize = 12.sp,
                                    color = TextMuted,
                                )
                            }
                            if (c > 0) {
                                IconButton(onClick = {
                                    if (c <=
                                        1
                                    ) {
                                        chosen.remove(i.id)
                                    } else {
                                        chosen[i.id] = c - 1
                                    }
                                }) { Icon(Icons.Default.RemoveCircleOutline, "Less") }
                                Text(
                                    c.q(),
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.widthIn(min = 24.dp),
                                )
                                IconButton(onClick = {
                                    chosen[i.id] = c + 1
                                }) { Icon(Icons.Default.AddCircleOutline, "More") }
                            } else {
                                Icon(Icons.Default.AddCircleOutline, "Add", tint = Brand)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.isNotEmpty(), onClick = {
                onDone(chosen.mapNotNull { (id, q) -> all.firstOrNull { it.id == id }?.let { it to q } })
                onDismiss()
            }) { Text(tn(chosen.size, "Add {0} item", "Add {0} items")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
