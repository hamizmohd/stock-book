@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The bill screen: what the customer sees, plus print, PDF, share and convert.

private sealed interface EntryDetailLoad {
    data object Missing : EntryDetailLoad

    data class Ready(val ui: EntryUiState) : EntryDetailLoad
}

@Composable
fun EntryViewScreen(nav: NavController, id: String, justSaved: Boolean = false) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel(key = "entry-$id") { EntryViewModel(app.shop, app.entries, app.policy, id) }
    val load = rememberShopWork(vm.shop, vm) { vm.state?.let(EntryDetailLoad::Ready) ?: EntryDetailLoad.Missing }
    val ui = when (load) {
        null -> {
            LoadingPage()
            return
        }

        EntryDetailLoad.Missing -> {
            LaunchedEffect(id) { nav.back() }
            return
        }

        is EntryDetailLoad.Ready -> load.ui
    }
    val e = ui.entry
    var confirmDelete by remember { mutableStateOf(false) }
    var repeatDlg by remember { mutableStateOf(false) }
    // This phone repeats the bill weekly or monthly (Settings.repeats).
    val repeat = RepeatBills.of(app.shop.settings, e.id)

    Scaffold(
        topBar = {
            EntryViewTopBar(
                ui,
                onBack = { nav.back() },
                onRoute = nav::navigate,
                onRepeat = { repeatDlg = true },
                onDelete = { confirmDelete = true },
            )
        },
        bottomBar = { EntryViewBottomBar(ui, vm, nav) },
        containerColor = Surface2,
    ) { pad ->
        Box(Modifier.padding(pad)) {
            // Once per save: turning the phone keeps it from playing again.
            var celebrate by rememberSaveable { mutableStateOf(justSaved) }
            val rise = rememberBillRise(celebrate)
            LazyColumn(
                Modifier.graphicsLayer {
                    translationY = rise.value * size.height
                },
                contentPadding = PaddingValues(Space.M),
            ) {
                item { BillCard(ui, vm, repeat, onRoute = nav::navigate) }
            }
            if (celebrate) SavedTick(Modifier.align(Alignment.Center)) { celebrate = false }
        }
    }
    if (repeatDlg) {
        RepeatDialog(repeat?.monthly, onDismiss = { repeatDlg = false }) { monthly ->
            repeatDlg = false
            RepeatBills.set(app.settings, e, monthly, System.currentTimeMillis())
            toast(ctx, if (monthly == null) t("This bill won't repeat") else t("This bill will repeat"))
        }
    }
    if (confirmDelete) {
        DeleteEntryDialog(e.type.isTransfer, onDismiss = { confirmDelete = false }) {
            if (vm.delete()) {
                nav.back()
                offerUndo(ctx, e)
            }
        }
    }
}

/** Edit, then the rest in a labelled menu, Delete last and in red, away from a quick tap. */
@Composable
private fun EntryViewTopBar(
    ui: EntryUiState,
    onBack: () -> Unit,
    onRoute: (String) -> Unit,
    onRepeat: () -> Unit,
    onDelete: () -> Unit,
) {
    val e = ui.entry
    BackBar(e.kindLabel + " " + e.numberStr, onBack) {
        if (ui.canEdit) {
            IconButton(onClick = { onRoute(Routes.entryEdit(id = e.id)) }) { Icon(Icons.Default.Edit, t("Edit")) }
        }
        if (ui.canCopy || ui.canDelete || ui.returnAs != null) {
            EntryMenu(ui, onRoute = onRoute, onRepeat = onRepeat, onDelete = onDelete)
        }
    }
}

/** The bill as printed: header, items or money details, totals, notes, QR and stamp. */
@Composable
private fun BillCard(ui: EntryUiState, vm: EntryViewModel, repeat: RepeatBill?, onRoute: (String) -> Unit) {
    val e = ui.entry
    Column(Modifier.fillMaxWidth().softCard().padding(Space.L)) {
        BillHeader(ui, billTitle(vm.shop, e)) { onRoute(Routes.partyDetail(it)) }
        HorizontalDivider(Modifier.padding(vertical = Space.S))
        when {
            ui.amountsHidden -> HiddenAmounts(e, vm::accountName) { onRoute(Routes.itemDetail(it)) }

            e.type.isOldDue -> OldDueTotals(e, ui.stillDue)

            e.type.noItems -> MoneyEntryDetails(e, vm::accountName)

            else -> {
                // Each item on two lines (name + amount, then the details) reads well at any screen width.
                e.lines.forEach { l -> BillLineRow(l) { onRoute(Routes.itemDetail(l.itemId)) } }
                HorizontalDivider(Modifier.padding(vertical = Space.S))
                BillTotals(e)
                if (e.type.tracksPayment) BillPayment(ui, vm::accountName)
            }
        }
        BillNotes(ui, repeat)
        BillQr(ui, vm)
        Spacer(Modifier.height(Space.Xs))
        BillStamp(ui)
    }
}

/** After a delete: "Deleted, Undo", which puts the bill back at once (the same as restoring it from the recycle bin). */
private fun offerUndo(ctx: android.content.Context, e: Entry) {
    val app = ctx.container
    val audit = app.shop.audits.lastOrNull { it.action == "delete" && it.entryId == e.id && !it.restored }
    app.notices.show(t("{0} deleted", e.kindLabel + " " + e.numberStr), t("Undo")) {
        if (audit != null && app.audit.restoreDeleted(audit)) toast(ctx, t("Restored"))
    }
}

/** Return items, make a copy, repeat, and delete (last, in red). [onRoute] opens the return or the copy. */
@Composable
private fun EntryMenu(ui: EntryUiState, onRoute: (String) -> Unit, onRepeat: () -> Unit, onDelete: () -> Unit) {
    val e = ui.entry
    MenuButton { close ->
        ui.returnAs?.let { kind ->
            DropdownMenuItem(
                text = { Text(t("Return items")) },
                leadingIcon = { Icon(Icons.Default.AssignmentReturn, null) },
                onClick = {
                    close()
                    onRoute(Routes.entryEdit(type = kind.name, from = e.id))
                },
            )
        }
        if (ui.canCopy) {
            DropdownMenuItem(
                text = { Text(t("Make a copy")) },
                leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                onClick = {
                    close()
                    onRoute(Routes.entryCopy(e.type.name, e.id))
                },
            )
            DropdownMenuItem(
                text = { Text(t("Repeat every week or month")) },
                leadingIcon = { Icon(Icons.Default.Repeat, null) },
                onClick = {
                    close()
                    onRepeat()
                },
            )
        }
        if (ui.canDelete) {
            DropdownMenuItem(
                text = { Text(t("Delete"), color = OutRed) },
                leadingIcon = { Icon(Icons.Default.Delete, null, tint = OutRed) },
                onClick = {
                    close()
                    onDelete()
                },
            )
        }
    }
}

/** Convert (orders, quotations, challans), settle, and print / PDF / share. */
@Composable
private fun EntryViewBottomBar(ui: EntryUiState, vm: EntryViewModel, nav: NavController) {
    val e = ui.entry
    Column(
        Modifier.fillMaxWidth().background(Surface2).navigationBarsPadding().padding(Space.M),
        verticalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        if (ui.convertTo != null) {
            ToneButton(
                onClick = {
                    val target = if (e.type == EntryType.PURCHASE_ORDER) EntryType.PURCHASE else EntryType.SALE
                    nav.navigate(Routes.entryEdit(type = target.name, from = e.id))
                },
                color = InGreen,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text(
                    t(
                        when (e.type) {
                            EntryType.PURCHASE_ORDER -> "Convert to purchase"
                            EntryType.DELIVERY_CHALLAN -> "Make a sale bill from the challan"
                            else -> "Convert to sale"
                        },
                    ),
                )
            }
        }
        SettleRow(ui, vm, nav)
        if (!ui.amountsHidden) BillShareRow(e, vm.shop, ui.printerSet)
    }
}

/** Print on the thermal printer, open the PDF, or share it. */
@Composable
private fun BillShareRow(e: Entry, shop: com.stockbook.app.data.ledger.ShopQueries, printerSet: Boolean) {
    val ctx = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        OutlinedButton(onClick = {
            if (!printerSet) {
                toast(ctx, t("Set up your printer in Settings → Thermal printer"))
            } else {
                toast(ctx, t("Printing…"))
                ThermalPrinter.send(shop, ctx, ThermalPrinter.receipt(shop, e)) { err ->
                    toast(ctx, t(err ?: "Printed"))
                }
            }
        }, Modifier.weight(1f).height(52.dp), contentPadding = PaddingValues(horizontal = Space.S)) {
            Icon(Icons.Default.Print, null, Modifier.size(20.dp))
            Spacer(Modifier.width(Space.Xs))
            Text(t("Print"), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(
            onClick = { openFile(ctx, "application/pdf") { billPdf(shop, ctx, e) } },
            Modifier.weight(1f).height(52.dp),
            contentPadding = PaddingValues(horizontal = Space.S),
        ) {
            Icon(Icons.Default.PictureAsPdf, null, Modifier.size(20.dp))
            Spacer(Modifier.width(Space.Xs))
            Text(t("PDF"), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Button(
            onClick = { shareFile(ctx, "application/pdf", t("Share bill")) { billPdf(shop, ctx, e) } },
            Modifier.weight(1f).height(52.dp),
            contentPadding = PaddingValues(horizontal = Space.S),
        ) {
            Icon(Icons.Default.Share, null, Modifier.size(20.dp))
            Spacer(Modifier.width(Space.Xs))
            Text(t("Share"), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The shop, the bill's title, number, date and store, transfer or linked bill, the party and the due date. */
@Composable
private fun ColumnScope.BillHeader(ui: EntryUiState, title: String, onParty: (String) -> Unit) {
    val e = ui.entry
    val s = ui.settings
    Text(s.businessName.ifBlank { t("My business") }, fontWeight = FontWeight.Bold, style = SbType.Title)
    if (s.address.isNotBlank()) Text(s.address, style = SbType.Caption, color = TextMuted)
    if (s.phone.isNotBlank()) Text(s.phone, style = SbType.Caption, color = TextMuted)
    if (s.gstin.isNotBlank()) Text("GSTIN: ${s.gstin}", style = SbType.Caption, color = TextMuted)
    HorizontalDivider(Modifier.padding(vertical = Space.S))
    Text(
        t(title),
        fontWeight = FontWeight.Bold,
        color = typeColor(e.type),
        modifier = Modifier.align(Alignment.CenterHorizontally),
    )
    Spacer(Modifier.height(Space.S))
    Row {
        Text(t("No: {0}", e.numberStr), Modifier.weight(1f))
        Text(e.date.dateStr())
    }
    Text(t("Store: {0}", ui.storeName), style = SbType.BodySmall, color = TextMuted)
    e.otherStoreId?.let {
        Text(
            t(
                if (e.type == EntryType.TRANSFER_OUT) "Transferred to: {0}" else "Received from: {0}",
                ui.otherStoreName.orEmpty(),
            ),
            style = SbType.BodySmall,
            fontWeight = FontWeight.Medium,
        )
    }
    ui.linked?.let {
        Text(t("Against {0}", "${it.type.label} ${it.numberStr}"), style = SbType.Caption, color = TextMuted)
    }
    ui.party?.let { p -> BillParty(p) { onParty(p.id) } }
    if (e.dueDate > 0 && ui.stillDue > 0.004) {
        val overdue = e.dueDate < startOfDay(System.currentTimeMillis())
        Text(
            t("Payment due by {0}", e.dueDate.dateStr()) + if (overdue) "  " + t("(overdue)") else "",
            style = SbType.BodySmall,
            color = if (overdue) OutRed else TextMuted,
        )
    }
}

/** The party's name (tap to open them), phone and GSTIN. */
@Composable
private fun BillParty(p: Party, onOpen: () -> Unit) {
    Spacer(Modifier.height(Space.S))
    Text(t("Party"), style = SbType.Caption, color = TextMuted)
    Text(p.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(onClick = onOpen))
    if (p.phone.isNotBlank()) Text(p.phone, style = SbType.BodySmall)
    if (p.gstin.isNotBlank()) Text("GSTIN: ${p.gstin}", style = SbType.Caption, color = TextMuted)
}

/** A label on the left and its value on the right. */
@Composable
private fun BillRow(label: String, value: String, strong: Boolean = false, valueColor: Color = Color.Unspecified) {
    Row {
        if (strong) {
            Text(label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text(value, fontWeight = FontWeight.SemiBold, color = valueColor)
        } else {
            Text(label, Modifier.weight(1f), color = TextMuted)
            Text(value, color = valueColor)
        }
    }
}

/** An old unpaid bill: its amount and what is still due on it. */
@Composable
private fun OldDueTotals(e: Entry, stillDue: Double) {
    Row {
        Text(t("Grand Total"), Modifier.weight(1f), fontWeight = FontWeight.Bold)
        Text(money(e.oldDueAmount.rupees()), fontWeight = FontWeight.Bold, style = SbType.Title)
    }
    val dueColor = if (stillDue > 0.004) Amber else Color.Unspecified
    BillRow(t("Balance due"), money(stillDue), strong = true, valueColor = dueColor)
}

/** A payment, expense, income or transfer: category, amount and the account(s). */
@Composable
private fun MoneyEntryDetails(e: Entry, accountName: (String?) -> String?) {
    if (e.category.isNotBlank()) BillRow(t("Category"), t(e.category))
    Row {
        Text(
            when (e.type) {
                EntryType.PAYMENT_IN,
                EntryType.INCOME,
                -> "Amount received"

                EntryType.CONTRA -> "Amount moved"

                else -> "Amount paid"
            },
            Modifier.weight(1f),
        )
        Text(money(e.paid.rupees()), fontWeight = FontWeight.Bold, style = SbType.Title)
    }
    if (e.type == EntryType.CONTRA) {
        BillRow(t("From"), accountName(e.accountId) ?: "")
        BillRow(t("To"), accountName(e.toAccountId) ?: "")
    } else {
        BillRow(t("Account"), (accountName(e.accountId) ?: "") + if (e.mode != "Cash") " · ${e.mode}" else "")
    }
}

/**
 * A purchase-side entry seen by a role that can't see cost: what it was (items and quantities, or the category and
 * account) without any amount, and why.
 */
@Composable
private fun HiddenAmounts(e: Entry, accountName: (String?) -> String?, onItem: (String) -> Unit) {
    when {
        e.type == EntryType.CONTRA -> {
            BillRow(t("From"), accountName(e.accountId) ?: "")
            BillRow(t("To"), accountName(e.toAccountId) ?: "")
        }

        e.type.noItems -> {
            if (e.category.isNotBlank()) BillRow(t("Category"), t(e.category))
            BillRow(t("Account"), accountName(e.accountId) ?: "")
        }

        else -> e.lines.forEach { l -> BillLineRow(l, hidePrice = true) { onItem(l.itemId) } }
    }
    HorizontalDivider(Modifier.padding(vertical = Space.S))
    Text(t("Amounts on this entry are hidden for your role."), style = SbType.BodySmall, color = TextMuted)
}

/** Quantity, taxable amount, each tax, discount, charges, round off and the grand total. */
@Composable
private fun BillTotals(e: Entry) {
    BillRow(t("Total quantity"), e.totalQty.q())
    BillRow(t("Amount before GST"), money(e.subtotal.rupees()))
    taxSplit(e).forEach { (k, v) -> BillRow(k, money(v)) }
    if (e.discount > Paise.ZERO) BillRow(t("Discount"), t("- ") + money(e.discount.rupees()))
    if (e.charges > Paise.ZERO) BillRow(t("Extra charges"), money(e.charges.rupees()))
    if (e.tcsAmount > Paise.ZERO) BillRow(t("TCS"), money(e.tcsAmount.rupees()))
    if (kotlin.math.abs(e.roundOff.rupees()) > 0.004) {
        BillRow(
            t("Round Off"),
            (if (e.roundOff > Paise.ZERO) "+ " else "- ") + money(kotlin.math.abs(e.roundOff.rupees())),
        )
    }
    Row(Modifier.padding(top = Space.Xs)) {
        Text(t("Grand Total"), Modifier.weight(1f), fontWeight = FontWeight.Bold)
        Text(money(e.billTotal.rupees()), fontWeight = FontWeight.Bold, style = SbType.Title)
    }
}

/** What the money paid on a bill of [type] is called: a return's is a refund. */
private fun paidLabel(type: EntryType) = when (type) {
    EntryType.SALES_RETURN -> "Refunded"
    EntryType.PURCHASE_RETURN -> "Refund received"
    else -> if (type.partySign > 0) "Received" else "Paid"
}

/** A return's part not paid back came off the party's balance: it is not money owed on that bill. */
private fun dueLabel(type: EntryType) = when (type) {
    EntryType.SALES_RETURN, EntryType.PURCHASE_RETURN -> "Not refunded (off the balance)"
    else -> "Balance due"
}

/** What was paid and into which account, the balance due, and the party's balance before and after the bill. */
@Composable
private fun BillPayment(ui: EntryUiState, accountName: (String?) -> String?) {
    val e = ui.entry
    BillRow(
        t(paidLabel(e.type)) + " (${accountName(e.accountId) ?: e.mode})",
        money(e.paid.rupees()),
    )
    if (e.tdsAmount > Paise.ZERO) BillRow(t("TDS deducted"), money(e.tdsAmount.rupees()))
    // The bill as it was made, then what happened since: a bill paid later reads "Balance due 700, Paid later 700,
    // Still due 0", never "Balance due 0" under "Received 0".
    val later = ui.paidLater > 0.004
    BillRow(
        t(dueLabel(e.type)),
        money(e.due.rupees()),
        strong = !later,
        valueColor = if (!later && ui.stillDue > 0.004) Amber else Color.Unspecified,
    )
    if (later) {
        BillRow(t("Paid later"), money(ui.paidLater))
        BillRow(
            t("Still due"),
            money(ui.stillDue),
            strong = true,
            valueColor = if (ui.stillDue > 0.004) Amber else Color.Unspecified,
        )
    }
    ui.billBalance?.let { b ->
        // What was owed before this bill and in all with it, so nobody has to add it up. Once anything changed
        // since, the total carries the bill's date (today's balance is under the bill).
        Row(Modifier.padding(top = Space.Xs)) {
            Text(t("Previous balance"), Modifier.weight(1f), color = TextMuted)
            Text(dueText(b.before), color = TextMuted)
        }
        Row {
            Text(
                if (b.changed) t("Total due on {0}", e.date.dateStr()) else t("Total due"),
                Modifier.weight(1f),
                fontWeight = if (b.changed) FontWeight.Normal else FontWeight.Bold,
                color = if (b.changed) TextMuted else Color.Unspecified,
            )
            Text(
                dueText(b.total),
                fontWeight = if (b.changed) FontWeight.Normal else FontWeight.Bold,
                color = if (b.changed) TextMuted else Color.Unspecified,
            )
        }
    }
}

/** The owner's own fields, the remark, the repeat schedule, photos and the party's balance now. */
@Composable
private fun BillNotes(ui: EntryUiState, repeat: RepeatBill?) {
    val e = ui.entry
    fieldLines(ui.settings.fieldsOf(FieldKind.BILL), e.fields).takeIf { it.isNotEmpty() }?.let { lines ->
        Spacer(Modifier.height(Space.S))
        lines.forEach { Text(it, style = SbType.BodySmall) }
    }
    if (e.remark.isNotBlank()) {
        Spacer(Modifier.height(Space.S))
        Text(t("Remark: {0}", e.remark), style = SbType.BodySmall)
    }
    repeat?.let { r ->
        Spacer(Modifier.height(Space.S))
        Text(
            if (r.monthly) {
                t("Repeats every month · next {0}", r.next.dateStr())
            } else {
                t("Repeats every week · next {0}", r.next.dateStr())
            },
            style = SbType.BodySmall,
            color = Brand,
        )
    }
    if (e.attachments.isNotEmpty()) {
        Spacer(Modifier.height(Space.S))
        Thumbnails(e.attachments)
    }
    ui.partyBalance?.let { balance ->
        Spacer(Modifier.height(Space.S))
        Text(
            t("Party balance now: ") + balanceLabel(balance),
            style = SbType.Caption,
            color = TextMuted,
        )
    }
}

/** A UPI QR code for what is to be paid on a sale, quotation or order, when the shop shows one on bills. */
@Composable
private fun BillQr(ui: EntryUiState, vm: EntryViewModel) {
    val e = ui.entry
    val payable = when (e.type) {
        EntryType.SALE -> e.due.rupees()
        EntryType.QUOTATION, EntryType.SALES_ORDER -> e.billTotal.rupees()
        else -> 0.0
    }
    if (!ui.settings.showQrOnBill || payable <= 0.004) return
    upiLink(vm.shop, payable, e.numberStr)?.let { link ->
        val qr = remember(link) { qrBitmap(link, 400).asImageBitmap() }
        Column(
            Modifier.fillMaxWidth().padding(top = Space.M),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(qr, "UPI QR code", Modifier.size(150.dp))
            Text(
                t("Scan with any UPI app to pay {0}", money(payable)),
                style = SbType.Caption,
                color = TextMuted,
            )
        }
    }
}

/** The bank statement line it was matched with, and when and by whom it was added. */
@Composable
private fun BillStamp(ui: EntryUiState) {
    val e = ui.entry
    ui.bankLine?.let { bl ->
        Text(
            "✓ " + t(
                "Matched with {0} statement ({1})",
                ui.bankAccountName ?: t("bank"),
                bl.date.dateStr(),
            ),
            style = SbType.Caption,
            color = InGreen,
            modifier = Modifier.padding(top = Space.Xs),
        )
    }
    Text(
        t("Added on {0}", e.createdAt.dateTimeStr()) +
            (if (e.createdBy.isNotBlank()) " · ${e.createdBy}" else ""),
        style = SbType.Caption,
        color = TextMuted,
    )
}

/** Asks before deleting; a stock transfer goes from both stores. */
@Composable
private fun DeleteEntryDialog(transfer: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit) {
    ConfirmDialog(
        t("Delete entry?"),
        t(
            if (transfer) {
                "This will delete both sides of the stock transfer and update stock in both stores."
            } else {
                "Stock and party balance will be updated. You can undo it, or bring it back later from the recycle bin."
            },
        ),
        onDismiss = onDismiss,
        onConfirm = onDelete,
    )
}

/** One item on the bill screen: name and line total, then quantity × rate, tax, discount, batch and serials. */
@Composable
private fun BillLineRow(l: EntryLine, hidePrice: Boolean = false, onClick: () -> Unit) {
    val details = buildList {
        add(if (hidePrice) "${l.qty.q()} ${l.unit}" else "${l.qty.q()} ${l.unit} × ${money(l.price)}")
        if (l.free > 0) add(t("{0} free", "${l.free.q()} ${l.unit}"))
        if (l.discPct > 0) add(t("Discount") + " ${l.discPct.q()}%")
        // A tax amount gives the price away (GST ÷ rate × 100), so a role that can't see prices sees the rate only.
        if (l.gst > 0) add("GST ${l.gst.q()}%" + if (hidePrice) "" else " ${money(l.tax.rupees())}")
        if (l.cess > 0) add(t("{0}% cess", l.cess.q()) + if (hidePrice) "" else " ${money(l.cessAmt.rupees())}")
        if (l.batch.isNotBlank()) {
            add(t("Batch {0}", l.batch) + if (l.expiry > 0) " · " + t("Exp {0}", l.expiry.dateStr()) else "")
        }
        if (l.serials.isNotBlank()) add("IMEI: " + l.serialList.joinToString(", "))
    }
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = Space.S)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(l.name, Modifier.weight(1f), fontWeight = FontWeight.Medium, color = Ink)
            Spacer(Modifier.width(Space.M))
            if (!hidePrice) {
                Text(
                    money(l.amount.rupees() + l.tax.rupees() + l.cessAmt.rupees()),
                    fontWeight = FontWeight.SemiBold,
                    color = Ink,
                )
            }
        }
        Text(details.joinToString("  ·  "), style = SbType.Caption, color = TextMuted)
    }
}

/**
 * Repeat a bill every week or month, or stop. [current] is how it repeats now (null: it doesn't). The copies are
 * made when the app is opened on this phone, each a new bill dated its day.
 */
@Composable
private fun RepeatDialog(current: Boolean?, onDismiss: () -> Unit, onPick: (Boolean?) -> Unit) {
    var pick by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Repeat this bill")) },
        text = {
            Column {
                val choices = listOf(false to t("Every week"), true to t("Every month"), null to t("Don't repeat"))
                choices.forEach { (v, label) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { pick = v }.padding(vertical = Space.Xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = pick == v, onClick = { pick = v })
                        Text(label)
                    }
                }
                Text(
                    t("Made on each day when the app opens on this phone. Sales and purchases start unpaid."),
                    style = SbType.Caption,
                    color = TextMuted,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onPick(pick) }) { Text(t("Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

/**
 * An unpaid bill's next step: take (or make) the payment for what is still due, and remind the party on WhatsApp.
 * Nothing shows once the bill is paid.
 */
@Composable
private fun SettleRow(ui: EntryUiState, vm: EntryViewModel, nav: NavController) {
    val ctx = LocalContext.current
    val with = ui.settleWith ?: return
    val party = ui.party ?: return
    if (ui.stillDue <= 0.004) return
    Text(
        t("{0} still due on this bill", money(ui.stillDue)),
        color = OutRed,
        fontWeight = FontWeight.SemiBold,
        style = SbType.BodySmall,
    )
    val upi = vm.upiForDue()
    var showQr by remember { mutableStateOf(false) }
    // Side by side on a narrow phone: a label that doesn't fit wraps to a second line (the button grows) instead of
    // being cut to "Receive pay…".
    val pad = PaddingValues(horizontal = Space.M, vertical = Space.S)
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        ToneButton(
            // Made from this bill: against it, for what is still due on it.
            onClick = { nav.navigate(Routes.entryEdit(type = with.name, party = party.id, from = ui.entry.id)) },
            color = typeColor(with),
            modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp),
            contentPadding = pad,
        ) {
            Icon(Icons.Default.Payments, null, Modifier.size(18.dp))
            Spacer(Modifier.width(Space.Xs))
            Text(
                t(if (with == EntryType.PAYMENT_IN) "Receive payment" else "Pay supplier"),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        if (upi != null) {
            OutlinedButton(
                onClick = { showQr = true },
                Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp),
                contentPadding = pad,
            ) {
                Icon(Icons.Default.QrCode2, null, Modifier.size(18.dp))
                Spacer(Modifier.width(Space.Xs))
                Text(t("Show UPI QR"), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
    if (with == EntryType.PAYMENT_IN && party.phone.isNotBlank()) {
        OutlinedButton(
            onClick = { openWhatsApp(ctx, party.phone, vm.reminderText()) },
            Modifier.fillMaxWidth().height(48.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.Chat, null, Modifier.size(18.dp))
            Spacer(Modifier.width(Space.Xs))
            Text(t("Remind"), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (showQr && upi != null) {
        UpiQrScreen(ui, ui.stillDue, upi, onClose = { showQr = false }) {
            showQr = false
            val r = vm.receiveByUpi()
            toast(ctx, if (r is SaveResult.Ok) t("Payment received by UPI") else (r as SaveResult.Denied).reason)
        }
    }
}
