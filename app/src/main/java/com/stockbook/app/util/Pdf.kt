package com.stockbook.app.util

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.widget.Toast
import androidx.core.content.FileProvider
import com.stockbook.app.container
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.FieldKind
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PriceKind
import com.stockbook.app.data.Settings
import com.stockbook.app.data.fieldLines
import com.stockbook.app.data.gstHalves
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.sumOfPaise
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// The bill / voucher PDF: its title, lines, totals, tax summary and amounts in words.

fun billTitle(shop: ShopQueries, e: Entry): String = when {
    e.proforma -> "PROFORMA INVOICE"
    e.type != EntryType.SALE -> BILL_TITLES.getValue(e.type)
    e.tax > Paise.ZERO && !shop.settings.composition -> "TAX INVOICE"
    else -> "BILL OF SUPPLY"
}

/** The heading of every kind of bill but a sale (a tax invoice or a bill of supply, by its tax). */
private val BILL_TITLES: Map<EntryType, String> = mapOf(
    EntryType.PURCHASE to "PURCHASE BILL",
    EntryType.SALES_RETURN to "CREDIT NOTE (SALES RETURN)",
    EntryType.PURCHASE_RETURN to "DEBIT NOTE (PURCHASE RETURN)",
    EntryType.STOCK_IN to "STOCK RECEIPT VOUCHER",
    EntryType.STOCK_OUT to "STOCK ISSUE VOUCHER",
    EntryType.TRANSFER_IN to "STOCK TRANSFER - IN",
    EntryType.TRANSFER_OUT to "STOCK TRANSFER - OUT",
    EntryType.SALES_ORDER to "SALES ORDER",
    EntryType.PURCHASE_ORDER to "PURCHASE ORDER",
    EntryType.QUOTATION to "QUOTATION / ESTIMATE",
    EntryType.DELIVERY_CHALLAN to "DELIVERY CHALLAN",
    EntryType.CHALLAN_BILLED to "DELIVERY CHALLAN",
    EntryType.PAYMENT_IN to "PAYMENT RECEIPT",
    EntryType.PAYMENT_OUT to "PAYMENT VOUCHER",
    EntryType.EXPENSE to "EXPENSE VOUCHER",
    EntryType.INCOME to "INCOME RECEIPT",
    EntryType.CONTRA to "CONTRA VOUCHER (CASH / BANK TRANSFER)",
    EntryType.OLD_RECEIVABLE to "OLD UNPAID SALE RECORD",
    EntryType.OLD_PAYABLE to "OLD UNPAID PURCHASE RECORD",
)

/** Tax split lines for a bill: IGST for inter-state, else CGST + SGST. */
fun taxSplit(e: Entry): List<Pair<String, Double>> = (
    if (e.tax <= Paise.ZERO) {
        emptyList()
    } else if (e.igst) {
        listOf("IGST" to e.tax.rupees())
    } else {
        com.stockbook.app.data.gstHalves(e.tax.rupees()).let { (c, s) -> listOf("CGST" to c, "SGST" to s) }
    }
    ) +
    (if (e.cess > Paise.of(0.004)) listOf("Cess" to e.cess.rupees()) else emptyList())

/**
 * A rate for the bill: two decimals like every other amount on it ("525.50", not "525.5"). A GST-inclusive price
 * worked back (84.7458) is rounded too, as bills do: the line's amount is still the exact one.
 */
fun rate(v: Double): String =
    java.math.BigDecimal.valueOf(v).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()

/** Builds the bill / voucher PDF for an entry (in English, whatever language the screens are in). */
fun billPdf(shop: ShopQueries, ctx: Context, e: Entry): File = inEnglish { billPdfInEnglish(shop, ctx, e) }

private fun billPdfInEnglish(shop: ShopQueries, ctx: Context, e: Entry): File =
    drawBillCopies(shop, e).finish(ctx, "${e.numberStr}_${fileStamp()}.pdf")

/** The bill drawn in each of its copies, each starting on its own page; not yet written to a file. */
internal fun drawBillCopies(shop: ShopQueries, e: Entry): PdfWriter = PdfWriter().also { p ->
    copyLabels(shop.settings, e).forEachIndexed { i, label ->
        if (i > 0) p.pageBreak()
        drawBill(p, shop, e, label)
    }
}

/** The copies to print: one (no label), or Original / Duplicate / Triplicate for sales and delivery challans. */
internal fun copyLabels(s: Settings, e: Entry): List<String?> {
    val forGoods = e.type == EntryType.SALE || e.type == EntryType.DELIVERY_CHALLAN
    if (!forGoods || s.billCopies <= 1) return listOf(null)
    return listOf("ORIGINAL FOR RECIPIENT", "DUPLICATE FOR TRANSPORTER", "TRIPLICATE FOR SUPPLIER").take(s.billCopies)
}

private fun drawBill(p: PdfWriter, shop: ShopQueries, e: Entry, copyLabel: String?) {
    val party = shop.party(e.partyId)
    billHeading(p, shop, e, copyLabel, party)
    if (party != null) partyBlock(p, shop, e, party)
    // The owner's own bill fields ticked "On bills", e.g. PO number.
    fieldLines(shop.settings.fieldsOf(FieldKind.BILL), e.fields, onBill = true).forEach { p.text(it, 9f) }
    transportBlock(p, e)
    p.space(6f)
    when {
        e.type.isOldDue -> oldBillBlock(p, shop, e, party)

        e.type.noItems -> voucherBlock(p, shop, e, party)

        else -> {
            itemsTable(p, shop, e)
            totalsBlock(p, shop, e)
        }
    }
    if (e.remark.isNotBlank()) {
        p.space(6f)
        p.text("Remark: ${e.remark}", 9f)
    }
    paymentDetails(p, shop, e)
    termsBlock(p, shop.settings, e)
    signOff(p, shop.settings)
}

/** The shop, the bill's title, number, date, store and place of supply. */
private fun billHeading(p: PdfWriter, shop: ShopQueries, e: Entry, copyLabel: String?, party: Party?) {
    p.businessHeader(shop)
    copyLabel?.let { p.text(it, 8f, bold = true, align = Paint.Align.RIGHT, color = Color.DKGRAY) }
    p.title(billTitle(shop, e))
    if (e.reverseCharge) {
        p.text("Tax payable on reverse charge: Yes (GST not included in the amount due)", 9f, bold = true)
    }
    if (e.type == EntryType.SALE && shop.settings.composition) {
        p.text(
            "Composition taxable person, not eligible to collect tax on supplies",
            8f,
            align = Paint.Align.CENTER,
            color = Color.DKGRAY,
        )
    }
    p.pair("No: ${e.numberStr}", "Date: ${e.date.dateStr()}", 10f)
    p.pair("Store: ${shop.store(e.storeId)?.name ?: ""}", storeNote(shop, e), 10f)
    if (shop.settings.state.isNotBlank() && e.lines.any { it.gst > 0 }) {
        p.text("Place of supply: ${party?.state?.ifBlank { null } ?: shop.settings.state}", 9f)
    }
}

/** Beside the store: where a transfer went or came from, else the due date of a bill not yet paid in full. */
private fun storeNote(shop: ShopQueries, e: Entry): String {
    val other = e.otherStoreId
    return when {
        other != null -> (if (e.type == EntryType.TRANSFER_OUT) "To: " else "From: ") + (shop.store(other)?.name ?: "")
        e.dueDate > 0 && e.due > Paise.of(0.004) -> "Due date: ${e.dueDate.dateStr()}"
        else -> ""
    }
}

/** Who the bill is for: name, contact, GSTIN, the owner's party fields on bills, and where it is shipped. */
private fun partyBlock(p: PdfWriter, shop: ShopQueries, e: Entry, party: Party) {
    p.space(4f)
    p.text(if (e.type.priceKind == PriceKind.SALE) "Bill To" else "Party", 9f, color = Color.DKGRAY)
    p.text(party.name, 11f, bold = true)
    listOf(
        party.phone,
        party.address,
        party.state,
        party.gstin.takeIf { it.isNotBlank() }?.let { "GSTIN: $it" } ?: "",
    )
        .filter { it.isNotBlank() }.forEach { p.text(it, 9f) }
    // The owner's own party fields ticked "On bills" (Settings → Custom fields).
    fieldLines(shop.settings.fieldsOf(FieldKind.PARTY), party.fields, onBill = true).forEach { p.text(it, 9f) }
    if (party.shipAddress.isNotBlank() && e.type.priceKind == PriceKind.SALE) {
        p.space(4f)
        p.text("Ship To", 9f, color = Color.DKGRAY)
        p.text(party.shipAddress, 9f)
    }
}

/** An old unpaid bill (F3): what it was, what is still due on it, and that nothing new was posted. */
private fun oldBillBlock(p: PdfWriter, shop: ShopQueries, e: Entry, party: Party?) {
    p.rule()
    p.pair("Original unpaid amount", money(e.oldDueAmount.rupees()), 12f, bold = true)
    val stillDue = party?.let { person ->
        shop.outstandingBills(person).firstOrNull { it.first.id == e.id }?.second
    } ?: 0.0
    p.pair("Still outstanding", money(stillDue), 11f, bold = true)
    p.text("Historical bill record. No new sale, tax, stock or cash was posted.", 9f)
}

/** A payment, expense, income or cash/bank transfer: the amount and the account it went through. */
private fun voucherBlock(p: PdfWriter, shop: ShopQueries, e: Entry, party: Party?) {
    p.rule()
    when (e.type) {
        EntryType.CONTRA -> {
            p.pair("From", shop.account(e.accountId)?.name ?: "")
            p.pair("To", shop.account(e.toAccountId)?.name ?: "")
            p.pair("Amount", money(e.paid.rupees()), 12f, bold = true)
        }

        else -> {
            if (e.category.isNotBlank()) p.pair("Category", e.category)
            p.pair(
                when (e.type) {
                    EntryType.PAYMENT_IN, EntryType.INCOME -> "Amount Received"
                    else -> "Amount Paid"
                },
                money(e.paid.rupees()),
                12f,
                bold = true,
            )
            p.pair(
                "Paid through",
                (shop.account(e.accountId)?.name ?: "") + if (e.mode != "Cash") " (${e.mode})" else "",
            )
            party?.let { p.pair("Balance after this", balanceLabel(balanceAfter(shop, it, e))) }
        }
    }
}

/**
 * What [party] owed just after [e] (positive: owes the shop). Not the balance today: a receipt printed again weeks
 * later still says what was left after that payment.
 */
internal fun balanceAfter(shop: ShopQueries, party: Party, e: Entry): Double =
    Paise.of(shop.balanceBefore(party, e)).plus(e.partyDelta).rupees()

/** The table of items: a column only when some line uses it (MRP, discount, GST, cess). */
private fun itemsTable(p: PdfWriter, shop: ShopQueries, e: Entry) {
    val cols = itemColumns(shop, e)
    val weights = cols.map { it.weight }
    p.row(cols.map { it.head }, weights, rightFrom = 2, bold = true, shade = true)
    e.lines.forEachIndexed { i, l ->
        p.row(cols.map { it.cell(i, l) }, weights, rightFrom = 2)
        if (l.serials.isNotBlank()) {
            p.text("     Serial / IMEI: " + l.serialList.joinToString(", "), 8f, color = Color.DKGRAY)
        }
    }
}

/** One column of a bill's item table: its heading, its share of the width, and what each line shows in it. */
private class BillColumn(val head: String, val weight: Float, val cell: (index: Int, line: EntryLine) -> String)

/** The item table's columns: MRP, discount, GST and cess only when the bill uses them. */
private fun itemColumns(shop: ShopQueries, e: Entry): List<BillColumn> {
    val mrp = mrpColumn(shop, e)
    val showTax = e.lines.any { it.gst > 0 }
    val itemFieldDefs = shop.settings.fieldsOf(FieldKind.ITEM)
    fun paise(v: Double) = "%.2f".format(java.util.Locale.US, v)
    return listOfNotNull(
        BillColumn("#", 0.4f) { i, _ -> "${i + 1}" },
        BillColumn("Item", if (mrp != null) 2.6f else 3.2f) { _, l -> l.name + lineDetails(shop, l, itemFieldDefs) },
        mrp?.let { m -> BillColumn("MRP", 0.9f) { i, _ -> m[i] } },
        BillColumn("Qty", 1.1f) { _, l -> "${l.qty.q()} ${l.unit}" + if (l.free > 0) " + ${l.free.q()} free" else "" },
        BillColumn("Rate", 1.1f) { _, l -> rate(l.price) },
        BillColumn("Disc%", 0.7f) { _, l -> if (l.discPct > 0) l.discPct.q() else "" }
            .takeIf { e.lines.any { it.discPct > 0 } },
        BillColumn("GST%", 0.7f) { _, l -> l.gst.q() }.takeIf { showTax },
        BillColumn("Tax", 1.0f) { _, l -> paise(l.tax.rupees()) }.takeIf { showTax },
        BillColumn("Cess", 0.9f) { _, l -> if (l.cess > 0) paise(l.cessAmt.rupees()) else "" }
            .takeIf { e.lines.any { it.cess > 0 } },
        BillColumn("Amount", 1.4f) { _, l -> paise(l.amount.rupees() + l.tax.rupees() + l.cessAmt.rupees()) },
    )
}

/** After a line's name: its HSN code, batch and expiry, and the owner's item fields ticked "On bills". */
private fun lineDetails(
    shop: ShopQueries,
    l: EntryLine,
    itemFieldDefs: List<com.stockbook.app.data.CustomField>,
): String {
    val expiry = if (l.expiry > 0) " Exp " + l.expiry.dateStr() else ""
    val itemFields = shop.item(l.itemId)?.let { fieldLines(itemFieldDefs, it.fields, onBill = true) }.orEmpty()
    return (shop.lineHsn(l).takeIf { it.isNotBlank() }?.let { " (HSN $it)" } ?: "") +
        (if (l.batch.isNotBlank()) " [Batch ${l.batch}$expiry]" else "") +
        (if (itemFields.isNotEmpty()) " · " + itemFields.joinToString(", ") else "")
}

/** The tax summary, the totals, the amount in words and, on bills that take payment, what is paid and due. */
private fun totalsBlock(p: PdfWriter, shop: ShopQueries, e: Entry) {
    taxSummary(p, shop, e)
    p.space(6f)
    p.pair("Total Quantity", e.totalQty.q())
    p.pair("Taxable Amount", money(e.subtotal.rupees()))
    taxSplit(e).forEach { (k, v) -> p.pair(k, money(v)) }
    if (e.discount > Paise.ZERO) p.pair("Discount", "- " + money(e.discount.rupees()))
    if (e.charges > Paise.ZERO) p.pair("Extra Charges", money(e.charges.rupees()))
    if (e.pointsUsed > 0) p.pair("Loyalty points used", e.pointsUsed.q())
    if (e.tcsAmount > Paise.ZERO) p.pair("TCS", money(e.tcsAmount.rupees()))
    if (kotlin.math.abs(e.roundOff.rupees()) > 0.004) {
        p.pair(
            "Round Off",
            (if (e.roundOff > Paise.ZERO) "+ " else "- ") + money(kotlin.math.abs(e.roundOff.rupees())),
        )
    }
    p.rule()
    p.grandTotal("Grand Total", money(e.billTotal.rupees()))
    p.text("In words: ${amountInWords(e.billTotal.rupees())}", 9f)
    if (e.type.tracksPayment) {
        p.pair(
            "${if (e.type.partySign > 0) "Received" else "Paid"} (${shop.account(e.accountId)?.name ?: e.mode})",
            money(e.paid.rupees()),
        )
        if (e.tdsAmount > Paise.ZERO) p.pair("TDS deducted", money(e.tdsAmount.rupees()))
        dueLines(p, shop, e)
    }
}

/**
 * What is due on the bill as made, then what happened since: a copy shared later must not ask for money already
 * paid. With a party, its balance before the bill and with it (and today's, once that differs).
 */
private fun dueLines(p: PdfWriter, shop: ShopQueries, e: Entry) {
    val later = shop.paidLater(e)
    p.pair("Balance Due", money(e.due.rupees()), 10f, bold = later <= 0.004)
    if (later > 0.004) {
        p.pair("Paid Later", money(later))
        p.pair("Still Due", money(e.due.rupees() - later), 10f, bold = true)
    }
    shop.billBalance(e)?.let { b ->
        p.pair("Previous Balance", dueText(b.before, english = true))
        if (b.changed) {
            p.pair("Total Due on ${e.date.dateStr()}", dueText(b.total, english = true))
            p.pair("Balance Now", dueText(b.now, english = true), 11f, bold = true)
        } else {
            p.pair("Total Due", dueText(b.total, english = true), 11f, bold = true)
        }
    }
}

/** On sales, quotations and orders: the shop's bank details, UPI and a QR code to pay what is due. */
private fun paymentDetails(p: PdfWriter, shop: ShopQueries, e: Entry) {
    val s = shop.settings
    if (e.type == EntryType.SALE || e.type == EntryType.QUOTATION || e.type == EntryType.SALES_ORDER) {
        if (s.bankDetails.isNotBlank() || s.upi.isNotBlank()) {
            p.space(8f)
            p.text("Payment Details", 9f, bold = true)
            s.bankDetails.lines().filter { it.isNotBlank() }.forEach { p.text(it, 9f) }
            if (s.upi.isNotBlank()) p.text("UPI: ${s.upi}", 9f)
        }
        val payable = if (e.type == EntryType.SALE) e.due else e.billTotal
        if (s.showQrOnBill && payable > Paise.of(0.004)) {
            upiLink(shop, payable.rupees(), e.numberStr)?.let { link ->
                p.image(qrBitmap(link, 360), 90f, "Scan to pay ${money(payable.rupees())}")
            }
        }
    }
}

/** The bill's footer, "For" the shop, and the signature (drawn in the app, or a space to sign). */
private fun signOff(p: PdfWriter, s: Settings) {
    val signature = runCatching { Photos.load(SIGNATURE, 400) }.getOrNull()
    // All on one page: "Authorised Signatory" never ends up alone at the top of the next page. The gap above
    // goes first when that keeps the block on this page.
    val block = (if (s.billFooter.isNotBlank()) 15f else 0f) + 15f + (if (signature != null) 50f else 18f) + 14f
    if (p.fits(16f + block)) p.space(16f) else p.ensure(block)
    if (s.billFooter.isNotBlank()) p.text(s.billFooter, 9f, align = Paint.Align.CENTER, color = Color.DKGRAY)
    p.text("For ${s.businessName.ifBlank { "My Business" }}", 9f, align = Paint.Align.RIGHT)
    signature?.let { sig ->
        p.ensure(50f)
        p.imageBox(sig, 120f, 40f, left = false)
        p.space(42f)
    } ?: p.space(18f)
    p.text("Authorised Signatory", 8f, align = Paint.Align.RIGHT, color = Color.DKGRAY)
}

/** Vehicle, transporter, LR number and distance, when any of them is filled in. */
private fun transportBlock(p: PdfWriter, e: Entry) {
    if (listOf(e.vehicleNo, e.transporter, e.lrNo).all { it.isBlank() } && e.distanceKm <= 0) return
    p.space(4f)
    p.text("Transport", 9f, color = Color.DKGRAY)
    val left = listOfNotNull(
        e.transporter.takeIf { it.isNotBlank() }?.let { "Transporter: $it" },
        e.vehicleNo.takeIf { it.isNotBlank() }?.let { "Vehicle No: $it" },
    )
    val right = listOfNotNull(
        e.lrNo.takeIf { it.isNotBlank() }?.let { "LR No: $it" },
        e.distanceKm.takeIf { it > 0 }?.let { "Distance: $it km" },
    )
    for (i in 0 until maxOf(left.size, right.size)) p.pair(left.getOrElse(i) { "" }, right.getOrElse(i) { "" }, 9f)
}

/** Each line's MRP as printed (blank where the item has none), or null when the column is off or no item has one. */
private fun mrpColumn(shop: ShopQueries, e: Entry): List<String>? {
    if (!shop.settings.showMrpOnBill) return null
    val mrps = e.lines.map { l -> shop.item(l.itemId)?.mrp ?: 0.0 }
    if (mrps.none { it > 0 }) return null
    return mrps.map { if (it > 0) rate(it) else "" }
}

/** One row of the tax summary: lines with the same HSN code and GST rate added up. */
internal class TaxRow(val hsn: String, val gst: Double, val taxable: Paise, val tax: Paise, val cess: Paise)

/** The bill's lines grouped by HSN code and GST rate, for the tax summary (lines without GST left out). */
internal fun taxRows(shop: ShopQueries, e: Entry): List<TaxRow> = e.lines.filter { it.gst > 0 || it.cess > 0 }
    .groupBy { shop.lineHsn(it).trim() to it.gst }
    .map { (k, ls) ->
        TaxRow(k.first, k.second, ls.sumOfPaise { it.amount }, ls.sumOfPaise { it.tax }, ls.sumOfPaise { it.cessAmt })
    }
    .sortedWith(compareBy({ it.gst }, { it.hsn }))

/**
 * The tax summary under the items: taxable value and tax for each HSN code and GST rate, split into CGST + SGST (or
 * IGST for another state), with totals. Shown on bills with GST when turned on in Bill Settings.
 */
private fun taxSummary(p: PdfWriter, shop: ShopQueries, e: Entry) {
    if (!shop.settings.showTaxSummary || e.tax <= Paise.ZERO) return
    val rows = taxRows(shop, e)
    val showCess = rows.any { it.cess > Paise.ZERO }
    val f = { v: Paise -> "%.2f".format(java.util.Locale.US, v.rupees()) }
    fun split(tax: Paise): List<String> = if (e.igst) {
        listOf(f(tax))
    } else {
        gstHalves(tax.rupees()).let { (c, s) ->
            listOf("%.2f".format(java.util.Locale.US, c), "%.2f".format(java.util.Locale.US, s))
        }
    }
    val headers = listOf("HSN/SAC", "Taxable", "GST%") + (if (e.igst) listOf("IGST") else listOf("CGST", "SGST")) +
        (if (showCess) listOf("Cess") else emptyList()) + "Total Tax"
    val weights = listOf(1.4f, 1.3f, 0.7f) + (if (e.igst) listOf(1.2f) else listOf(1.1f, 1.1f)) +
        (if (showCess) listOf(1f) else emptyList()) + 1.2f
    p.space(8f)
    p.text("Tax Summary", 9f, bold = true)
    p.row(headers, weights, rightFrom = 1, bold = true, shade = true)
    rows.forEach { r ->
        p.row(
            listOf(r.hsn.ifBlank { "-" }, f(r.taxable), r.gst.q()) + split(r.tax) +
                (if (showCess) listOf(f(r.cess)) else emptyList()) + f(r.tax + r.cess),
            weights,
            rightFrom = 1,
        )
    }
    val taxable = rows.sumOfPaise { it.taxable }
    val tax = rows.sumOfPaise { it.tax }
    val cess = rows.sumOfPaise { it.cess }
    p.row(
        listOf("Total", f(taxable), "") + split(tax) + (if (showCess) listOf(f(cess)) else emptyList()) + f(tax + cess),
        weights,
        rightFrom = 1,
        bold = true,
    )
}

/** Terms & conditions from Bill Settings, on sale bills, quotations and orders. */
private fun termsBlock(p: PdfWriter, s: Settings, e: Entry) {
    val forSale = e.type == EntryType.SALE || e.type == EntryType.QUOTATION || e.type == EntryType.SALES_ORDER ||
        e.type == EntryType.DELIVERY_CHALLAN
    val lines = s.billTerms.lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (!forSale || lines.isEmpty()) return
    p.space(8f)
    p.text("Terms & Conditions", 9f, bold = true)
    lines.forEachIndexed { i, l -> p.text("${i + 1}. $l", 8.5f) }
}

private val ONES =
    arrayOf(
        "", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten", "Eleven", "Twelve",
        "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen",
    )
private val TENS = arrayOf("", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety")

private fun words(n: Long): String = when {
    n < 20 -> ONES[n.toInt()]
    n < 100 -> (TENS[(n / 10).toInt()] + " " + ONES[(n % 10).toInt()]).trim()
    n < 1000 -> (ONES[(n / 100).toInt()] + " Hundred " + words(n % 100)).trim()
    n < 100000 -> (words(n / 1000) + " Thousand " + words(n % 1000)).trim()
    n < 10000000 -> (words(n / 100000) + " Lakh " + words(n % 100000)).trim()
    else -> (words(n / 10000000) + " Crore " + words(n % 10000000)).trim()
}

/**
 * [name] usable as a file name: a bill number such as "GM/25-26/14" holds "/", which would be read as folders, so
 * characters a file name can't have become "-".
 */
fun safeFileName(name: String): String = name.replace(Regex("""[/\\:*?"<>|]"""), "-")

/** An amount owed on a bill; below zero it is money paid in advance ("Advance ₹200.00"). */
fun dueText(v: Double, english: Boolean = false): String = when {
    v > -0.005 -> money(v)
    english -> "Advance " + money(-v)
    else -> t("Advance {0}", money(-v))
}

/** Indian-style amount in words, e.g. "Rupees One Lakh Twenty Thousand and Fifty Paise Only". */
fun amountInWords(v: Double): String {
    if (!v.isFinite()) return "Rupees Zero Only"
    // A bill can end up below zero (a discount larger than the items left on it): say "Minus", don't crash.
    val r = Math.abs(Math.round(v * 100))
    val rupees = r / 100
    val paise = r % 100
    val main = if (rupees == 0L) "Zero" else words(rupees)
    return (if (v < -0.004) "Minus " else "") + "Rupees $main" + (if (paise > 0) " and ${words(paise)} Paise" else "") +
        " Only"
}

fun balanceLabel(b: Double): String = when {
    b > 0.004 -> t("To Receive") + " " + money(b)
    b < -0.004 -> t("To Pay") + " " + moneyAbs(b)
    else -> t("Settled")
}
