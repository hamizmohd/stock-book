package com.stockbook.app.util

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.stockbook.app.data.Db
import com.stockbook.app.data.Item
import com.stockbook.app.data.repo.ItemRepository
import java.io.File

/** Barcode sticker sheets: A4, 3 columns × 8 rows (common 24-label sticker paper). */
object Labels {
    private const val COLS = 3
    private const val ROWS = 8

    /** Gives the item a barcode if it has none (SB + 8 digits, unique in the shop) and saves it. */
    fun ensureBarcode(items: ItemRepository, i: Item): Item {
        if (i.barcode.isNotBlank()) return i
        // Giving an item a barcode changes the item: only for staff who may edit items.
        if (!com.stockbook.app.data.Session.canManageItems) return i
        val used = items.all.map { it.barcode }.toHashSet()
        var n = (System.currentTimeMillis() / 1000 % 100_000_000).toInt()
        var code: String
        do {
            code = "SB" + n.toString().padStart(8, '0')
            n++
        } while (code in used)
        val updated = i.copy(barcode = code)
        items.save(updated)
        return updated
    }

    /** Code 128 bars as a list of (start, width) in module units, plus the total width. */
    fun bars(code: String): Pair<List<Pair<Int, Int>>, Int> {
        val m = MultiFormatWriter().encode(code, BarcodeFormat.CODE_128, 0, 1, mapOf(EncodeHintType.MARGIN to 0))
        val out = mutableListOf<Pair<Int, Int>>()
        var x = 0
        while (x < m.width) {
            if (m.get(x, 0)) {
                val s = x
                while (x < m.width && m.get(x, 0)) x++
                out += s to (x - s)
            } else {
                x++
            }
        }
        return out to m.width
    }

    fun pdf(ctx: Context, items: List<Pair<Item, Int>>, showPrice: Boolean): File {
        val doc = PdfDocument()
        val pw = 595f
        val ph = 842f
        val mx = 14f
        val my = 22f
        val cw = (pw - 2 * mx) / COLS
        val ch = (ph - 2 * my) / ROWS
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        val bar = Paint().apply { color = Color.BLACK }
        val all = items.flatMap { (i, n) -> List(n) { i } }
        var page: PdfDocument.Page? = null
        all.forEachIndexed { k, i ->
            val slot = k % (COLS * ROWS)
            val current = page.takeIf { slot != 0 } ?: run {
                page?.let { doc.finishPage(it) }
                doc.startPage(PdfDocument.PageInfo.Builder(595, 842, k / (COLS * ROWS) + 1).create()).also { page = it }
            }
            val c = current.canvas
            val x0 = mx + (slot % COLS) * cw
            val y0 = my + (slot / COLS) * ch
            text.textSize = 8.5f
            text.typeface = Typeface.DEFAULT_BOLD
            text.textAlign = Paint.Align.CENTER
            val name = i.name.let {
                val n = text.breakText(it, true, cw - 12, null)
                if (n < it.length) {
                    it.take(n - 1) + "…"
                } else {
                    it
                }
            }
            c.drawText(name, x0 + cw / 2, y0 + 14f, text)
            val (b, total) = bars(i.barcode)
            val bw = cw - 24f
            val unit = bw / total
            val bx = x0 + 12f
            val by = y0 + 20f
            val bh = ch - 50f
            b.forEach { (s, w) -> c.drawRect(bx + s * unit, by, bx + (s + w) * unit, by + bh, bar) }
            text.typeface = Typeface.MONOSPACE
            text.textSize = 8f
            c.drawText(i.barcode, x0 + cw / 2, by + bh + 10f, text)
            if (showPrice) {
                text.typeface = Typeface.DEFAULT_BOLD
                text.textSize = 9f
                val price = if (i.mrp > 0) "MRP ${money(i.mrp)}" else money(i.salePrice)
                c.drawText(price, x0 + cw / 2, by + bh + 21f, text)
            }
        }
        if (page == null) page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        doc.finishPage(page)
        val f = File(File(ctx.cacheDir, "share").apply { mkdirs() }, "Labels_${fileStamp()}.pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }
}
