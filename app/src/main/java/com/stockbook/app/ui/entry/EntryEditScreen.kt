@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.*

// The bill / entry editor: items, prices, GST, payments, and the item picker.

/**
 * A quantity or price for an editable box with up to 6 decimals ("0.083333"), where [field] keeps only 3.
 * Opening a saved bill and saving it again must not change it: 1 PCS of a 12-PCS box is 0.083333 BOX, not 0.083.
 */
internal fun Double.exact(): String = if (this == 0.0 || !isFinite()) {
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
    var free = l.free
    val useSec = item.hasSecUnit && !isRound(qty, 3) && isRound(qty * item.conversion, 3)
    if (useSec) {
        qty = Math.rint(qty * item.conversion * 1000) / 1000
        free = Math.rint(free * item.conversion * 1000) / 1000
        price /= item.conversion
    }
    val rate = l.gst + l.cess
    // Priced including GST (F5): shown at the price typed. Older bills didn't keep it: a price before tax that is
    // round once GST is added was typed that way.
    val incl = rate > 0 && (l.incl > 0 || (!isRound(price, 2) && isRound(price * (1 + rate / 100), 2)))
    if (l.incl > 0 && rate > 0) {
        price = if (useSec) l.incl / item.conversion else l.incl
    } else if (incl) {
        price = Math.rint(price * (1 + rate / 100) * 100) / 100
    }
    return LineState(item, qty, price, l.gst, useSec).apply {
        disc = l.discPct.field()
        batch = l.batch
        expiry = l.expiry
        cess = l.cess
        serials = l.serials
        this.incl = incl
        if (free > 0) this.free = free.exact()
    }
}

/** One item chosen in the picker: how many, and the price typed for it (null = the usual price). */
internal class PickedItem(val item: Item, val qty: Double, val price: Double?)

/**
 * One line of the bill being made, as its fields hold it. Made with the item, quantity, price, GST and unit; the
 * rest (discount, batch, cess, serials, price including GST, free pieces) starts empty and is set where known.
 */
internal class LineState(item: Item, qty: Double, price: Double, gst: Double, useSec: Boolean) {
    var cess by mutableDoubleStateOf(0.0)

    /** Pieces given (or got) free with this line, in the line's unit; blank = none. */
    var free by mutableStateOf("")

    /** Serial numbers / IMEIs, one per piece. */
    var serials by mutableStateOf("")

    /** Unique per line: the same item can appear twice with different batches. */
    val uid = newId()
    val itemId = item.id
    var batch by mutableStateOf("")
    var expiry by mutableLongStateOf(0L)
    var qty by mutableStateOf(qty.exact())
    var price by mutableStateOf(price.exact())
    var gst by mutableDoubleStateOf(gst)
    var useSec by mutableStateOf(useSec)

    /** Line discount in percent. */
    var disc by mutableStateOf("")

    /** The typed price already includes GST. */
    var incl by mutableStateOf(false)

    /**
     * Shown as one short row (name, qty × price, amount) instead of the full editor: lines added from the item picker
     * already have their quantity and price. Tapping the row opens the editor again.
     */
    var short by mutableStateOf(false)

    /** Came from the item picker, so the editor offers Done to fold it back into a short row. */
    var foldable = false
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
    copyId: String = "",
    heldId: String = "",
    preset: MoneyPreset = MoneyPreset(),
) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { EntryEditViewModel(app.shop, app.entries, app.bank, app.policy) }
    val editing = remember { vm.shop.entry(editId) }
    val source = remember { vm.shop.entry(fromId) }

    // A bill put on hold (B4), picked up again: filled in exactly as it was held, dated today; a line held before its
    // item's unit was corrected (F8) is put in the corrected unit.
    val held = remember {
        if (editId.isBlank()) {
            HeldBills.get(vm.shop.settings, heldId)?.let { h ->
                com.stockbook.app.data.UnitFix.catchUp(h, vm.shop.items.associateBy { it.id }) ?: h
            }
        } else {
            null
        }
    }
    // A copy of a bill: a new bill, dated today with the next number, filled in like that one but not linked to it.
    val copyOf = remember { held ?: if (editId.isBlank()) vm.shop.entry(copyId) else null }
    // "PROFORMA" opens a quotation sent as a proforma invoice (numbered PI-).
    val proforma = editing?.proforma ?: copyOf?.proforma ?: (typeName == "PROFORMA")
    val type = editing?.type ?: if (typeName == "PROFORMA") {
        EntryType.QUOTATION
    } else {
        runCatching { EntryType.valueOf(typeName) }.getOrDefault(EntryType.SALE)
    }
    val kindLabel = if (proforma) t("Proforma Invoice") else type.label
    // Returning items from a saved bill (B7): it starts with what is left to return on that bill.
    val returning = source != null && Returns.kindFor(source.type) == type
    var reverseCharge by remember { mutableStateOf(editing?.reverseCharge ?: copyOf?.reverseCharge ?: false) }
    val storeId = editing?.storeId ?: vm.shop.storeId
    val settings = vm.shop.settings
    val guideFirstSale = settings.showsFirstSaleGuide(
        type, editing != null, vm.shop.entries.any { it.type == EntryType.SALE },
    )

    // Creating an entry for an unmatched bank statement line: date, amount, account and narration come from the line.
    val bankLine = remember { vm.shop.bankLines.firstOrNull { it.id == bankLineId } }
    // One id per editor: a double tap on Save updates the same bill instead of making two.
    val newEntryId = remember { newId() }
    var saving by remember { mutableStateOf(false) }
    var party by remember {
        mutableStateOf(editing?.partyId ?: source?.partyId ?: copyOf?.partyId ?: partyId.ifBlank { null })
    }
    var date by remember { mutableLongStateOf(editing?.date ?: bankLine?.date ?: System.currentTimeMillis()) }
    var discount by remember {
        mutableStateOf(
            (
                (
                    editing?.let {
                        it.discount.rupees() -
                            it.pointsUsed * (settings.pointValue.takeIf { v -> v > 0 } ?: 1.0)
                    }
                        ?: source?.takeIf { !returning }?.discount?.rupees()
                        ?: copyOf?.let {
                            it.discount.rupees() - it.pointsUsed * (settings.pointValue.takeIf { v -> v > 0 } ?: 1.0)
                        }
                        ?: 0.0
                    )
                ).field(),
        )
    }
    var charges by remember {
        mutableStateOf(
            (editing?.charges ?: source?.takeIf { !returning }?.charges ?: copyOf?.charges)?.rupees()?.field()
                ?: 0.0.field(),
        )
    }
    var paid by remember {
        mutableStateOf(
            (
                editing?.paid?.rupees() ?: bankLine?.amount?.let {
                    kotlin.math.abs(it.rupees())
                } ?: (held ?: copyOf?.takeIf { it.type.noItems })?.paid?.rupees() ?: 0.0
                ).field(),
        )
    }
    var paidTouched by remember {
        mutableStateOf(editing != null || bankLine != null || held != null || copyOf?.type?.noItems == true)
    }
    var mode by remember { mutableStateOf((editing ?: copyOf)?.mode?.takeIf { it != "Cash" } ?: "UPI") }
    var account by remember {
        mutableStateOf(
            editing?.accountId
                ?: copyOf?.accountId
                ?: bankLine?.let {
                    if (type == EntryType.CONTRA &&
                        it.amount.isPositive
                    ) {
                        CASH_ACCOUNT
                    } else {
                        it.accountId
                    }
                }
                ?: preset.account.ifBlank { null }
                ?: CASH_ACCOUNT,
        )
    }
    var paymentChoice by remember {
        mutableStateOf(
            when {
                editing?.paid?.isZero == true && editing.partyId != null -> "Credit"
                editing?.accountId == CASH_ACCOUNT -> "Cash"
                editing?.mode == "Card" -> "Card"
                editing != null -> "UPI"
                party != null -> "Credit"
                else -> "Cash"
            },
        )
    }
    var paymentChoiceTouched by remember { mutableStateOf(editing != null) }
    var toAccount by remember {
        mutableStateOf(
            editing?.toAccountId ?: copyOf?.toAccountId ?: bankLine?.let {
                if (it.amount.isPositive) it.accountId else CASH_ACCOUNT
            } ?: preset.toAccount.ifBlank { null } ?: BANK_ACCOUNT,
        )
    }
    var category by remember {
        mutableStateOf(editing?.category ?: copyOf?.category ?: preset.category.ifBlank { null } ?: "")
    }
    var remark by remember {
        mutableStateOf(
            editing?.remark ?: source?.let { "Against ${it.numberStr}" } ?: copyOf?.remark ?: bankLine?.desc?.take(120)
                ?: "",
        )
    }
    var toStore by remember { mutableStateOf(vm.shop.stores.firstOrNull { it.id != storeId }?.id) }
    val lines = remember {
        mutableStateListOf<LineState>().apply {
            val init = editing?.lines
                ?: source?.let { if (returning) Returns.startLines(vm.shop.entries, it) else it.lines }
                ?: copyOf?.lines
            init?.forEach { l -> vm.shop.item(l.itemId)?.let { add(savedLine(it, l)) } }
            if (init == null) vm.shop.item(itemId)?.let { add(newLine(vm.shop, it, 1.0, type, vm.shop.party(party))) }
        }
    }
    val isCashAccount = vm.shop.account(account)?.type != AccountType.BANK
    var pickParty by remember { mutableStateOf(false) }
    var pickItems by remember { mutableStateOf(false) }

    // Adds [qty] of [found] to the bill (one more line, or more on the line it already has).
    fun addScanned(found: Item, qty: Double) {
        val line = lines.firstOrNull { it.itemId == found.id && !it.useSec }
        if (line != null) {
            line.qty = (num(line.qty) + qty).exact()
        } else {
            lines.add(newLine(vm.shop, found, qty, type, vm.shop.party(party)))
        }
        val now = lines.filter { it.itemId == found.id && !it.useSec }.sumOf { num(it.qty) }
        toast(ctx, t("{0} added ({1} on this bill)", found.name, now.exact()))
    }
    var askScanQty by remember { mutableStateOf<Pair<Item, () -> Unit>?>(null) }
    // Batch scan: the camera opens again after every barcode until Back; each scan adds one, or asks how many.
    val scanToBill = rememberBatchScanner { code, next ->
        val found = vm.shop.items.firstOrNull { it.barcode == code && it.storeId == storeId && !it.archived }
        when {
            found == null -> {
                toast(ctx, t("No item with barcode {0}", code))
                next()
            }

            settings.scanAskQty -> askScanQty = found to next

            else -> {
                addScanned(found, 1.0)
                next()
            }
        }
    }
    askScanQty?.let { (found, next) ->
        ScanQtyDialog(found, onDone = { askScanQty = null }) { qty ->
            askScanQty = null
            if (qty > 0) addScanned(found, qty)
            next()
        }
    }
    var pickDate by remember { mutableStateOf(false) }
    var pickStore by remember { mutableStateOf(false) }
    var confirmNeg by remember { mutableStateOf<List<String>?>(null) }
    var confirmWarnings by remember { mutableStateOf<List<String>?>(null) }
    val stock = vm.shop.stockMap()

    fun lineQtyPrimary(ls: LineState): Double {
        val it = vm.shop.item(ls.itemId) ?: return 0.0
        return if (ls.useSec && it.hasSecUnit) num(ls.qty) / it.conversion else num(ls.qty)
    }
    fun lineFreePrimary(ls: LineState): Double {
        val it = vm.shop.item(ls.itemId) ?: return 0.0
        val f = num(ls.free).coerceAtLeast(0.0)
        return if (ls.useSec && it.hasSecUnit) f / it.conversion else f
    }

    /** The typed price per primary unit, including GST when the line is priced that way. */
    fun lineTypedPrimary(ls: LineState): Double {
        val it = vm.shop.item(ls.itemId) ?: return 0.0
        return if (ls.useSec && it.hasSecUnit) num(ls.price) * it.conversion else num(ls.price)
    }
    fun lineInclPrimary(ls: LineState): Double = if (ls.incl && ls.gst + ls.cess > 0) lineTypedPrimary(ls) else 0.0
    fun linePricePrimary(ls: LineState): Double {
        val p = lineTypedPrimary(ls)
        return if (ls.incl && ls.gst + ls.cess > 0) p / (1 + (ls.gst + ls.cess) / 100) else p
    }
    val built = lines.mapNotNull { ls ->
        val it = vm.shop.item(ls.itemId) ?: return@mapNotNull null
        EntryLine(
            it.id, it.name,
            lineQtyPrimary(ls),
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
            lineFreePrimary(ls),
            incl = lineInclPrimary(ls),
        )
    }
    val partyObj = vm.shop.party(party)
    val pv = settings.pointValue.takeIf { it > 0 } ?: 1.0
    var pointsTxt by remember { mutableStateOf((editing?.pointsUsed ?: 0.0).field()) }
    var vehicleNo by remember { mutableStateOf(editing?.vehicleNo ?: "") }
    var distance by remember { mutableStateOf(editing?.distanceKm?.takeIf { it > 0 }?.toString() ?: "") }
    var transporter by remember { mutableStateOf(editing?.transporter ?: "") }
    var lrNo by remember { mutableStateOf(editing?.lrNo ?: "") }
    var showTransport by remember { mutableStateOf(false) }
    // The owner's own bill fields (Settings → Custom fields), e.g. PO number.
    val billFieldDefs = settings.fieldsOf(FieldKind.BILL)
    var billFields by remember { mutableStateOf(editing?.fields ?: copyOf?.fields ?: emptyMap()) }
    // Photos kept with the bill (a copy starts without the old bill's photos).
    var photos by remember { mutableStateOf(editing?.attachments ?: emptyList()) }
    var confirmCredit by remember { mutableStateOf<Double?>(null) }
    // The owner has agreed to go over the credit limit; "Save & View" is remembered while a question is on screen.
    var creditOk by remember { mutableStateOf(false) }
    var viewAfterSave by remember { mutableStateOf(false) }
    val pointsAvail = if (type == EntryType.SALE) vm.shop.points(partyObj, editing) else 0.0
    val pointsUsed = num(pointsTxt).coerceIn(0.0, pointsAvail)
    val dueDate = when {
        editing != null && editing.dueDate > 0 && editing.date == date -> editing.dueDate

        type == EntryType.SALE && partyObj != null && partyObj.creditDays > 0 ->
            date +
                partyObj.creditDays * 86_400_000L

        else -> 0L
    }
    val draft0 = Entry(
        id = editing?.id ?: newEntryId, type = type, number = editing?.number ?: 0, series = editing?.series ?: "",
        storeId = storeId, partyId = party,
        date = date, lines = if (type.noItems) emptyList() else built.filter { it.qty > 0 },
        discount =
        Paise.of(num(discount) + pointsUsed * pv),
        charges = Paise.of(num(charges)),
        paid = Paise.of(num(paid)), mode = if (isCashAccount) "Cash" else mode, remark = remark.trim(),
        linkId =
        editing?.linkId ?: source?.id,
        otherStoreId = if (type == EntryType.TRANSFER_OUT) toStore else editing?.otherStoreId,
        createdAt = editing?.createdAt ?: System.currentTimeMillis(),
        accountId = account, toAccountId = if (type == EntryType.CONTRA) toAccount else null,
        category = if (type.usesCategory) category.trim().ifBlank { "Other" } else "",
        igst = vm.shop.isInterState(partyObj), dueDate = dueDate,
        createdBy = editing?.createdBy ?: vm.userName,
        createdById = editing?.createdById ?: vm.userId,
        pointsUsed = pointsUsed, vehicleNo = vehicleNo.trim().uppercase(), distanceKm = distance.toIntOrNull() ?: 0,
        transporter = transporter.trim(), lrNo = lrNo.trim().uppercase(),
        fields = billFields.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() },
        proforma = proforma && type == EntryType.QUOTATION,
        reverseCharge = reverseCharge && type == EntryType.PURCHASE,
        attachments = photos,
    )
    // Round the grand total to the nearest rupee (bills, not stock vouchers).
    val rounds = settings.roundOff && !type.isTransfer && type != EntryType.STOCK_IN && type != EntryType.STOCK_OUT
    val draft = if (rounds && !type.noItems) {
        draft0.copy(roundOff = Paise.of(kotlin.math.round(draft0.rawTotal.rupees()) - draft0.rawTotal.rupees()))
    } else {
        draft0
    }
    // For cash sales without a party the full amount is considered received.
    LaunchedEffect(draft.billTotal, party, paymentChoice) {
        // Always a dot as the decimal mark: on phones set to a comma-decimal language "12,50" would be read back as 1250.
        if (type == EntryType.SALE && !paymentChoiceTouched) {
            paymentChoice = if (party == null) "Cash" else "Credit"
        }
        if (type.tracksPayment && !paidTouched) {
            paid = if (party == null || (type == EntryType.SALE && paymentChoice != "Credit")) {
                draft.billTotal.takeIf { it > Paise.ZERO }?.let {
                    "%.2f".format(java.util.Locale.US, it.rupees())
                } ?: ""
            } else {
                ""
            }
        }
    }

    fun performSave(view: Boolean) {
        if (saving) return
        saving = true
        val before = vm.shop.stockMap()
        val transfer = type == EntryType.TRANSFER_OUT && editing == null
        // Refused (the reason is shown on screen): stay on the bill so nothing typed is lost.
        if (!vm.save(draft, transfer)) {
            saving = false
            return
        }
        if (heldId.isNotBlank()) HeldBills.release(app.settings, heldId)
        if (type == EntryType.SALE && editing == null && settings.shopKind == "grocery") {
            app.settings.update { it.copy(firstSaleGuideDone = true) }
        }
        val saved = if (transfer) null else draft.id
        notifyLowStock(vm.shop, ctx, before)
        if (bankLine != null && saved != null) vm.matchBankLine(bankLine.id, saved)
        toast(ctx, t("Saved successfully"))
        nav.back()
        if (view && saved != null) nav.navigate(Routes.entryView(saved))
    }

    fun doSave(view: Boolean) {
        val warnings = BillWarnings.find(vm.shop, draft, editing, vm.canSeeCost)
        if (warnings.isNotEmpty()) {
            viewAfterSave = view
            confirmWarnings = warnings
        } else {
            performSave(view)
        }
    }

    fun trySave(view: Boolean) {
        viewAfterSave = view
        if (type == EntryType.SALE && paymentChoice == "Credit" && party == null) {
            toast(ctx, t("Select party for credit"))
            return
        }
        missingRequired(billFieldDefs, billFields).firstOrNull()?.let {
            toast(ctx, t("Fill in {0}", it))
            return
        }
        when (
            val r = BillRules.check(
                vm.shop,
                vm.shop.settings,
                draft,
                editing,
                source,
                BillRules.Asked(typedDiscount = num(discount), creditAgreed = creditOk, isOwner = vm.isOwner),
            )
        ) {
            is BillRules.Result.Stop -> toast(ctx, r.message)
            is BillRules.Result.AskCredit -> confirmCredit = r.over
            is BillRules.Result.AskStock -> confirmNeg = r.short
            BillRules.Result.Ok -> doSave(view)
        }
    }

    // Back on a bill that was changed asks first, so a slip of the thumb doesn't lose a half-made bill.
    // (createdAt is "now" on a new bill, so it is left out of the comparison.)
    // Taken a frame after opening, once the amount received has been filled in for a cash sale.
    var baseline by remember { mutableStateOf<Entry?>(null) }
    val currentDraft by rememberUpdatedState(draft)
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        baseline = currentDraft.copy(createdAt = 0)
    }
    val changed = baseline != null && draft.copy(createdAt = 0) != baseline
    var confirmLeave by remember { mutableStateOf(false) }
    BackHandler(enabled = changed && !saving) { confirmLeave = true }
    if (confirmLeave) {
        ConfirmDialog(
            t("Discard changes?"),
            t("What you typed on this bill will be lost."),
            t("Discard"),
            onDismiss = { confirmLeave = false },
        ) {
            confirmLeave = false
            nav.back()
        }
    }

    Scaffold(
        topBar = {
            BackBar(
                t(
                    if (editing != null) "Edit {0}" else "New {0}",
                    if (type == EntryType.TRANSFER_OUT) t("Stock Transfer") else kindLabel,
                ),
                { if (changed && !saving) confirmLeave = true else nav.back() },
                subtitle =
                (editing?.numberStr ?: vm.nextNumberStr(type, date, proforma)) + "  •  " +
                    (vm.shop.store(storeId)?.name?.let(::t) ?: ""),
            ) {
                // Hold (B4): set this half-made bill aside to serve another customer; it waits in Entries.
                val holdable = editing == null && !type.noItems && type != EntryType.TRANSFER_OUT
                if (holdable && draft.lines.isNotEmpty()) {
                    TextButton(onClick = {
                        val asHeld = draft.copy(id = heldId.ifBlank { newEntryId })
                        if (HeldBills.hold(app.settings, asHeld)) {
                            toast(ctx, t("Bill put on hold. Pick it up again in Entries."))
                            nav.back()
                        } else {
                            toast(ctx, t("Up to {0} bills can be on hold", HeldBills.MAX))
                        }
                    }) {
                        Icon(Icons.Default.PauseCircle, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(t("Hold"))
                    }
                }
            }
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(Surface2).navigationBarsPadding().imePadding()) {
                HorizontalDivider()
                if (!type.noItems) {
                    if (guideFirstSale && lines.isNotEmpty()) {
                        FirstSaleHint(4, "Check the total, then tap Save & View Bill.")
                    }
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
                        Text(money(draft.billTotal.rupees()), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                }
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // At least 52 dp high; with large text or a long translation the label wraps and the button grows.
                    OutlinedButton(onClick = { trySave(false) }, Modifier.weight(1f).heightIn(min = 52.dp)) {
                        Text(t("Save"))
                    }
                    if (type != EntryType.TRANSFER_OUT || editing != null) {
                        Button(onClick = { trySave(true) }, Modifier.weight(1f).heightIn(min = 52.dp)) {
                            Text(
                                t(if (type.noItems) "Save & View" else "Save & View Bill"),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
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
            if (type == EntryType.SALE && editing == null) {
                item {
                    InfoCard(Modifier.fillMaxWidth()) {
                        if (guideFirstSale && !paymentChoiceTouched) {
                            FirstSaleHint(1, "Choose how the customer will pay.") {
                                app.settings.update { it.copy(firstSaleGuideDone = true) }
                            }
                        }
                        Text(t("Payment type"), fontWeight = FontWeight.SemiBold)
                        BillPaymentTypeChips(paymentChoice) { chosen ->
                            paymentChoice = chosen
                            paymentChoiceTouched = true
                            when (chosen) {
                                "Cash" -> {
                                    account = CASH_ACCOUNT
                                    mode = "Cash"
                                    paidTouched = false
                                }

                                "UPI", "Card" -> {
                                    account = upiBankAccount(settings, vm.shop.accounts)
                                    mode = chosen
                                    paidTouched = false
                                }

                                else -> {
                                    account = CASH_ACCOUNT
                                    mode = "Cash"
                                    paid = ""
                                    paidTouched = true
                                    if (party == null) pickParty = true
                                }
                            }
                        }
                        if (paymentChoice == "UPI" || paymentChoice == "Card") {
                            Text(
                                t("Received in") + " " + t(vm.shop.account(account)?.name.orEmpty()),
                                color = TextMuted,
                            )
                        }
                        if (paymentChoice == "Credit" && party == null) {
                            Text(t("Select party for credit"), color = Amber)
                        }
                    }
                }
            }
            item {
                InfoCard(Modifier.fillMaxWidth()) {
                    // Party (or target store) first and full width: names are long; the date is short.
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (type.usesParty) {
                            PickField(
                                t(if (type.isPayment) "Party *" else "Party"),
                                vm.shop.party(party)?.name ?: t(
                                    if (type == EntryType.SALE) "Walk-in sale" else "Select party",
                                ),
                            ) { pickParty = true }
                        }
                        if (type == EntryType.TRANSFER_OUT) {
                            PickField(t("To store *"), vm.shop.store(toStore)?.name?.let(::t) ?: t("Select")) {
                                pickStore = true
                            }
                        }
                        PickField(t("Date"), date.dateStr()) { pickDate = true }
                    }
                    vm.shop.party(party)?.let { p ->
                        PartyNotes(
                            shop = vm.shop,
                            p = p,
                            type = type,
                            igst = draft.igst,
                            balance = vm.shop.partyBalance(p) - (editing?.partyDelta?.rupees() ?: 0.0),
                            dueDate = dueDate,
                            extraDue = (draft.due - (editing?.due ?: Paise.ZERO)).rupees(),
                        )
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
                                    vm.shop.entries.filter {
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
                                    }, label = { Text(t(c)) })
                                }
                            }
                            Field(category, { category = it }, t("Category (or type a new one)"))
                            Spacer(Modifier.height(8.dp))
                        }
                        Field(
                            paid,
                            { paid = it },
                            when (type) {
                                EntryType.PAYMENT_IN, EntryType.INCOME -> t("Amount received *")
                                EntryType.CONTRA -> t("Amount to move *")
                                else -> t("Amount paid *")
                            },
                            number = true,
                            prefix = settings.currency,
                        )
                        Spacer(Modifier.height(8.dp))
                        if (type == EntryType.CONTRA) {
                            Text(t("From"), fontSize = 13.sp, color = TextMuted)
                            AccountChips(account, all = true) { account = it }
                            Text(t("To"), fontSize = 13.sp, color = TextMuted)
                            AccountChips(toAccount, all = true) { toAccount = it }
                        } else {
                            Text(
                                t(if (type.cashSign > 0) "Received in" else "Paid from"),
                                fontSize = 13.sp,
                                color = TextMuted,
                            )
                            AccountChips(account) { account = it }
                            if (!isCashAccount) ModeChips(mode) { mode = it }
                        }
                    }
                }
            } else {
                if (guideFirstSale && lines.isEmpty()) {
                    item { FirstSaleHint(2, "Tap Add items or scan a barcode.") }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            t("Items"),
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        IconButton(onClick = scanToBill) {
                            Icon(Icons.Default.QrCodeScanner, t("Scan barcode"), tint = Brand)
                        }
                        Button(onClick = { pickItems = true }) {
                            Icon(Icons.Default.Add, null)
                            Spacer(Modifier.width(4.dp))
                            Text(t("Add items"))
                        }
                    }
                }
                if (lines.isEmpty()) {
                    item {
                        InfoCard(Modifier.fillMaxWidth().clickable { pickItems = true }) {
                            Text(t("No items added"), fontWeight = FontWeight.Medium)
                            Text(
                                t("Tap Add items, search or scan a barcode to add items to this entry"),
                                fontSize = 13.sp,
                                color = TextMuted,
                            )
                        }
                    }
                }
                // A new bill: the items used most on this kind of bill, one tap each, so a quick sale needs no list.
                if (lines.isEmpty() && editing == null) {
                    val quick = vm.quickItems(storeId, type)
                    if (quick.isNotEmpty()) {
                        item {
                            Text(
                                t("Most used"),
                                color = TextMuted,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        items(quick, key = { "q" + it.id }) { i ->
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp))
                                    .background(CardGray)
                                    .clickable { lines.add(newLine(vm.shop, i, 1.0, type, partyObj)) }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        i.name,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        t("Stock {0}", "${(stock[i.id] ?: 0.0).q()} ${i.unit}") +
                                            " • ${money(defaultPrice(vm.shop, i, type, partyObj))}",
                                        fontSize = 12.sp,
                                        color = TextMuted,
                                    )
                                }
                                Icon(Icons.Default.AddCircleOutline, t("Add"), tint = Brand)
                            }
                        }
                    }
                }
                if (guideFirstSale && lines.isNotEmpty()) {
                    item { FirstSaleHint(3, "Check the quantity and price of each item.") }
                }
                itemsIndexed(lines, key = { _, l -> l.uid }) { idx, ls ->
                    val item = vm.shop.item(ls.itemId) ?: return@itemsIndexed
                    // Earlier prices of the item on sale or purchase bills, for bills made with a party.
                    val past = if (type.usesParty && !type.noItems) {
                        remember(vm.shop.itemEntries(item.id), party) {
                            vm.shop.pastPrices(item.id, type.priceKind == PriceKind.SALE, party, editing?.id)
                        }
                    } else {
                        null
                    }
                    LineCard(
                        item, ls, stock[item.id] ?: 0.0, type, onRemove = { lines.removeAt(idx) },
                        past = past, partyName = partyObj?.name,
                    )
                }
                item {
                    InfoCard(Modifier.fillMaxWidth()) {
                        Row {
                            Text(t("Taxable amount"), Modifier.weight(1f))
                            Text(money(draft.subtotal.rupees()))
                        }
                        if (type == EntryType.PURCHASE && draft.tax + draft.cess > Paise.ZERO) {
                            CheckRow(
                                reverseCharge,
                                { reverseCharge = it },
                                t("Reverse charge"),
                                t("The supplier charges no GST: you pay it to the government and claim it back."),
                            )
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
                            PointsField(pointsTxt, { pointsTxt = it }, pointsAvail, pointsUsed * pv)
                        }
                        RoundOffRow(draft.roundOff)
                        Spacer(Modifier.height(6.dp))
                        Row {
                            Text(t("Grand Total"), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            Text(money(draft.billTotal.rupees()), fontWeight = FontWeight.Bold)
                        }
                        if (vm.canSeeCost && type in PROFIT_TYPES && draft.lines.isNotEmpty()) {
                            BillProfitRow(vm.shop.billProfit(draft.lines, draft.discount.rupees()))
                        }
                        if (type == EntryType.SALE || type == EntryType.DELIVERY_CHALLAN) {
                            val d = TransportDraft(vehicleNo, distance, transporter, lrNo)
                            val eway = type == EntryType.SALE && draft.billTotal >= Paise(5000000L)
                            Spacer(Modifier.height(6.dp))
                            if (eway || showTransport || !d.isEmpty) {
                                TransportFields(d, {
                                    vehicleNo = it.vehicleNo
                                    distance = it.distance
                                    transporter = it.transporter
                                    lrNo = it.lrNo
                                }, eway)
                            } else {
                                TextButton(onClick = { showTransport = true }) { Text(t("Add transport details ›")) }
                            }
                        }
                        if (type.tracksPayment) {
                            PaymentFields(
                                paid = paid,
                                onPaid = {
                                    paid = it
                                    paidTouched = true
                                },
                                label = t(if (type.partySign > 0) "Received now" else "Paid now"),
                                currency = settings.currency,
                                billTotal = draft.billTotal,
                                due = draft.due,
                                hasParty = party != null,
                                account = account,
                                onAccount = { account = it },
                                mode = mode,
                                onMode = { mode = it },
                                isCashAccount = isCashAccount,
                                showAccountPicker = type != EntryType.SALE || editing != null,
                            )
                        }
                    }
                }
            }
            if (billFieldDefs.isNotEmpty()) {
                item {
                    InfoCard(Modifier.fillMaxWidth()) {
                        CustomFieldInputs(billFieldDefs, billFields) { billFields = it }
                    }
                }
            }
            if (settings.showRemark) {
                item {
                    Field(remark, { remark = it }, t("Remark / note (optional)"), singleLine = false)
                }
            }
            item {
                InfoCard(Modifier.fillMaxWidth()) {
                    AttachmentPicker(editing?.id ?: newEntryId, photos) { photos = it }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (pickDate) DatePick(date, { pickDate = false }, restrictPast = !settings.allowBackDate) { date = it }
    if (pickParty) {
        val preferred = if (type.priceKind == PriceKind.SALE) PartyType.CUSTOMER else PartyType.SUPPLIER
        PickerDialog(
            t("Select party"),
            (if (type == EntryType.SALE) listOf(Party(id = "", name = t("Walk-in sale"))) else emptyList()) +
                vm.shop.parties.sortedWith(compareBy<Party> { it.type != preferred }.thenBy { it.name.lowercase() }),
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
        PickerDialog(t("Transfer to store"), vm.shop.stores.filter { it.id != storeId }, { it.name }, onDismiss = {
            pickStore = false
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
            picked.forEach { p ->
                val existing = lines.firstOrNull { l -> l.itemId == p.item.id }
                if (existing != null && !p.item.trackBatch) {
                    existing.qty = (num(existing.qty) + p.qty).q()
                    p.price?.let { existing.price = it.exact() }
                } else {
                    lines.add(
                        newLine(vm.shop, p.item, p.qty, type, partyObj, p.price).also {
                            // Only a finished line folds; one still missing something stays open until Done.
                            it.short = !needsInput(p.item, it, type)
                            it.foldable = true
                        },
                    )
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
                        money(partyObj?.creditLimit?.rupees() ?: 0.0),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmCredit = null
                    creditOk = true
                    trySave(viewAfterSave)
                    creditOk = false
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
    confirmWarnings?.let { warnings ->
        AlertDialog(
            onDismissRequest = { confirmWarnings = null },
            title = { Text(t("Check this bill")) },
            text = { Text(warnings.joinToString("\n\n")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmWarnings = null
                    performSave(viewAfterSave)
                }) { Text(t("Save anyway")) }
            },
            dismissButton = { TextButton(onClick = { confirmWarnings = null }) { Text(t("Cancel")) } },
        )
    }
}

/** New bill line with default price, GST and (for batch items going out) the earliest-expiring batch. */
private fun newLine(
    shop: ShopQueries,
    i: Item,
    qty: Double,
    type: EntryType,
    party: Party?,
    price: Double? = null,
): LineState {
    // Composition dealers can't charge GST on sales.
    val noTax = type.isTransfer || type == EntryType.STOCK_IN || type == EntryType.STOCK_OUT ||
        (shop.settings.composition && type.priceKind == PriceKind.SALE)
    val fefo = if (i.trackBatch && type.stockSign < 0) shop.batches(i).firstOrNull { it.qty > 0.0001 } else null
    return LineState(i, qty, price ?: defaultPrice(shop, i, type, party), if (noTax) 0.0 else i.gst, false).apply {
        batch = fefo?.name.orEmpty()
        expiry = fefo?.expiry ?: 0L
        cess = if (noTax) 0.0 else i.cess
        incl = !noTax && startsInclGst(i, type)
    }
}

/** An item priced including GST (F5) starts its sale-side lines that way: the price is used as typed. */
private fun startsInclGst(i: Item, type: EntryType) =
    i.priceInclGst && type.priceKind == PriceKind.SALE && i.gst + i.cess > 0

fun defaultPrice(shop: ShopQueries, i: Item, t: EntryType, p: Party? = null): Double =
    if (t.priceKind != PriceKind.SALE) i.purchasePrice else shop.salePriceFor(i, p)

/** Sale-side bills that show the profit they make while being made. */
private val PROFIT_TYPES = setOf(EntryType.SALE, EntryType.QUOTATION, EntryType.SALES_ORDER, EntryType.DELIVERY_CHALLAN)

@Composable
private fun FirstSaleHint(step: Int, message: String, onSkip: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .background(BrandSoft, RoundedCornerShape(12.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$step/4 · ${t(message)}",
            Modifier.weight(1f),
            color = Brand,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        if (onSkip != null) TextButton(onClick = onSkip) { Text(t("Skip tips")) }
    }
}

/** Accounts and category a new money entry starts with (see [com.stockbook.app.Routes.moneyEntry]). */
data class MoneyPreset(val account: String = "", val toAccount: String = "", val category: String = "")

/**
 * After a scan, with "Ask quantity after each scan" on: how many of [item] to add. Add opens the camera for the
 * next item; Done ends the batch.
 */
@Composable
private fun ScanQtyDialog(item: Item, onDone: () -> Unit, onAdd: (Double) -> Unit) {
    var qty by remember { mutableStateOf("1") }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(item.name) },
        text = { Field(qty, { qty = it }, t("Quantity ({0})", t(item.unit)), number = true) },
        confirmButton = {
            TextButton(enabled = num(qty) > 0, onClick = { onAdd(num(qty)) }) { Text(t("Add and scan next")) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(t("Done")) } },
    )
}
