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
import com.stockbook.app.data.ledger.onShopSnapshot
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
        val b = before[i.id]
        val a = after[i.id]
        b != null && a != null && b > level && a <= level
    }
    if (newlyLow.isEmpty()) return
    val notGranted = Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    if (notGranted) return
    val n = lowStockNotice(ctx, newlyLow.map { it.name }) { i ->
        val item = newlyLow[i]
        "${item.name}: ${(after[item.id] ?: 0.0).q()} ${item.unit} left (${shop.store(item.storeId)?.name ?: ""})"
    }
    runCatching { NotificationManagerCompat.from(ctx).notify((System.currentTimeMillis() % 100000).toInt(), n) }
}

/** The low-stock notice for the items [names]; [line] gives the line of the i-th, and tapping it opens the app. */
private fun lowStockNotice(ctx: Context, names: List<String>, line: (Int) -> String): android.app.Notification {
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
    val text = names.indices.joinToString("\n") { line(it) }
    val title = if (names.size == 1) t("Low stock: {0}", names[0]) else t("{0} items are low in stock", names.size)
    return NotificationCompat.Builder(ctx, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_warning)
        .setContentTitle(title)
        .setContentText(text.lineSequence().first())
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setContentIntent(open)
        .setAutoCancel(true)
        .build()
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
 * prices and details updated (opening stock is left alone), new ones are added. Saved as one change, however long
 * the file is.
 */
fun importItemsCsv(shop: ShopQueries, items: ItemRepository, text: String): ImportResult =
    saveItemsCsv(items, readItemsCsv(shop, text))

/**
 * [importItemsCsv] for the screens: thousands of rows are read off the main thread, and only saving them is done on
 * it. Called on the main thread.
 */
suspend fun importItemsCsvInBackground(shop: ShopQueries, items: ItemRepository, text: String): ImportResult {
    val revision = shop.dataRevision
    val read = onShopSnapshot { readItemsCsv(shop, text) }
    // Something was saved meanwhile: read the file again against the shop as it is now.
    return saveItemsCsv(items, if (revision == shop.dataRevision) read else readItemsCsv(shop, text))
}

/** An items file read against the shop: why it can't be used, or the changes it makes. */
private sealed interface ReadCsv {
    data class Problem(val reason: String) : ReadCsv

    class Rows(val import: ItemImport) : ReadCsv
}

private fun readItemsCsv(shop: ShopQueries, text: String): ReadCsv {
    val lines = text.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
    if (lines.isEmpty()) return ReadCsv.Problem("The file is empty")
    val cols = ItemColumns(splitCsv(lines.first()).map { it.lowercase() }, shop)
    if (cols.name < 0) return ReadCsv.Problem("No 'Item Name' column found. Use the template.")
    val import = ItemImport(shop, cols)
    val currency = shop.settings.currency.trim()
    lines.drop(1).forEachIndexed { i, raw -> import.row(i + 2, CsvRow(splitCsv(raw), currency)) }
    return ReadCsv.Rows(import)
}

private fun saveItemsCsv(items: ItemRepository, read: ReadCsv): ImportResult = when (read) {
    is ReadCsv.Problem -> ImportResult(0, 0, listOf(read.reason))

    is ReadCsv.Rows -> when (val saved = items.saveAll(read.import.newCategories, read.import.changed)) {
        is SaveResult.Denied -> ImportResult(0, 0, listOf(saved.reason))
        SaveResult.Ok -> ImportResult(read.import.added, read.import.updated, read.import.skipped)
    }
}

/** What the rows of an items file change in the store that is open, gathered before anything is saved. */
private class ItemImport(shop: ShopQueries, private val cols: ItemColumns) {
    private val storeId = shop.storeId
    private val categories = shop.categories.toList().reversed().associateByTo(HashMap()) { it.name.lowercase() }

    /** By name, the first when two are the same; a file that has an item twice updates it the second time. */
    private val byName =
        shop.items.filter { it.storeId == storeId }.reversed().associateByTo(HashMap()) { it.name.lowercase() }
    private val byId = LinkedHashMap<String, Item>()

    val newCategories = mutableListOf<Category>()
    val changed: List<Item> get() = byId.values.toList()
    var added = 0
        private set
    var updated = 0
        private set
    val skipped = mutableListOf<String>()

    fun row(line: Int, row: CsvRow) {
        val name = row.text(cols.name)
        if (name.isBlank()) {
            skipped += "Row $line: no item name"
            return
        }
        val existing = byName[name.lowercase()]
        val item = read(row, name, existing)
        byName[name.lowercase()] = item
        byId[item.id] = item
        if (existing == null) added++ else updated++
    }

    private fun read(row: CsvRow, name: String, existing: Item?): Item {
        val base = existing ?: Item(storeId = storeId)
        return base.copy(
            name = name,
            categoryId = categoryNamed(row.text(cols.category)) ?: base.categoryId,
            unit = row.text(cols.unit).uppercase().ifBlank { base.unit },
            purchasePrice = row.number(cols.purchase, base.purchasePrice),
            salePrice = row.number(cols.sale, base.salePrice),
            wholesalePrice = row.number(cols.wholesale, base.wholesalePrice),
            mrp = row.number(cols.mrp, base.mrp),
            gst = row.number(cols.gst, base.gst),
            hsn = row.text(cols.hsn).ifBlank { base.hsn },
            barcode = row.text(cols.barcode).ifBlank { base.barcode },
            // Opening stock is only read for a new item: an existing one's stock comes from its bills.
            openingStock = if (existing == null) row.number(cols.opening, 0.0) else base.openingStock,
            lowStock = row.number(cols.low, base.lowStock),
            location = row.text(cols.location).ifBlank { base.location },
            fields = base.fields +
                cols.fields.mapNotNull { (id, i) -> row.text(i).trim().takeIf { it.isNotEmpty() }?.let { id to it } },
        )
    }

    /** The category called [name] (any case), made if it doesn't exist yet; null for no name. */
    private fun categoryNamed(name: String): String? {
        if (name.isBlank()) return null
        return categories.getOrPut(name.lowercase()) { Category(name = name).also { newCategories += it } }.id
    }
}

/** Where each column of an items file is, from its heading row [head] (lower case); -1 if it has none. */
private class ItemColumns(private val head: List<String>, shop: ShopQueries) {
    private fun col(vararg names: String): Int = head.indexOfFirst { h -> names.any { h.contains(it) } }

    val name = col("item name", "name", "item")
    val category = col("category")
    val unit = col("unit")
    val purchase = col("purchase")
    val sale = head.indexOfFirst { (it.contains("sale price") || it.contains("selling")) && !it.contains("wholesale") }
    val wholesale = col("wholesale")
    val mrp = col("mrp")
    val gst = col("gst")
    val hsn = col("hsn")
    val barcode = col("barcode", "code")
    val opening = col("opening")
    val low = col("low")
    val location = col("location", "rack")

    /** The owner's own item fields: a column with exactly the field's name. */
    val fields = shop.settings.fieldsOf(com.stockbook.app.data.FieldKind.ITEM)
        .map { d -> d.id to head.indexOfFirst { it.trim() == d.name.trim().lowercase() } }.filter { it.second >= 0 }
}

/** One row of an items file; amounts may carry the shop's [currency] sign or a %. */
private class CsvRow(private val cells: List<String>, private val currency: String) {
    fun text(i: Int) = if (i in cells.indices) cells[i] else ""

    /** The number in column [i], or [old] when the file has no such column or the cell is empty. */
    fun number(i: Int, old: Double): Double =
        if (text(i).isBlank()) old else num(text(i).replace(currency, "").replace("%", ""))
}
