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

// The bill screen: what the customer sees, plus print, PDF, share and convert.

@Composable
fun EntryViewScreen(nav: NavController, id: String) {
    val ctx = LocalContext.current
    val e = Db.entry(id) ?: run {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val party = Db.party(e.partyId)
    val s = Db.settings
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            BackBar(e.type.label + " " + e.numberStr, { nav.back() }) {
                if (!e.type.isTransfer &&
                    Session.canEdit(e)
                ) {
                    IconButton(onClick = {
                        nav.navigate(Routes.entryEdit(id = e.id))
                    }) { Icon(Icons.Default.Edit, "Edit") }
                }
                if (Session.canDelete) {
                    IconButton(onClick = {
                        confirmDelete = true
                    }) { Icon(Icons.Default.Delete, "Delete") }
                }
            }
        },
        bottomBar = {
            Column(
                Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (e.type.isOrder &&
                    Session.canCreate(
                        if (e.type ==
                            EntryType.PURCHASE_ORDER
                        ) {
                            EntryType.PURCHASE
                        } else {
                            EntryType.SALE
                        },
                    )
                ) {
                    Button(
                        onClick = {
                            val target = if (e.type == EntryType.PURCHASE_ORDER) EntryType.PURCHASE else EntryType.SALE
                            nav.navigate(Routes.entryEdit(type = target.name, from = e.id))
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = InGreen),
                    ) {
                        Text(
                            when (e.type) {
                                EntryType.PURCHASE_ORDER -> "Convert to Purchase"
                                EntryType.DELIVERY_CHALLAN -> "Make Sale Bill from Challan"
                                else -> "Convert to Sale"
                            },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = {
                        if (Db.settings.printerAddress.isBlank()) {
                            toast(ctx, t("Set up your printer in Settings → Thermal Printer"))
                        } else {
                            toast(ctx, t("Printing…"))
                            ThermalPrinter.send(ctx, ThermalPrinter.receipt(e)) { err ->
                                toast(
                                    ctx,
                                    err ?: "Printed",
                                )
                            }
                        }
                    }, Modifier.weight(1f).height(52.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Default.Print, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            t("Print"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(
                        onClick = { openFile(ctx, "application/pdf") { billPdf(ctx, e) } },
                        Modifier.weight(1f).height(52.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(
                            Icons.Default.PictureAsPdf,
                            null,
                            Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(t("PDF"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        onClick = { shareFile(ctx, "application/pdf", "Share bill") { billPdf(ctx, e) } },
                        Modifier.weight(1f).height(52.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(Icons.Default.Share, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            t("Share"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        containerColor = Surface2,
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(12.dp)) {
            item {
                Column(Modifier.fillMaxWidth().softCard(16).padding(16.dp)) {
                    Text(s.businessName.ifBlank { "My Business" }, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    if (s.address.isNotBlank()) Text(s.address, fontSize = 12.sp, color = TextMuted)
                    if (s.phone.isNotBlank()) Text(s.phone, fontSize = 12.sp, color = TextMuted)
                    if (s.gstin.isNotBlank()) Text("GSTIN: ${s.gstin}", fontSize = 12.sp, color = TextMuted)
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text(
                        t(billTitle(e)),
                        fontWeight = FontWeight.Bold,
                        color = typeColor(e.type),
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Text(t("No: {0}", e.numberStr), Modifier.weight(1f))
                        Text(e.date.dateStr())
                    }
                    Text(t("Store: {0}", Db.store(e.storeId)?.name ?: ""), fontSize = 13.sp, color = TextMuted)
                    e.otherStoreId?.let {
                        Text(
                            (if (e.type == EntryType.TRANSFER_OUT) "Transferred to: " else "Received from: ") +
                                (Db.store(it)?.name ?: ""),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    e.linkId?.let { Db.entry(it) }?.takeIf { !e.type.isTransfer }?.let {
                        Text(
                            t(
                                "Against {0}",
                                "${it.type.label} ${it.numberStr}",
                            ),
                            fontSize = 12.sp,
                            color = TextMuted,
                        )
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
                    if (e.dueDate > 0 && e.due > 0.004) {
                        Text(
                            t("Payment due by {0}", e.dueDate.dateStr()) +
                                if (e.dueDate < System.currentTimeMillis()) "  " + t("(overdue)") else "",
                            fontSize = 13.sp,
                            color = if (e.dueDate < System.currentTimeMillis()) OutRed else TextMuted,
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    if (e.type.noItems) {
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
                            Text(money(e.paid), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        }
                        if (e.type == EntryType.CONTRA) {
                            Row {
                                Text(t("From"), Modifier.weight(1f), color = TextMuted)
                                Text(Db.account(e.accountId)?.name ?: "")
                            }
                            Row {
                                Text(t("To"), Modifier.weight(1f), color = TextMuted)
                                Text(Db.account(e.toAccountId)?.name ?: "")
                            }
                        } else {
                            Row {
                                Text(
                                    t("Account"),
                                    Modifier.weight(1f),
                                    color = TextMuted,
                                )
                                Text(
                                    (Db.account(e.accountId)?.name ?: "") + if (e.mode !=
                                        "Cash"
                                    ) {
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
                            Text(money(e.subtotal))
                        }
                        taxSplit(e).forEach { (k, v) ->
                            Row {
                                Text(k, Modifier.weight(1f), color = TextMuted)
                                Text(money(v))
                            }
                        }
                        if (e.discount >
                            0
                        ) {
                            Row {
                                Text(t("Discount"), Modifier.weight(1f), color = TextMuted)
                                Text(t("- ") + money(e.discount))
                            }
                        }
                        if (e.charges >
                            0
                        ) {
                            Row {
                                Text(t("Extra charges"), Modifier.weight(1f), color = TextMuted)
                                Text(money(e.charges))
                            }
                        }
                        if (kotlin.math.abs(e.roundOff) > 0.004) {
                            Row {
                                Text(
                                    t("Round Off"),
                                    Modifier.weight(1f),
                                    color = TextMuted,
                                )
                                Text((if (e.roundOff > 0) "+ " else "- ") + money(kotlin.math.abs(e.roundOff)))
                            }
                        }
                        Row(Modifier.padding(top = 6.dp)) {
                            Text(
                                t("Grand Total"),
                                Modifier.weight(1f),
                                fontWeight = FontWeight.Bold,
                            )
                            Text(money(e.billTotal), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        }
                        if (e.type.tracksPayment) {
                            Row {
                                Text(
                                    t(if (e.type.partySign > 0) "Received" else "Paid") +
                                        " (${Db.account(e.accountId)?.name ?: e.mode})",
                                    Modifier.weight(1f),
                                    color = TextMuted,
                                )
                                Text(money(e.paid))
                            }
                            Row {
                                Text(
                                    t("Balance due"),
                                    Modifier.weight(1f),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    money(e.due),
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (e.due > 0.004) Amber else Color.Unspecified,
                                )
                            }
                        }
                    }
                    if (e.remark.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(t("Remark: {0}", e.remark), fontSize = 13.sp)
                    }
                    party?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            t("Party balance now: ") + balanceLabel(Db.partyBalance(it)),
                            fontSize = 12.sp,
                            color = TextMuted,
                        )
                    }
                    val payable = if (e.type ==
                        EntryType.SALE
                    ) {
                        e.due
                    } else if (e.type == EntryType.QUOTATION ||
                        e.type == EntryType.SALES_ORDER
                    ) {
                        e.billTotal
                    } else {
                        0.0
                    }
                    if (s.showQrOnBill && payable > 0.004) {
                        upiLink(payable, e.numberStr)?.let { link ->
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
                    Db.bankLines.firstOrNull { it.entryId == e.id }?.let { bl ->
                        Text(
                            "✓ " + t(
                                "Matched with {0} statement ({1})",
                                Db.account(bl.accountId)?.name ?: t("bank"),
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
    if (confirmDelete) {
        ConfirmDialog(
            t("Delete entry?"),
            if (e.type.isTransfer) {
                "This will delete both sides of the stock transfer and update stock in both stores."
            } else {
                "Stock and party balance will be updated. This can't be undone."
            },
            onDismiss = { confirmDelete = false },
        ) { if (Db.deleteEntry(e.id).ok) nav.back() }
    }
}

/** One item on the bill screen: name and line total, then quantity × rate, tax, discount, batch and serials. */
@Composable
private fun BillLineRow(l: EntryLine, onClick: () -> Unit) {
    val details = buildList {
        add("${l.qty.q()} ${l.unit} × ${money(l.price)}")
        if (l.discPct > 0) add(t("Discount") + " ${l.discPct.q()}%")
        if (l.gst > 0) add("GST ${l.gst.q()}% ${money(l.tax)}")
        if (l.cess > 0) add(t("{0}% cess", l.cess.q()) + " ${money(l.cessAmt)}")
        if (l.batch.isNotBlank()) {
            add(t("Batch {0}", l.batch) + if (l.expiry > 0) " · " + t("Exp {0}", l.expiry.dateStr()) else "")
        }
        if (l.serials.isNotBlank()) add("IMEI: " + l.serialList.joinToString(", "))
    }
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(l.name, Modifier.weight(1f), fontWeight = FontWeight.Medium, color = Ink)
            Spacer(Modifier.width(12.dp))
            Text(money(l.amount + l.tax + l.cessAmt), fontWeight = FontWeight.SemiBold, color = Ink)
        }
        Text(details.joinToString("  ·  "), fontSize = 12.sp, color = TextMuted, lineHeight = 17.sp)
    }
}
