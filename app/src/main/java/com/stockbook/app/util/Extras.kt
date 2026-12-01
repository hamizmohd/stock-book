package com.stockbook.app.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.stockbook.app.MainActivity
import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.ItemRepository
import java.io.File
import java.util.Locale

// ---------------- low stock notifications ----------------

private const val CHANNEL = "low_stock"

fun canNotify(ctx: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
    PackageManager.PERMISSION_GRANTED

/**
 * Shows a phone notification for items that crossed into low stock between [before] and now.
 */
fun notifyLowStock(shop: ShopQueries, ctx: Context, before: Map<String, Double>) {
    if (!shop.settings.lowStockAlert || !canNotify(ctx)) return
    val after = shop.stockMap()
    val newlyLow = shop.items.filter { i ->
        val level = if (i.lowStock > 0) i.lowStock else 0.0
        val b = before[i.id] ?: return@filter false
        val a = after[i.id] ?: return@filter false
        b > level && a <= level
    }
    if (newlyLow.isEmpty()) return
    val nm = ctx.getSystemService(NotificationManager::class.java)
    if (nm.getNotificationChannel(CHANNEL) == null) {
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Low stock alerts", NotificationManager.IMPORTANCE_DEFAULT),
        )
    }
    val open = PendingIntent.getActivity(
        ctx,
        0,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val text = newlyLow.joinToString("\n") {
        "${it.name}: ${(after[it.id] ?: 0.0).q()} ${it.unit} left (${shop.store(it.storeId)?.name ?: ""})"
    }
    val n = NotificationCompat.Builder(ctx, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_warning)
        .setContentTitle(
            if (newlyLow.size == 1) {
                t("Low stock: {0}", newlyLow[0].name)
            } else {
                t("{0} items are low in stock", newlyLow.size)
            },
        )
        .setContentText(text.lineSequence().first())
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setContentIntent(open)
        .setAutoCancel(true)
        .build()
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) {
        return
    }
    try {
        NotificationManagerCompat.from(ctx).notify((System.currentTimeMillis() % 100000).toInt(), n)
    } catch (_: SecurityException) {}
}

// ---------------- UPI QR ----------------

/** UPI payment link for scanning with any UPI app. */
fun upiLink(shop: ShopQueries, amount: Double, note: String): String? {
    val s = shop.settings
    if (s.upi.isBlank()) return null
    val sb = StringBuilder("upi://pay?pa=").append(Uri.encode(s.upi))
        .append("&pn=").append(Uri.encode(s.businessName.ifBlank { "Shop" }))
        .append("&cu=INR")
    if (amount > 0) sb.append("&am=").append(String.format(Locale.US, "%.2f", amount))
    if (note.isNotBlank()) sb.append("&tn=").append(Uri.encode(note))
    return sb.toString()
}

fun qrBitmap(text: String, size: Int = 512): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val px = IntArray(size * size) { i -> if (m[i % size, i / size]) Color.BLACK else Color.WHITE }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
}

// ---------------- CSV item import ----------------

val ITEM_CSV_HEADERS = listOf(
    "Item Name", "Category", "Unit", "Purchase Price", "Sale Price", "Wholesale Price", "MRP",
    "GST %", "HSN", "Barcode", "Opening Stock", "Low Stock", "Location",
)

/** A small, editable example for importing customers and suppliers. */
fun partyTemplateCsv(ctx: Context): File {
    val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
    return File(dir, "StockBook_parties_template.csv").apply {
        writeText(
            "Name,Type,Phone,GSTIN,To Receive,To Pay,Credit Days,Address\n" +
                "Ravi Stores,Customer,9876543210,,1200.50,,14,Market Road\n" +
                "City Wholesale,Supplier,9876500011,,,850.00,30,Main Street\n",
        )
    }
}

/** The item import template; [extra] are the owner's own item fields (Settings → Custom fields), as more columns. */
fun itemTemplateCsv(ctx: Context, extra: List<String> = emptyList()): File {
    val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
    val more = extra.joinToString("") { ",$it" }
    val blanks = ",".repeat(extra.size)
    return File(dir, "StockBook_items_template.csv").apply {
        writeText(
            ITEM_CSV_HEADERS.joinToString(",") + more + "\n" +
                "Basmati Rice 25 kg,Grocery,BAG,1450,1650,1600,1800,5,1006,,20,5,Rack A1$blanks\n" +
                "Iodised Salt 1 kg,Grocery,PKT,18,24,22,25,0,2501,8901234500024,100,30,$blanks\n",
        )
    }
}

/** Splits one CSV line, honouring quotes. */
fun splitCsv(line: String): List<String> {
    val out = mutableListOf<String>()
    val sb = StringBuilder()
    var q = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            q && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                sb.append('"')
                i++
            }

            c == '"' -> q = !q

            !q && (c == ',' || c == ';' || c == '\t') -> {
                out += sb.toString().trim()
                sb.clear()
            }

            else -> sb.append(c)
        }
        i++
    }
    out += sb.toString().trim()
    return out
}

data class ImportResult(val added: Int, val updated: Int, val skipped: List<String>)

/**
 * Imports items into the current store. Matching is by item name: existing items get their
 * prices and details updated (opening stock is left alone), new ones are added.
 */
fun importItemsCsv(shop: ShopQueries, items: ItemRepository, text: String): ImportResult {
    val lines = text.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
    if (lines.isEmpty()) return ImportResult(0, 0, listOf("The file is empty"))
    val head = splitCsv(lines.first()).map { it.lowercase() }
    fun col(vararg names: String): Int = head.indexOfFirst { h -> names.any { h.contains(it) } }
    val cName = col("item name", "name", "item")
    if (cName < 0) return ImportResult(0, 0, listOf("No 'Item Name' column found. Use the template."))
    val cCat = col("category")
    val cUnit = col("unit")
    val cPP = col("purchase")
    val cSP = head.indexOfFirst {
        (
            it.contains("sale price") ||
                it.contains("selling")
            ) &&
            !it.contains("wholesale")
    }
    val cWP = col("wholesale")
    val cMrp = col("mrp")
    val cGst = col("gst")
    val cHsn = col("hsn")
    val cBar = col("barcode", "code")
    val cOpen = col("opening")
    val cLow = col("low")
    val cLoc = col("location", "rack")
    // The owner's own item fields: a column with exactly the field's name.
    val cFields = shop.settings.fieldsOf(com.stockbook.app.data.FieldKind.ITEM)
        .map { d -> d.id to head.indexOfFirst { it.trim() == d.name.trim().lowercase() } }.filter { it.second >= 0 }
    var added = 0
    var updated = 0
    val skipped = mutableListOf<String>()
    val storeId = shop.storeId
    lines.drop(1).forEachIndexed { idx, raw ->
        val c = splitCsv(raw)
        fun s(i: Int) = if (i in c.indices) c[i] else ""
        fun d(i: Int) = num(s(i).replace(shop.settings.currency.trim(), "").replace("%", ""))
        val name = s(cName)
        if (name.isBlank()) {
            skipped += "Row ${idx + 2}: no item name"
            return@forEachIndexed
        }
        val catName = s(cCat)
        val catId = if (catName.isBlank()) {
            null
        } else {
            (
                shop.categories.firstOrNull { it.name.equals(catName, true) }
                    ?: Category(name = catName).also { items.saveCategory(it) }
                ).id
        }
        val existing = shop.items.firstOrNull { it.storeId == storeId && it.name.equals(name, true) }
        val base = existing ?: Item(storeId = storeId)
        val item = base.copy(
            name = name,
            categoryId = catId ?: base.categoryId,
            unit = s(cUnit).uppercase().ifBlank { base.unit },
            purchasePrice = if (cPP >= 0 && s(cPP).isNotBlank()) d(cPP) else base.purchasePrice,
            salePrice = if (cSP >= 0 && s(cSP).isNotBlank()) d(cSP) else base.salePrice,
            wholesalePrice = if (cWP >= 0 && s(cWP).isNotBlank()) d(cWP) else base.wholesalePrice,
            mrp = if (cMrp >= 0 && s(cMrp).isNotBlank()) d(cMrp) else base.mrp,
            gst = if (cGst >= 0 && s(cGst).isNotBlank()) d(cGst) else base.gst,
            hsn = s(cHsn).ifBlank { base.hsn },
            barcode = s(cBar).ifBlank { base.barcode },
            openingStock = if (existing == null) d(cOpen) else base.openingStock,
            lowStock = if (cLow >= 0 && s(cLow).isNotBlank()) d(cLow) else base.lowStock,
            location = s(cLoc).ifBlank { base.location },
            fields = base.fields +
                cFields.mapNotNull { (id, i) -> s(i).trim().takeIf { it.isNotEmpty() }?.let { id to it } },
        )
        items.save(item)
        if (existing == null) added++ else updated++
    }
    return ImportResult(added, updated, skipped)
}
