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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*

// The bill screen: what the customer sees, plus print, PDF, share and convert.

@Composable
fun EntryViewScreen(nav: NavController, id: String) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel(key = "entry-$id") { EntryViewModel(app.shop, app.entries, app.policy, id) }
    val ui = vm.state ?: run {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val e = ui.entry
    val party = ui.party
    val s = ui.settings
    var confirmDelete by remember { mutableStateOf(false) }
    var repeatDlg by remember { mutableStateOf(false) }
    // This phone repeats the bill weekly or monthly (Settings.repeats).
    val repeat = RepeatBills.of(app.shop.settings, e.id)

    Scaffold(
        topBar = {
            BackBar(e.kindLabel + " " + e.numberStr, { nav.back() }) {
                if (ui.canEdit) {
                    IconButton(onClick = {
                        nav.navigate(Routes.entryEdit(id = e.id))
                    }) { Icon(Icons.Default.Edit, t("Edit")) }
                }
                // The rest in a labelled menu, Delete last and in red, away from a quick tap.
                if (ui.canCopy || ui.canDelete || ui.returnAs != null) {
                    MenuButton { close ->
                        ui.returnAs?.let { kind ->
                            DropdownMenuItem(
                                text = { Text(t("Return items")) },
                                leadingIcon = { Icon(Icons.Default.AssignmentReturn, null) },
                                onClick = {
                                    close()
                                    nav.navigate(Routes.entryEdit(type = kind.name, from = e.id))
                                },
                            )
                        }
                        if (ui.canCopy) {
                            DropdownMenuItem(
                                text = { Text(t("Make a copy")) },
                                leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                                onClick = {
                                    close()
                                    nav.navigate(Routes.entryCopy(e.type.name, e.id))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(t("Repeat every week or month")) },
                                leadingIcon = { Icon(Icons.Default.Repeat, null) },
                                onClick = {
                                    close()
                                    repeatDlg = true
                                },
                            )
                        }
                        if (ui.canDelete) {
                            DropdownMenuItem(
                                text = { Text(t("Delete"), color = OutRed) },
                                leadingIcon = { Icon(Icons.Default.Delete, null, tint = OutRed) },
                                onClick = {
                                    close()
                                    confirmDelete = true
                                },
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            Column(
                Modifier.fillMaxWidth().background(Surface2).navigationBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (ui.convertTo != null) {
                    Button(
                        onClick = {
                            val target = if (e.type == EntryType.PURCHASE_ORDER) EntryType.PURCHASE else EntryType.SALE
                            nav.navigate(Routes.entryEdit(type = target.name, from = e.id))
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = InGreen),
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
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = {
                        if (!ui.printerSet) {
                            toast(ctx, t("Set up your printer in Settings → Thermal printer"))
                        } else {
                            toast(ctx, t("Printing…"))
                            ThermalPrinter.send(vm.shop, ctx, ThermalPrinter.receipt(vm.shop, e)) { err ->
                                toast(ctx, t(err ?: "Printed"))
                            }
                        }
                    }, Modifier.weight(1f).height(52.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Default.Print, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(t("Print"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { openFile(ctx, "application/pdf") { billPdf(vm.shop, ctx, e) } },
                        Modifier.weight(1f).height(52.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(Icons.Default.PictureAsPdf, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(t("PDF"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        onClick = { shareFile(ctx, "application/pdf", t("Share bill")) { billPdf(vm.shop, ctx, e) } },
                        Modifier.weight(1f).height(52.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(Icons.Default.Share, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(t("Share"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        containerColor = Surface2,
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(12.dp)) {
            item {
                Column(Modifier.fillMaxWidth().softCard(16).padding(16.dp)) {
                    Text(s.businessName.ifBlank { t("My business") }, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    if (s.address.isNotBlank()) Text(s.address, fontSize = 12.sp, color = TextMuted)
                    if (s.phone.isNotBlank()) Text(s.phone, fontSize = 12.sp, color = TextMuted)
                    if (s.gstin.isNotBlank()) Text("GSTIN: ${s.gstin}", fontSize = 12.sp, color = TextMuted)
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text(
                        t(billTitle(vm.shop, e)),
                        fontWeight = FontWeight.Bold,
                        color = typeColor(e.type),
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Text(t("No: {0}", e.numberStr), Modifier.weight(1f))
                        Text(e.date.dateStr())
                    }
                    Text(t("Store: {0}", ui.storeName), fontSize = 13.sp, color = TextMuted)
                    e.otherStoreId?.let {
                        Text(
                            t(
                                if (e.type == EntryType.TRANSFER_OUT) "Transferred to: {0}" else "Received from: {0}",
                                ui.otherStoreName.orEmpty(),
                            ),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    ui.linked?.let {
                        Text(t("Against {0}", "${it.type.label} ${it.numberStr}"), fontSize = 12.sp, color = TextMuted)
                    }
                    party?.let { p ->
                        Spacer(Modifier.height(8.dp))
                        Text(t("Party"), fontSize = 12.sp, color = TextMuted)
                        Text(
                            p.name,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable {
                                nav.navigate(Routes.partyDetail(p.id))
                            },
                        )
                        if (p.phone.isNotBlank()) Text(p.phone, fontSize = 13.sp)
                        if (p.gstin.isNotBlank()) Text("GSTIN: ${p.gstin}", fontSize = 12.sp, color = TextMuted)
                    }
                    if (e.dueDate > 0 && ui.stillDue > 0.004) {
                        Text(
                            t("Payment due by {0}", e.dueDate.dateStr()) +
                                if (e.dueDate < startOfDay(System.currentTimeMillis())) {
                                    "  " + t("(overdue)")
                                } else {
                                    ""
                                },
                            fontSize = 13.sp,
                            color = if (e.dueDate < startOfDay(System.currentTimeMillis())) OutRed else TextMuted,
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    if (e.type.isOldDue) {
                        Row {
                            Text(t("Grand Total"), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            Text(money(e.oldDueAmount.rupees()), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        }
                        Row {
                            Text(t("Balance due"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Text(
                                money(ui.stillDue),
                                fontWeight = FontWeight.SemiBold,
                                color = if (ui.stillDue > 0.004) Amber else Color.Unspecified,
                            )
                        }
                    } else if (e.type.noItems) {
                        if (e.category.isNotBlank()) {
                            Row {
                                Text(t("Category"), Modifier.weight(1f), color = TextMuted)
                                Text(e.category)
                            }
                        }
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
                            Text(money(e.paid.rupees()), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        }
                        if (e.type == EntryType.CONTRA) {
                            Row {
                                Text(t("From"), Modifier.weight(1f), color = TextMuted)
                                Text(vm.accountName(e.accountId) ?: "")
                            }
                            Row {
                                Text(t("To"), Modifier.weight(1f), color = TextMuted)
                                Text(vm.accountName(e.toAccountId) ?: "")
                            }
                        } else {
                            Row {
                                Text(t("Account"), Modifier.weight(1f), color = TextMuted)
                                Text(
                                    (vm.accountName(e.accountId) ?: "") + if (e.mode != "Cash") {
                                        " · ${e.mode}"
                                    } else {
                                        ""
                                    },
                                )
                            }
                        }
                    } else {
                        // Each item on two lines (name + amount, then the details) reads well at any screen width.
                        e.lines.forEach { l -> BillLineRow(l) { nav.navigate(Routes.itemDetail(l.itemId)) } }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Row {
                            Text(t("Total quantity"), Modifier.weight(1f), color = TextMuted)
                            Text(e.totalQty.q())
                        }
                        Row {
                            Text(t("Taxable amount"), Modifier.weight(1f), color = TextMuted)
                            Text(money(e.subtotal.rupees()))
                        }
                        taxSplit(e).forEach { (k, v) ->
                            Row {
                                Text(k, Modifier.weight(1f), color = TextMuted)
                                Text(money(v))
                            }
                        }
                        if (e.discount > Paise.ZERO) {
                            Row {
                                Text(t("Discount"), Modifier.weight(1f), color = TextMuted)
                                Text(t("- ") + money(e.discount.rupees()))
                            }
                        }
                        if (e.charges > Paise.ZERO) {
                            Row {
                                Text(t("Extra charges"), Modifier.weight(1f), color = TextMuted)
                                Text(money(e.charges.rupees()))
                            }
                        }
                        if (kotlin.math.abs(e.roundOff.rupees()) > 0.004) {
                            Row {
                                Text(t("Round Off"), Modifier.weight(1f), color = TextMuted)
                                Text(
                                    (if (e.roundOff > Paise.ZERO) "+ " else "- ") +
                                        money(kotlin.math.abs(e.roundOff.rupees())),
                                )
                            }
                        }
                        Row(Modifier.padding(top = 6.dp)) {
                            Text(t("Grand Total"), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            Text(money(e.billTotal.rupees()), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        }
                        if (e.type.tracksPayment) {
                            Row {
                                Text(
                                    t(if (e.type.partySign > 0) "Received" else "Paid") +
                                        " (${vm.accountName(e.accountId) ?: e.mode})",
                                    Modifier.weight(1f),
                                    color = TextMuted,
                                )
                                Text(money(e.paid.rupees()))
                            }
                            Row {
                                Text(t("Balance due"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                Text(
                                    money(ui.stillDue),
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (ui.stillDue > 0.004) Amber else Color.Unspecified,
                                )
                            }
                            ui.billBalance?.let { (before, total) ->
                                // What was owed before this bill and in all after it, so nobody has to add it up.
                                Row(Modifier.padding(top = 6.dp)) {
                                    Text(t("Previous balance"), Modifier.weight(1f), color = TextMuted)
                                    Text(dueText(before), color = TextMuted)
                                }
                                Row {
                                    Text(t("Total due"), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                                    Text(dueText(total), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    fieldLines(s.fieldsOf(FieldKind.BILL), e.fields).takeIf { it.isNotEmpty() }?.let { lines ->
                        Spacer(Modifier.height(8.dp))
                        lines.forEach { Text(it, fontSize = 13.sp) }
                    }
                    if (e.remark.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(t("Remark: {0}", e.remark), fontSize = 13.sp)
                    }
                    repeat?.let { r ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (r.monthly) {
                                t("Repeats every month · next {0}", r.next.dateStr())
                            } else {
                                t("Repeats every week · next {0}", r.next.dateStr())
                            },
                            fontSize = 13.sp,
                            color = Brand,
                        )
                    }
                    if (e.attachments.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Thumbnails(e.attachments)
                    }
                    party?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            t("Party balance now: ") + balanceLabel(ui.partyBalance ?: 0.0),
                            fontSize = 12.sp,
                            color = TextMuted,
                        )
                    }
                    val payable = when (e.type) {
                        EntryType.SALE -> e.due.rupees()
                        EntryType.QUOTATION, EntryType.SALES_ORDER -> e.billTotal.rupees()
                        else -> 0.0
                    }
                    if (s.showQrOnBill && payable > 0.004) {
                        upiLink(vm.shop, payable, e.numberStr)?.let { link ->
                            val qr = remember(link) { qrBitmap(link, 400).asImageBitmap() }
                            Column(
                                Modifier.fillMaxWidth().padding(top = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Image(qr, "UPI QR code", Modifier.size(150.dp))
                                Text(
                                    t("Scan with any UPI app to pay {0}", money(payable)),
                                    fontSize = 12.sp,
                                    color = TextMuted,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    ui.bankLine?.let { bl ->
                        Text(
                            "✓ " + t(
                                "Matched with {0} statement ({1})",
                                ui.bankAccountName ?: t("bank"),
                                bl.date.dateStr(),
                            ),
                            fontSize = 12.sp,
                            color = InGreen,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    Text(
                        t("Added on {0}", e.createdAt.dateTimeStr()) +
                            (if (e.createdBy.isNotBlank()) " · ${e.createdBy}" else ""),
                        fontSize = 11.sp,
                        color = TextMuted,
                    )
                }
            }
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
        ConfirmDialog(
            t("Delete entry?"),
            t(
                if (e.type.isTransfer) {
                    "This will delete both sides of the stock transfer and update stock in both stores."
                } else {
                    "Stock and party balance will be updated. You can undo it, or bring it back later from the recycle bin."
                },
            ),
            onDismiss = { confirmDelete = false },
        ) {
            if (vm.delete()) {
                nav.back()
                // Undo puts the bill back at once (the same as restoring it from the recycle bin).
                val audit = app.shop.audits.lastOrNull { it.action == "delete" && it.entryId == e.id && !it.restored }
                app.notices.show(t("{0} deleted", e.kindLabel + " " + e.numberStr), t("Undo")) {
                    if (audit != null && app.audit.restoreDeleted(audit)) toast(ctx, t("Restored"))
                }
            }
        }
    }
}

/** One item on the bill screen: name and line total, then quantity × rate, tax, discount, batch and serials. */
@Composable
private fun BillLineRow(l: EntryLine, onClick: () -> Unit) {
    val details = buildList {
        add("${l.qty.q()} ${l.unit} × ${money(l.price)}")
        if (l.free > 0) add(t("{0} free", "${l.free.q()} ${l.unit}"))
        if (l.discPct > 0) add(t("Discount") + " ${l.discPct.q()}%")
        if (l.gst > 0) add("GST ${l.gst.q()}% ${money(l.tax.rupees())}")
        if (l.cess > 0) add(t("{0}% cess", l.cess.q()) + " ${money(l.cessAmt.rupees())}")
        if (l.batch.isNotBlank()) {
            add(t("Batch {0}", l.batch) + if (l.expiry > 0) " · " + t("Exp {0}", l.expiry.dateStr()) else "")
        }
        if (l.serials.isNotBlank()) add("IMEI: " + l.serialList.joinToString(", "))
    }
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(l.name, Modifier.weight(1f), fontWeight = FontWeight.Medium, color = Ink)
            Spacer(Modifier.width(12.dp))
            Text(
                money(l.amount.rupees() + l.tax.rupees() + l.cessAmt.rupees()),
                fontWeight = FontWeight.SemiBold,
                color = Ink,
            )
        }
        Text(details.joinToString("  ·  "), fontSize = 12.sp, color = TextMuted, lineHeight = 17.sp)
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
                        Modifier.fillMaxWidth().clickable { pick = v }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = pick == v, onClick = { pick = v })
                        Text(label)
                    }
                }
                Text(
                    t("Made on each day when the app opens on this phone. Sales and purchases start unpaid."),
                    fontSize = 12.sp,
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
        fontSize = 14.sp,
    )
    val upi = vm.upiForDue()
    var showQr by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = { nav.navigate(Routes.entryEdit(type = with.name, party = party.id)) },
            Modifier.weight(1f).height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = typeColor(with)),
        ) {
            Icon(Icons.Default.Payments, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                t(if (with == EntryType.PAYMENT_IN) "Receive payment" else "Pay supplier"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (upi != null) {
            OutlinedButton(onClick = { showQr = true }, Modifier.weight(1f).height(48.dp)) {
                Icon(Icons.Default.QrCode2, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(t("Show UPI QR"), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (with == EntryType.PAYMENT_IN && party.phone.isNotBlank()) {
        OutlinedButton(
            onClick = { openWhatsApp(ctx, party.phone, vm.reminderText()) },
            Modifier.fillMaxWidth().height(48.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.Chat, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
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
