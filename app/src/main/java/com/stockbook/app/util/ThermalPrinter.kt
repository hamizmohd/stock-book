package com.stockbook.app.util

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.stockbook.app.container
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.FieldKind
import com.stockbook.app.data.Paise
import com.stockbook.app.data.fieldLines
import com.stockbook.app.data.ledger.ShopQueries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.UUID

/**
 * Prints receipts on Bluetooth ESC/POS thermal printers (58 mm = 32 characters, 80 mm = 48 characters).
 * The printer must first be paired in the phone's Bluetooth settings.
 */
object ThermalPrinter {
    private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    /** Permission needed on Android 12+ to talk to paired Bluetooth devices. */
    val permission: String? = if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_CONNECT else null

    fun hasPermission(ctx: Context): Boolean =
        permission == null || ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED

    data class Device(val name: String, val address: String)

    @SuppressLint("MissingPermission")
    fun paired(ctx: Context): List<Device> {
        if (!hasPermission(ctx)) return emptyList()
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        return runCatching {
            adapter.bondedDevices.map { Device(it.name ?: it.address, it.address) }
        }.getOrDefault(emptyList())
            .sortedByDescending { d ->
                listOf("print", "pos", "rpp", "mtp", "thermal", "bt").any { d.name.contains(it, true) }
            }
    }

    /** Sends bytes on a background thread; [done] is called on the main thread with an error message or null. */
    @SuppressLint("MissingPermission")
    fun send(shop: ShopQueries, ctx: Context, bytes: ByteArray, done: (String?) -> Unit) {
        val s = shop.settings
        if (s.printerAddress.isBlank()) {
            done("Choose a printer in Settings → Thermal Printer")
            return
        }
        if (!hasPermission(ctx)) {
            done("Allow Bluetooth permission for printing")
            return
        }
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            done("Turn on Bluetooth")
            return
        }
        ctx.container.appScope.launch {
            val err = withContext(Dispatchers.IO) {
                runCatching {
                    val device: BluetoothDevice = adapter.getRemoteDevice(s.printerAddress)
                    adapter.cancelDiscovery()
                    device.createRfcommSocketToServiceRecord(SPP).use { socket ->
                        socket.connect()
                        socket.outputStream.write(bytes)
                        socket.outputStream.flush()
                        delay(600) // let the printer finish receiving before closing
                    }
                }.exceptionOrNull()
            }
            done(err?.let { "Printer not reachable. Is it on and paired? (${it.message ?: "error"})" })
        }
    }

    // ---------------- receipt layout ----------------

    /** One bill line: name, the item's own fields on bills, batch, then qty (and free pieces) × rate and amount. */
    private fun printLine(p: Esc, l: com.stockbook.app.data.EntryLine, fields: List<String>?) {
        p.wrap(l.name)
        if (!fields.isNullOrEmpty()) p.wrap("  " + fields.joinToString(", "))
        if (l.batch.isNotBlank()) {
            p.line("  Batch ${l.batch}" + if (l.expiry > 0) " Exp ${l.expiry.dateStr()}" else "")
        }
        p.lr(
            "  ${l.qty.q()} ${l.unit}" + (if (l.free > 0) " +${l.free.q()} free" else "") +
                " x ${amt(l.price)}" + (if (l.discPct > 0) " -${l.discPct.q()}%" else "") +
                (if (l.gst > 0) " +${l.gst.q()}%" else ""),
            // What the line comes to, cess included (shown on its own line below), so the lines add up to the total.
            amt((l.amount + l.tax + l.cessAmt).rupees()),
        )
    }

    /** The owner's own party and bill fields ticked "On bills" (Settings → Custom fields). */
    private fun ownFields(p: Esc, s: com.stockbook.app.data.Settings, party: com.stockbook.app.data.Party?, e: Entry) {
        party?.let { fieldLines(s.fieldsOf(FieldKind.PARTY), it.fields, onBill = true).forEach(p::wrap) }
        fieldLines(s.fieldsOf(FieldKind.BILL), e.fields, onBill = true).forEach(p::wrap)
    }

    private class Esc(val width: Int) {
        val out = ByteArrayOutputStream()
        fun raw(vararg b: Int) = apply { b.forEach { out.write(it) } }
        fun text(s: String) = apply { out.write(clean(s).toByteArray(Charsets.US_ASCII)) }
        fun line(s: String = "") = text(s).raw(0x0A)
        fun center() = raw(0x1B, 0x61, 1)
        fun left() = raw(0x1B, 0x61, 0)
        fun bold(on: Boolean) = raw(0x1B, 0x45, if (on) 1 else 0)
        fun big(on: Boolean) = raw(0x1D, 0x21, if (on) 0x11 else 0)
        fun rule() = line("-".repeat(width))

        /** Left and right text on one line. */
        fun lr(left: String, right: String) = apply {
            // Measure what will really be printed ("₹" becomes "Rs."), and never ask for a negative length:
            // a long account or category name used to crash printing.
            val r = clean(right).take(width)
            val l = clean(left)
            line(
                when {
                    r.isEmpty() -> l.take(width)

                    l.length + r.length + 1 > width -> (
                        l.take((width - r.length - 1).coerceAtLeast(0)) + " " + r
                        ).takeLast(width)

                    else -> l + " ".repeat(width - l.length - r.length) + r
                },
            )
        }
        fun wrap(s: String) {
            clean(s).chunked(width).forEach { line(it) }
        }

        /** A Code 128 barcode with its digits printed under it (ESC/POS GS k). */
        fun barcode(data: String) {
            val d = ("{B" + clean(data)).toByteArray(Charsets.US_ASCII)
            raw(0x1D, 0x68, 60) // height in dots
            raw(0x1D, 0x77, 2) // bar width
            raw(0x1D, 0x48, 2) // digits below the bars
            raw(0x1D, 0x6B, 73, d.size)
            out.write(d)
            line()
        }

        fun qr(data: String) {
            val d = data.toByteArray(Charsets.US_ASCII)
            val len = d.size + 3
            raw(0x1D, 0x28, 0x6B, 4, 0, 0x31, 0x41, 0x32, 0) // model 2
            raw(0x1D, 0x28, 0x6B, 3, 0, 0x31, 0x43, 6) // module size
            raw(0x1D, 0x28, 0x6B, 3, 0, 0x31, 0x45, 0x31) // error correction M
            raw(0x1D, 0x28, 0x6B, len % 256, len / 256, 0x31, 0x50, 0x30)
            out.write(d)
            raw(0x1D, 0x28, 0x6B, 3, 0, 0x31, 0x51, 0x30) // print
        }
        private fun clean(s: String) = s.replace("₹", "Rs.").replace("→", "->").replace("•", "-").replace("·", "-")
            .map { if (it.code in 32..126 || it == '\n') it else '?' }.joinToString("")
    }

    private fun amt(v: Double) = String.format(Locale.US, "%.2f", v)

    fun receipt(shop: ShopQueries, e: Entry): ByteArray = inEnglish { receiptInEnglish(shop, e) }

    private fun receiptInEnglish(shop: ShopQueries, e: Entry): ByteArray {
        val s = shop.settings
        val w = s.printerChars.coerceIn(24, 64)
        val p = Esc(w)
        val party = shop.party(e.partyId)
        p.raw(0x1B, 0x40) // init
        val name = s.businessName.ifBlank { "My Business" }.take(w / 2)
        p.center().bold(true).big(true).line(name).big(false).bold(false)
        if (s.address.isNotBlank()) p.wrap(s.address)
        if (s.phone.isNotBlank()) p.line("Ph: ${s.phone}")
        if (s.gstin.isNotBlank()) p.line("GSTIN: ${s.gstin}")
        p.bold(true).line(billTitle(shop, e)).bold(false)
        p.left().rule()
        p.lr("No: ${e.numberStr}", e.date.dateStr())
        party?.let {
            p.line("To: ${it.name}")
            if (it.phone.isNotBlank()) p.line("Ph: ${it.phone}")
        }
        ownFields(p, s, party, e)
        p.rule()
        when {
            e.type.isOldDue -> oldBill(p, shop, e, party)
            e.type.noItems -> voucher(p, shop, e)
            else -> items(p, shop, e)
        }
        if (e.remark.isNotBlank()) {
            p.rule()
            p.wrap("Note: ${e.remark}")
        }
        val payable = if (e.type == EntryType.SALE) e.due.rupees() else 0.0
        val link = if (s.showQrOnBill && payable > 0.004) upiLink(shop, payable, e.numberStr) else null
        if (link != null) {
            p.center().line().line("Scan to pay Rs.${amt(payable)}")
            p.qr(link)
            p.line().left()
        }
        p.center().line().line(s.billFooter.ifBlank { "Thank you!" }).left()
        p.line().line().line()
        p.raw(0x1D, 0x56, 66, 0) // cut (ignored by printers without a cutter)
        return p.out.toByteArray()
    }

    /** An old unpaid bill (F3): what it was and what is still due. */
    private fun oldBill(p: Esc, shop: ShopQueries, e: Entry, party: com.stockbook.app.data.Party?) {
        p.bold(true).lr("Original unpaid", amt(e.oldDueAmount.rupees())).bold(false)
        val stillDue = party?.let { person ->
            shop.outstandingBills(person).firstOrNull { it.first.id == e.id }?.second
        } ?: 0.0
        p.lr("Still due", amt(stillDue))
        p.wrap("Historical bill record; no new sale, tax, stock or cash.")
    }

    /** A payment, expense, income or cash/bank transfer: the amount and the account(s). */
    private fun voucher(p: Esc, shop: ShopQueries, e: Entry) {
        if (e.category.isNotBlank()) p.lr("Category", e.category)
        if (e.type == EntryType.CONTRA) {
            p.lr("From", shop.account(e.accountId)?.name ?: "")
            p.lr("To", shop.account(e.toAccountId)?.name ?: "")
        } else {
            p.lr("Mode", shop.account(e.accountId)?.name ?: e.mode)
        }
        p.bold(true).lr("Amount", amt(e.paid.rupees())).bold(false)
    }

    /** The items, the totals and, on bills that take payment, what is paid and still due. */
    private fun items(p: Esc, shop: ShopQueries, e: Entry) {
        p.lr("Item", "Amount")
        p.rule()
        val itemFieldDefs = shop.settings.fieldsOf(FieldKind.ITEM)
        e.lines.forEach { l ->
            printLine(p, l, shop.item(l.itemId)?.let { fieldLines(itemFieldDefs, it.fields, true) })
        }
        p.rule()
        p.lr("Items: ${e.lines.size}  Qty: ${e.totalQty.q()}", "")
        p.lr("Taxable", amt(e.subtotal.rupees()))
        taxSplit(e).forEach { (k, v) -> p.lr(k, amt(v)) }
        if (e.discount > Paise.ZERO) p.lr("Discount", "-" + amt(e.discount.rupees()))
        if (e.charges > Paise.ZERO) p.lr("Charges", amt(e.charges.rupees()))
        if (e.tcsAmount > Paise.ZERO) p.lr("TCS", amt(e.tcsAmount.rupees()))
        if (kotlin.math.abs(e.roundOff.rupees()) > 0.004) p.lr("Round Off", amt(e.roundOff.rupees()))
        p.bold(true).big(true).center().line("TOTAL Rs.${amt(e.billTotal.rupees())}").big(false).bold(false).left()
        if (e.type.tracksPayment) {
            p.lr("Paid", amt(e.paid.rupees()))
            if (e.tdsAmount > Paise.ZERO) p.lr("TDS deducted", amt(e.tdsAmount.rupees()))
            if (e.due > Paise.of(0.004)) p.bold(true).lr("Balance due", amt(e.due.rupees())).bold(false)
        }
    }

    /**
     * Item labels on the receipt printer (backlog 11): for each label the shop name (if chosen), the item's name,
     * its barcode (not on price tags) and the price, with a cut line between labels.
     */
    fun labels(shop: ShopQueries, items: List<Pair<com.stockbook.app.data.Item, Int>>, o: Labels.Options): ByteArray =
        inEnglish {
            val p = Esc(shop.settings.printerChars.coerceIn(24, 64))
            p.raw(0x1B, 0x40)
            Labels.sequence(items).forEach { i ->
                p.center()
                if (o.shopName.isNotBlank()) p.line(o.shopName.take(p.width))
                p.bold(true).wrap(i.name)
                p.bold(false)
                if (o.layout.tag) {
                    val sell = i.salePrice.takeIf { it > 0 } ?: i.mrp
                    if (sell > 0) p.big(true).line(money(sell)).big(false)
                } else {
                    if (i.barcode.isNotBlank()) p.barcode(i.barcode)
                    if (o.showPrice) Labels.priceText(i, o).takeIf { it.isNotEmpty() }?.let(p::line)
                }
                p.left().line("-".repeat(p.width))
            }
            p.line().line()
            p.out.toByteArray()
        }

    fun test(shop: ShopQueries): ByteArray {
        val p = Esc(shop.settings.printerChars.coerceIn(24, 64))
        p.raw(0x1B, 0x40).center().bold(true).line("Stock Book").bold(false).line("Printer test OK").rule()
        p.left().lr("Left", "Right").line().line().line()
        return p.out.toByteArray()
    }
}
