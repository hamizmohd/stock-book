@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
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
internal fun savedLine(item: Item, l: EntryLine): LineState {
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
@Suppress("LongMethod") // The editor owns one shared draft and its Compose state across the screen.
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
    val bill = remember {
        vm.bill {
            val start = BillStart(vm.shop, typeName, editId, fromId, bankLineId, copyId, heldId)
            EntryEditViewModel.Bill(start, BillForm(vm.shop, start, partyId, itemId, preset))
        }
    }
    val start = bill.start
    val form = bill.form
    PickAddedParty(form)
    val haptics = rememberHaptics()
    val save = remember { BillSave(ctx, nav, vm, start, heldId, haptics) }
    if (save.saving) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val type = start.type
    val guide = vm.shop.settings.showsFirstSaleGuide(
        type, start.editing != null, vm.shop.entries.any { it.type == EntryType.SALE },
    )
    val draft = form.draft(start.editing?.id ?: vm.newEntryId, vm.userName, vm.userId)
    val stock = vm.shop.stockMap()
    LaunchedEffect(draft.billTotal, draft.tdsAmount, form.party, form.paymentChoice) {
        // What the party pays: the bill less any TDS kept back (F6).
        form.fillPaid(draft.billTotal - draft.tdsAmount)
    }
    LaunchedEffect(draft.lines) { form.followReturnDiscount(draft.lines) }
    val scan = rememberBillScanner(form, vm.shop, start.storeId)
    var pick by rememberSaveable { mutableStateOf(BillPick.NONE) }
    var details by rememberSaveable { mutableStateOf(false) }

    // Back on a bill that was changed asks first, so a slip of the thumb doesn't lose a half-made bill.
    val changed = rememberBillChanged(draft, bill)
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = changed && !save.saving) { confirmLeave = true }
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
            EntryEditTopBar(
                start, vm, form.date, draft,
                onBack = { if (changed && !save.saving) confirmLeave = true else nav.back() },
                onHold = { save.hold(draft, vm.newEntryId) },
            )
        },
        bottomBar = {
            EntryEditBottomBar(
                type,
                canView = type != EntryType.TRANSFER_OUT || start.editing != null,
                draft = draft,
                showHint = guide && form.lines.isNotEmpty(),
            ) { view -> save.trySave(view, draft, form) }
        },
        containerColor = Surface2,
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad),
            contentPadding = PaddingValues(Space.M),
            verticalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            val skipGuide = { app.settings.update { it.copy(firstSaleGuideDone = true) } }
            billTop(BillTop(form, vm, start, draft, guide, skipGuide), onDetails = { details = true }) { pick = it }
            if (type.noItems) {
                item { MoneyEntryCard(form, vm) }
            } else {
                billItems(form, vm, stock, guide, scan) { pick = BillPick.ITEMS }
                item { BillTotalsCard(form, draft, vm) }
            }
            billExtras(form, vm.shop.settings, start.editing?.id ?: vm.newEntryId)
        }
    }

    if (details) {
        BillDetailsSheet(form, vm, start, draft, onDismiss = { details = false }) {
            details = false
            pick = it
        }
    }
    BillPickers(pick, form, vm, nav, stock) { pick = BillPick.NONE }
    BillSaveDialogs(save, form, draft)
}

/** The list or calendar open over the bill. */
private enum class BillPick { NONE, PARTY, ITEMS, DATE, STORE }

/** What the top of the bill needs: the form, the bill as it stands, and whether the first-sale tips show. */
private class BillTop(
    val form: BillForm,
    val vm: EntryEditViewModel,
    val start: BillStart,
    val draft: Entry,
    val guide: Boolean,
    val onSkipGuide: () -> Unit,
)

/** A new sale chooses how it is paid. */
private val BillStart.takesPayment get() = type == EntryType.SALE && editing == null

/** A bill with a party and items folds its top cards into one line (A5). */
private val EntryType.compactTop get() = usesParty && !noItems && this != EntryType.TRANSFER_OUT

/**
 * The top of the bill. Items first (A5): on a bill with a party and items, party, date and payment fold into one
 * line; most counter sales keep "Walk-in · Today · Cash", and a tap opens them all ([onDetails]). Other entries keep
 * their cards.
 */
private fun LazyListScope.billTop(top: BillTop, onDetails: () -> Unit, onPick: (BillPick) -> Unit) {
    val (form, vm, start) = Triple(top.form, top.vm, top.start)
    val tips = top.guide && !form.paymentChoiceTouched && start.takesPayment
    if (start.type.compactTop) {
        item { BillSummaryLine(form, vm, start, top.draft, tips, top.onSkipGuide, onDetails) }
        return
    }
    if (start.takesPayment) {
        item { SalePaymentCard(form, vm, showGuide = tips, onSkipGuide = top.onSkipGuide) { onPick(BillPick.PARTY) } }
    }
    item { PartyDateCard(form, vm, start, top.draft) { onPick(it) } }
}

/**
 * Batch scan: the camera opens again after every barcode until Back; each scan adds one, or asks how many
 * ("Ask quantity after each scan").
 */
@Composable
private fun rememberBillScanner(form: BillForm, shop: ShopQueries, storeId: String): () -> Unit {
    val ctx = LocalContext.current
    var askScanQty by remember { mutableStateOf<Pair<Item, () -> Unit>?>(null) }
    val add = { found: Item, qty: Double ->
        val now = form.addScanned(found, qty)
        toast(ctx, t("{0} added ({1} on this bill)", found.name, now.exact()))
    }
    val scan = rememberBatchScanner { code, next ->
        val found = shop.items.firstOrNull { it.barcode == code && it.storeId == storeId && !it.archived }
        when {
            found == null -> {
                toast(ctx, t("No item with barcode {0}", code))
                next()
            }

            shop.settings.scanAskQty -> askScanQty = found to next

            else -> {
                add(found, 1.0)
                next()
            }
        }
    }
    askScanQty?.let { (found, next) ->
        ScanQtyDialog(found, onDone = { askScanQty = null }) { qty ->
            askScanQty = null
            if (qty > 0) add(found, qty)
            next()
        }
    }
    return scan
}

/**
 * Whether [draft] differs from the bill as it opened. Taken a frame after opening, once the amount received has been
 * filled in for a cash sale; createdAt is "now" on a new bill, so it is left out of the comparison.
 */
@Composable
private fun rememberBillChanged(draft: Entry, bill: EntryEditViewModel.Bill): Boolean {
    val currentDraft by rememberUpdatedState(draft)
    LaunchedEffect(Unit) {
        // Kept with the bill: back from another screen (or after the phone turned) it is not taken again.
        if (bill.opened != null) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        bill.opened = currentDraft.copy(createdAt = 0)
    }
    val opened = bill.opened
    return opened != null && draft.copy(createdAt = 0) != opened
}

@Composable
private fun EntryEditTopBar(
    start: BillStart,
    vm: EntryEditViewModel,
    date: Long,
    draft: Entry,
    onBack: () -> Unit,
    onHold: () -> Unit,
) {
    BackBar(
        start.title(),
        onBack,
        subtitle = (start.editing?.numberStr ?: vm.nextNumberStr(start.type, date, start.proforma)) + "  •  " +
            (vm.shop.store(start.storeId)?.name?.let(::t) ?: ""),
    ) {
        // Hold (B4): set this half-made bill aside to serve another customer; it waits in Entries.
        val holdable = start.editing == null && !start.type.noItems && start.type != EntryType.TRANSFER_OUT
        if (holdable && draft.lines.isNotEmpty()) {
            TextButton(onClick = onHold) {
                Icon(Icons.Default.PauseCircle, null, Modifier.size(18.dp))
                Spacer(Modifier.width(Space.Xs))
                Text(t("Hold"))
            }
        }
    }
}

/** The total and the Save buttons; [canView] adds "Save & View" (not on a new stock transfer). */
@Composable
private fun EntryEditBottomBar(
    type: EntryType,
    canView: Boolean,
    draft: Entry,
    showHint: Boolean,
    onSave: (view: Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Surface2).navigationBarsPadding().imePadding()) {
        HorizontalDivider()
        if (!type.noItems) {
            if (showHint) FirstSaleHint(4, "Check the total, then tap Save & View Bill.")
            BillTotalBar(draft)
        }
        Row(
            Modifier.padding(horizontal = Space.M, vertical = Space.S),
            horizontalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            // At least 52 dp high; with large text or a long translation the label wraps and the button grows.
            OutlinedButton(onClick = { onSave(false) }, Modifier.weight(1f).heightIn(min = 52.dp)) {
                Text(t("Save"))
            }
            if (canView) {
                Button(onClick = { onSave(true) }, Modifier.weight(1f).heightIn(min = 52.dp)) {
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
}

/**
 * The bill's total above Save (A5): a tap opens the amount before GST and the GST split, so the tax can be checked
 * before saving. The total rolls to its new value as lines change (A3).
 */
@Composable
private fun BillTotalBar(draft: Entry) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().growing()
            .clickable(onClickLabel = t(if (open) "Hide GST" else "Show GST")) { open = !open }
            .padding(horizontal = Space.L, vertical = Space.S),
    ) {
        if (open) {
            TotalBarRow(t("Amount before GST"), money(draft.subtotal.rupees()))
            taxSplit(draft).forEach { (k, v) -> TotalBarRow(k, money(v)) }
            Spacer(Modifier.height(Space.Xs))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                tn(draft.lines.size, "Total ({0} item, qty {1})", "Total ({0} items, qty {1})", draft.totalQty.q()),
                Modifier.weight(1f),
                color = TextMuted,
            )
            Icon(
                if (open) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                null,
                tint = TextMuted,
                modifier = Modifier.size(IconSize.Medium),
            )
            Spacer(Modifier.width(Space.Xs))
            RollingAmount(draft.billTotal.v, draft.lines.size)
        }
    }
}

@Composable
private fun TotalBarRow(label: String, value: String) {
    Row {
        Text(label, Modifier.weight(1f), style = SbType.BodySmall, color = TextMuted)
        Text(value, style = SbType.BodySmall, color = Ink)
    }
}

/**
 * The total, rolling up when a line is added and down when one is taken off. Typing a quantity or price changes the
 * figure in place (no roll on every key); still with "Remove animations" on.
 */
@Composable
private fun RollingAmount(paise: Long, lines: Int) {
    val still = LocalReducedMotion.current
    AnimatedContent(
        paise to lines,
        contentKey = { it.second },
        transitionSpec = {
            if (still) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val up = targetState.first > initialState.first
                (
                    slideInVertically(Motion.enter(Motion.FAST)) { h ->
                        if (up) h / 2 else -h / 2
                    } + fadeIn(Motion.enter(Motion.FAST))
                    )
                    .togetherWith(fadeOut(Motion.exit()))
            }
        },
        label = "total",
    ) { shown -> Text(money(Paise(shown.first).rupees()), fontWeight = FontWeight.Bold, style = SbType.Title) }
}

/** A new sale: Cash, UPI, Card or Credit; credit without a party opens the party list ([onNeedParty]). */
@Composable
private fun SalePaymentCard(
    form: BillForm,
    vm: EntryEditViewModel,
    showGuide: Boolean,
    onSkipGuide: () -> Unit,
    onNeedParty: () -> Unit,
) {
    InfoCard(Modifier.fillMaxWidth()) {
        if (showGuide) FirstSaleHint(1, "Tap the line below to choose how the customer will pay.", onSkipGuide)
        Text(t("Payment type"), fontWeight = FontWeight.SemiBold)
        BillPaymentTypeChips(form.paymentChoice) { chosen ->
            if (form.choosePayment(chosen, upiBankAccount(vm.shop.settings, vm.shop.accounts))) onNeedParty()
        }
        if (form.paymentChoice == "UPI" || form.paymentChoice == "Card") {
            Text(t("Received in") + " " + t(vm.shop.account(form.account)?.name.orEmpty()), color = TextMuted)
        }
        if (form.paymentChoice == "Credit" && form.party == null) {
            Text(t("Select party for credit"), color = Amber)
        }
    }
}

/** Party (or the store a transfer goes to) and date, with what the shop should know about the party. */
@Composable
private fun PartyDateCard(
    form: BillForm,
    vm: EntryEditViewModel,
    start: BillStart,
    draft: Entry,
    notes: Boolean = true,
    onPick: (BillPick) -> Unit,
) {
    val type = start.type
    InfoCard(Modifier.fillMaxWidth()) {
        // Party (or target store) first and full width: names are long; the date is short.
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            if (type.usesParty) {
                PickField(
                    t(if (type.isPayment) "Party *" else "Party"),
                    form.partyObj?.name ?: t(if (type == EntryType.SALE) "Walk-in sale" else "Select party"),
                ) { onPick(BillPick.PARTY) }
            }
            if (type == EntryType.TRANSFER_OUT) {
                PickField(t("To store *"), vm.shop.store(form.toStore)?.name?.let(::t) ?: t("Select")) {
                    onPick(BillPick.STORE)
                }
            }
            PickField(t("Date"), form.date.dateStr()) { onPick(BillPick.DATE) }
        }
        if (notes) BillPartyNotes(form, vm, start, draft)
    }
}

/** What the shop should know about the bill's party: balance, credit limit, due date, GST state. */
@Composable
private fun BillPartyNotes(form: BillForm, vm: EntryEditViewModel, start: BillStart, draft: Entry) {
    form.partyObj?.let { p ->
        PartyNotes(
            shop = vm.shop,
            p = p,
            type = start.type,
            igst = draft.igst,
            balance = vm.shop.partyBalance(p) - (start.editing?.partyDelta?.rupees() ?: 0.0),
            dueDate = form.dueDate,
            extraDue = (draft.due - (start.editing?.due ?: Paise.ZERO)).rupees(),
        )
    }
}

/**
 * The bill's party, date and payment on one line ("Walk-in sale · Today · Cash"); a tap opens them in a sheet. Below
 * it, what needs the owner's eye: credit with no party yet, and the party's notes.
 */
@Composable
private fun BillSummaryLine(
    form: BillForm,
    vm: EntryEditViewModel,
    start: BillStart,
    draft: Entry,
    showGuide: Boolean,
    onSkipGuide: () -> Unit,
    onOpen: () -> Unit,
) {
    val type = start.type
    val sale = type == EntryType.SALE
    val parts = buildList {
        add(form.partyObj?.name ?: t(if (sale) "Walk-in sale" else "Select party"))
        add(if (startOfDay(form.date) == startOfDay(System.currentTimeMillis())) t("Today") else form.date.dateStr())
        if (sale && start.editing == null) {
            val account = vm.shop.account(form.account)?.name
            val upiOrCard = form.paymentChoice == "UPI" || form.paymentChoice == "Card"
            add(t(form.paymentChoice) + if (upiOrCard && account != null) " (${t(account)})" else "")
        }
    }
    InfoCard(Modifier.fillMaxWidth()) {
        if (showGuide) FirstSaleHint(1, "Tap the line below to choose how the customer will pay.", onSkipGuide)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(Corners.Small)
                .clickable(onClickLabel = t("Change"), onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (form.partyObj == null) Icons.Default.Storefront else Icons.Default.Person,
                null,
                tint = Brand,
                modifier = Modifier.size(IconSize.Medium),
            )
            Spacer(Modifier.width(Space.S))
            Text(
                parts.joinToString(" · "),
                Modifier.weight(1f),
                fontWeight = FontWeight.SemiBold,
                color = Ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Default.ExpandMore, null, tint = Brand)
        }
        if (form.paymentChoice == "Credit" && form.partyObj == null && sale) {
            Text(t("Select party for credit"), color = Amber, style = SbType.BodySmall)
        }
        BillPartyNotes(form, vm, start, draft)
    }
}

/** Party, date and payment of the bill, opened from [BillSummaryLine]; [onPick] closes it and opens a list. */
@Composable
private fun BillDetailsSheet(
    form: BillForm,
    vm: EntryEditViewModel,
    start: BillStart,
    draft: Entry,
    onDismiss: () -> Unit,
    onPick: (BillPick) -> Unit,
) {
    BillDetailsSheetFrame(onDismiss) {
        if (start.takesPayment) {
            SalePaymentCard(form, vm, showGuide = false, onSkipGuide = {}) { onPick(BillPick.PARTY) }
        }
        PartyDateCard(form, vm, start, draft, notes = false) { onPick(it) }
    }
}

@Composable
private fun BillDetailsSheetFrame(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Surface2,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = Space.L, end = Space.L, bottom = Space.Xxl),
            verticalArrangement = Arrangement.spacedBy(Space.M),
        ) {
            content()
            Button(onClick = onDismiss, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(t("Done")) }
        }
    }
}

/** A money entry (payment, expense, income, contra): category, amount and the accounts it moves through. */
@Composable
private fun MoneyEntryCard(form: BillForm, vm: EntryEditViewModel) {
    val type = form.type
    InfoCard(Modifier.fillMaxWidth()) {
        if (type.usesCategory) {
            CategoryChips(form, vm.shop)
            Spacer(Modifier.height(Space.S))
        }
        val amountLabel = when (type) {
            EntryType.PAYMENT_IN, EntryType.INCOME -> t("Amount received *")
            EntryType.CONTRA -> t("Amount to move *")
            else -> t("Amount paid *")
        }
        Field(form.paid, { form.paid = it }, amountLabel, number = true, prefix = vm.shop.settings.currency)
        Spacer(Modifier.height(Space.S))
        if (type == EntryType.CONTRA) {
            Text(t("From"), style = SbType.BodySmall, color = TextMuted)
            AccountChips(form.account, all = true) { form.account = it }
            Text(t("To"), style = SbType.BodySmall, color = TextMuted)
            AccountChips(form.toAccount, all = true) { form.toAccount = it }
        } else {
            Text(t(if (type.cashSign > 0) "Received in" else "Paid from"), style = SbType.BodySmall, color = TextMuted)
            AccountChips(form.account) { form.account = it }
            if (!form.isCashAccount) ModeChips(form.mode) { form.mode = it }
        }
    }
}

/** The usual categories and the ones used before on this kind of entry, or a new one typed. */
@Composable
private fun CategoryChips(form: BillForm, shop: ShopQueries) {
    Text(t("Category"), style = SbType.BodySmall, color = TextMuted)
    val usual = if (form.type == EntryType.EXPENSE) EXPENSE_CATEGORIES else INCOME_CATEGORIES
    val cats = (usual + shop.entries.filter { it.type == form.type }.map { it.category })
        .filter { it.isNotBlank() }.distinct()
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(vertical = Space.Xs),
        horizontalArrangement = Arrangement.spacedBy(Space.Xs),
    ) {
        cats.forEach { c ->
            FilterChip(selected = form.category == c, onClick = { form.category = c }, label = { Text(t(c)) })
        }
    }
    Field(form.category, { form.category = it }, t("Category (or type a new one)"))
}

/** The items on the bill: Add / Scan, the most used items on a new bill, and a card for each line. */
private fun LazyListScope.billItems(
    form: BillForm,
    vm: EntryEditViewModel,
    stock: Map<String, Double>,
    guide: Boolean,
    scan: () -> Unit,
    onPickItems: () -> Unit,
) {
    if (guide && form.lines.isEmpty()) {
        item { FirstSaleHint(2, "Tap Add items or scan a barcode.") }
    }
    item { ItemsHeader(scan, onPickItems) }
    if (form.lines.isEmpty()) {
        item {
            InfoCard(Modifier.fillMaxWidth().clickable(onClick = onPickItems)) {
                Text(t("No items added"), fontWeight = FontWeight.Medium)
                Text(
                    t("Tap Add items, search or scan a barcode to add items to this entry"),
                    style = SbType.BodySmall,
                    color = TextMuted,
                )
            }
        }
    }
    // A new bill: the items used most on this kind of bill, one tap each, so a quick sale needs no list.
    if (form.lines.isEmpty() && !form.isEditing) quickItems(form, vm, stock)
    if (guide && form.lines.isNotEmpty()) {
        item { FirstSaleHint(3, "Check the quantity and price of each item.") }
    }
    itemsIndexed(form.lines, key = { _, l -> l.uid }) { _, ls ->
        val item = vm.shop.item(ls.itemId) ?: return@itemsIndexed
        val type = form.type
        // Earlier prices of the item on sale or purchase bills, for bills made with a party.
        val past = if (type.usesParty && !type.noItems) {
            remember(vm.shop.itemEntries(item.id), form.party) {
                vm.shop.pastPrices(item.id, type.priceKind == PriceKind.SALE, form.party, form.editingId)
            }
        } else {
            null
        }
        val notices = LocalContext.current.container.notices
        Box(movingRow()) {
            LineCard(
                item, ls, stock[item.id] ?: 0.0, type,
                onRemove = {
                    // A6: a line taken off by mistake comes back, in its place, with Undo.
                    val at = form.lines.indexOf(ls)
                    if (at >= 0) {
                        form.lines.removeAt(at)
                        notices.show(t("{0} removed", item.name), t("Undo")) {
                            if (ls !in form.lines) form.lines.add(at.coerceAtMost(form.lines.size), ls)
                        }
                    }
                },
                past = past, partyName = form.partyObj?.name,
            )
        }
    }
}

/**
 * A large search field at the top of the items (A5): a tap opens the item list to search, the barcode button inside
 * it opens the camera.
 */
@Composable
private fun ItemsHeader(scan: () -> Unit, onPickItems: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(Corners.Card).background(CardGray)
            .border(1.dp, Hairline, Corners.Card)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onPickItems)
            .padding(start = Space.L),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Search, null, tint = TextMuted)
        Spacer(Modifier.width(Space.M))
        Text(
            t("Add items"),
            Modifier.weight(1f),
            color = TextMuted,
            style = SbType.Body,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = scan, modifier = Modifier.padding(end = Space.Xs)) {
            Icon(Icons.Default.QrCodeScanner, t("Scan barcode"), tint = Brand)
        }
    }
}

/** "Most used": one tap adds a line of 1. */
private fun LazyListScope.quickItems(form: BillForm, vm: EntryEditViewModel, stock: Map<String, Double>) {
    val quick = vm.quickItems(form.storeId, form.type)
    if (quick.isEmpty()) return
    item {
        Text(
            t("Most used"),
            color = TextMuted,
            style = SbType.BodySmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = Space.Xs),
        )
    }
    items(quick, key = { "q" + it.id }) { i ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(Corners.Small)
                .background(CardGray)
                .clickable { form.addOne(i) }
                .padding(horizontal = Space.M, vertical = Space.S),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(i.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    t("Stock {0}", "${(stock[i.id] ?: 0.0).q()} ${i.unit}") +
                        " • ${money(defaultPrice(vm.shop, i, form.type, form.partyObj))}",
                    style = SbType.Caption,
                    color = TextMuted,
                )
            }
            Icon(Icons.Default.AddCircleOutline, t("Add"), tint = Brand)
        }
    }
}

/** Taxes, discount and charges, points, round-off, the grand total, profit, transport and what was paid. */
@Composable
private fun BillTotalsCard(form: BillForm, draft: Entry, vm: EntryEditViewModel) {
    val type = form.type
    val currency = vm.shop.settings.currency
    InfoCard(Modifier.fillMaxWidth()) {
        TaxRows(form, draft)
        Spacer(Modifier.height(Space.Xs))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            Field(form.discount, {
                form.discount = it
                form.discountTyped = true
            }, t("Discount"), Modifier.weight(1f), number = true, prefix = currency)
            Field(
                form.charges, { form.charges = it }, t("Extra charges"), Modifier.weight(1f), number = true,
                prefix = currency,
            )
        }
        if (form.pointsAvail > 0 || form.pointsUsed > 0) {
            PointsField(form.pointsTxt, { form.pointsTxt = it }, form.pointsAvail, form.pointsWorth)
        }
        if (form.showAtSource) TcsField(form, draft, currency)
        RoundOffRow(draft.roundOff)
        Spacer(Modifier.height(Space.Xs))
        Row {
            Text(t("Grand Total"), Modifier.weight(1f), fontWeight = FontWeight.Bold)
            Text(money(draft.billTotal.rupees()), fontWeight = FontWeight.Bold)
        }
        if (vm.canSeeCost && type in PROFIT_TYPES && draft.lines.isNotEmpty()) {
            BillProfitRow(vm.shop.billProfit(draft.lines, draft.discount.rupees()))
        }
        if (form.showAtSource) TdsField(form, draft, vm.shop, currency)
        if (type == EntryType.SALE || type == EntryType.DELIVERY_CHALLAN) BillTransport(form, draft)
        if (type.tracksPayment) BillPaid(form, draft, currency)
    }
}

/** Taxable amount, reverse charge (purchases with GST) and the GST split. */
@Composable
private fun TaxRows(form: BillForm, draft: Entry) {
    Row {
        Text(t("Amount before GST"), Modifier.weight(1f))
        Text(money(draft.subtotal.rupees()))
    }
    if (form.type == EntryType.PURCHASE && draft.tax + draft.cess > Paise.ZERO) {
        CheckRow(
            form.reverseCharge,
            { form.reverseCharge = it },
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
}

/** Vehicle, distance, transporter and LR number: always shown when the sale needs an e-way bill. */
@Composable
private fun BillTransport(form: BillForm, draft: Entry) {
    val d = TransportDraft(form.vehicleNo, form.distance, form.transporter, form.lrNo)
    val eway = form.type == EntryType.SALE && draft.billTotal >= Paise(5000000L)
    Spacer(Modifier.height(Space.Xs))
    if (eway || form.showTransport || !d.isEmpty) {
        TransportFields(d, {
            form.vehicleNo = it.vehicleNo
            form.distance = it.distance
            form.transporter = it.transporter
            form.lrNo = it.lrNo
        }, eway)
    } else {
        TextButton(onClick = { form.showTransport = true }) { Text(t("Add transport details ›")) }
    }
}

@Composable
private fun BillPaid(form: BillForm, draft: Entry, currency: String) {
    PaymentFields(
        paid = form.paid,
        onPaid = {
            form.paid = it
            form.paidTouched = true
        },
        label = t(
            when (form.type) {
                EntryType.SALES_RETURN -> "Refunded now"
                EntryType.PURCHASE_RETURN -> "Refund received now"
                else -> if (form.type.partySign > 0) "Received now" else "Paid now"
            },
        ),
        currency = currency,
        // What the party pays: the bill less any TDS they keep back, as the amount is filled in (F6).
        billTotal = draft.billTotal - draft.tdsAmount,
        due = draft.due,
        hasParty = form.party != null,
        account = form.account,
        onAccount = { form.account = it },
        mode = form.mode,
        onMode = { form.mode = it },
        isCashAccount = form.isCashAccount,
        showAccountPicker = form.type != EntryType.SALE || form.isEditing,
        // What a return doesn't pay back now comes off the party's balance instead.
        dueLabel = when {
            form.type != EntryType.SALES_RETURN && form.type != EntryType.PURCHASE_RETURN -> "Balance due: {0}"
            form.party == null -> "Not refunded: {0}"
            form.type == EntryType.SALES_RETURN -> "Not refunded: {0}, taken off what the customer owes"
            else -> "Not refunded: {0}, taken off what you owe the supplier"
        },
    )
}

/** The owner's own bill fields, the remark and the photos kept with the bill ([attachId] names them). */
private fun LazyListScope.billExtras(form: BillForm, settings: Settings, attachId: String) {
    val defs = settings.fieldsOf(FieldKind.BILL)
    if (defs.isNotEmpty()) {
        item {
            InfoCard(Modifier.fillMaxWidth()) {
                CustomFieldInputs(defs, form.billFields) { form.billFields = it }
            }
        }
    }
    if (settings.showRemark) {
        item {
            Field(form.remark, { form.remark = it }, t("Remark / note (optional)"), singleLine = false)
        }
    }
    item {
        InfoCard(Modifier.fillMaxWidth()) {
            AttachmentPicker(attachId, form.photos) { form.photos = it }
        }
    }
    item { Spacer(Modifier.height(Space.Xxl)) }
}

/** The party list, the item picker, the calendar or the store list, whichever [pick] says is open. */
@Composable
private fun BillPickers(
    pick: BillPick,
    form: BillForm,
    vm: EntryEditViewModel,
    nav: NavController,
    stock: Map<String, Double>,
    onClose: () -> Unit,
) {
    when (pick) {
        BillPick.NONE -> Unit

        BillPick.DATE -> DatePick(form.date, onClose, restrictPast = !vm.shop.settings.allowBackDate) { form.date = it }

        BillPick.PARTY -> BillPartyPicker(form, vm.shop, nav, onClose)

        BillPick.STORE -> PickerDialog(
            t("Transfer to store"),
            vm.shop.stores.filter { it.id != form.storeId },
            { it.name },
            onDismiss = onClose,
        ) { form.toStore = it.id }

        BillPick.ITEMS -> ItemPickerDialog(
            type = form.type,
            storeId = form.storeId,
            stock = stock,
            party = form.partyObj,
            already = form.lines.map { it.itemId }.toSet(),
            onDismiss = onClose,
            onAddItem = {
                onClose()
                nav.navigate(Routes.itemEdit())
            },
        ) { picked -> form.addPicked(picked) }
    }
}

/** A party just added from the bill's party list ([Routes.ADDED_PARTY]) is chosen on the bill. */
@Composable
private fun PickAddedParty(form: BillForm) {
    val handle = (LocalViewModelStoreOwner.current as? NavBackStackEntry)?.savedStateHandle ?: return
    LaunchedEffect(handle) {
        handle.getStateFlow(Routes.ADDED_PARTY, "").collect { id ->
            if (id.isNotEmpty()) {
                form.party = id
                handle[Routes.ADDED_PARTY] = ""
            }
        }
    }
}

/** Customers first on sale-side bills, suppliers first otherwise; a sale can be a walk-in sale. */
@Composable
private fun BillPartyPicker(form: BillForm, shop: ShopQueries, nav: NavController, onClose: () -> Unit) {
    val type = form.type
    val preferred = if (type.priceKind == PriceKind.SALE) PartyType.CUSTOMER else PartyType.SUPPLIER
    val walkIn = if (type == EntryType.SALE) listOf(Party(id = "", name = t("Walk-in sale"))) else emptyList()
    val parties = remember(shop.dataRevision, preferred) {
        shop.parties.sortedByName { it.name }.sortedBy { it.type != preferred }
    }
    PickerDialog(
        t("Select party"),
        walkIn + parties,
        { it.name },
        { p ->
            if (p.id.isEmpty()) "" else listOf(p.type.label, p.phone).filter { it.isNotBlank() }.joinToString(" • ")
        },
        onDismiss = onClose,
        onAddNew = { nav.navigate(Routes.partyEdit(type = preferred.name)) },
        addLabel = "Add New Party",
    ) { form.party = it.id.ifEmpty { null } }
}

/** The questions before saving: over the credit limit, stock going negative, unusual prices or amounts. */
@Composable
private fun BillSaveDialogs(save: BillSave, form: BillForm, draft: Entry) {
    save.confirmCredit?.let { over ->
        val p = form.partyObj
        SaveAnywayDialog(
            t("Credit limit crossed"),
            t(
                "{0} will owe {1} more than the credit limit of {2}. Save anyway?",
                p?.name ?: "",
                money(over),
                money(p?.creditLimit?.rupees() ?: 0.0),
            ),
            onDismiss = { save.confirmCredit = null },
        ) { save.trySave(save.viewAfterSave, draft, form, creditOk = true) }
    }
    save.confirmNeg?.let { list ->
        SaveAnywayDialog(
            t("Low stock"),
            t("These items are less in stock:\n\n") + list.joinToString("\n") + "\n\n" +
                t("Stock will go negative. Save anyway?"),
            onDismiss = { save.confirmNeg = null },
        ) { save.checkWarnings(save.viewAfterSave, draft) }
    }
    save.confirmWarnings?.let { warnings ->
        SaveAnywayDialog(t("Check this bill"), warnings.joinToString("\n\n"), onDismiss = {
            save.confirmWarnings = null
        }) {
            save.perform(save.viewAfterSave, draft)
        }
    }
}

/** A question with "Save anyway" (closes it, then [onSave]) and Cancel. */
@Composable
private fun SaveAnywayDialog(title: String, message: String, onDismiss: () -> Unit, onSave: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onSave()
            }) { Text(t("Save anyway")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

/** New bill line with default price, GST and (for batch items going out) the earliest-expiring batch. */
internal fun newLine(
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
        Modifier.padding(horizontal = Space.M, vertical = Space.Xs).banner(BrandSoft)
            .padding(start = Space.M, end = Space.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$step/4 · ${t(message)}",
            Modifier.weight(1f),
            color = Brand,
            style = SbType.BodySmall,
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
