package com.stockbook.app.util

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.stockbook.app.data.Item
import com.stockbook.app.data.repo.ItemRepository
import java.io.File

/**
 * Item labels as a PDF (backlog 11): barcode stickers on A4 sheets of the common sizes, one label per page for
 * roll label printers, and big shelf price tags. The same choices print on the Bluetooth receipt printer too
 * ([ThermalPrinter.labels]).
 */
object Labels {
    private const val MM = 72f / 25.4f

    /**
     * A kind of label paper. Sheets are A4 with [cols] × [rows] labels; a roll has one label per page of
     * [widthMm] × [heightMm] (label printers print each page as one label). A [tag] is a shelf price tag: the
     * price is the biggest thing on it.
     */
    enum class Layout(
        val title: String,
        val cols: Int,
        val rows: Int,
        val widthMm: Float = 210f,
        val heightMm: Float = 297f,
        val tag: Boolean = false,
    ) {
        A4_24("A4 sheet, 24 labels (3 × 8)", 3, 8),
        A4_40("A4 sheet, 40 labels (4 × 10)", 4, 10),
        A4_65("A4 sheet, 65 small labels (5 × 13)", 5, 13),
        ROLL_50X25("Roll, 50 × 25 mm (label printer)", 1, 1, 50f, 25f),
        ROLL_38X25("Roll, 38 × 25 mm (label printer)", 1, 1, 38f, 25f),
        TAGS("Shelf price tags (A4, 3 × 7)", 3, 7, tag = true),
        ;

        val isRoll: Boolean get() = widthMm < 210f
        val perPage: Int get() = cols * rows
    }

    /** What each label shows besides the item's name (and its barcode, except on price tags). */
    data class Options(
        val layout: Layout = Layout.A4_24,
        val showPrice: Boolean = true,
        val showMrp: Boolean = true,
        val shopName: String = "",
    )

    /** [list] with a barcode (SB + 8 digits, unique in the shop) for each item that had none; saved as one change. */
    fun ensureBarcodes(items: ItemRepository, list: List<Item>): List<Item> {
        // Giving an item a barcode changes the item: only for staff who may edit items.
        if (!items.canManage || list.none { it.barcode.isBlank() }) return list
        val used = items.all.mapTo(HashSet()) { it.barcode }
        var n = (System.currentTimeMillis() / 1000 % 100_000_000).toInt()
        fun next(): String = generateSequence { "SB" + (n++).toString().padStart(8, '0') }.first(used::add)
        val named = list.map { if (it.barcode.isBlank()) it.copy(barcode = next()) else it }
        items.saveAll(emptyList(), named.filterIndexed { i, item -> item !== list[i] })
        return named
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

    /** The price line: the selling price, and the MRP when it is higher (and wanted). */
    fun priceText(i: Item, o: Options): String {
        val price = i.salePrice.takeIf { it > 0 } ?: i.mrp
        val mrp = i.mrp.takeIf { o.showMrp && it > price + 0.004 }
        return when {
            price <= 0 -> ""
            mrp != null -> t("MRP {0}  Our price {1}", money(mrp), money(price))
            i.mrp > 0 && o.showMrp -> t("MRP {0}", money(i.mrp))
            else -> money(price)
        }
    }

    /** Every label to print, in order: each item [copies] times. */
    fun sequence(items: List<Pair<Item, Int>>): List<Item> = items.flatMap { (i, n) -> List(n.coerceAtLeast(0)) { i } }

    /** How many pages [count] labels take on [layout]. */
    fun pages(count: Int, layout: Layout): Int = if (count <= 0) 1 else (count + layout.perPage - 1) / layout.perPage

    fun pdf(ctx: Context, items: List<Pair<Item, Int>>, o: Options): File {
        val doc = PdfDocument()
        val l = o.layout
        val pw = (l.widthMm * MM).toInt()
        val ph = (l.heightMm * MM).toInt()
        // Sheets leave the printer's margin round the labels; a roll label uses all of its paper.
        val mx = if (l.isRoll) 2f else 14f
        val my = if (l.isRoll) 2f else 22f
        val cw = (pw - 2 * mx) / l.cols
        val ch = (ph - 2 * my) / l.rows
        val all = sequence(items)
        var page: PdfDocument.Page? = null
        all.forEachIndexed { k, i ->
            val slot = k % l.perPage
            val current = page.takeIf { slot != 0 } ?: run {
                page?.let { doc.finishPage(it) }
                doc.startWhitePage(pw, ph, k / l.perPage + 1).also { page = it }
            }
            val x0 = mx + (slot % l.cols) * cw
            val y0 = my + (slot / l.cols) * ch
            val cell = Cell(x0, y0, cw, ch)
            if (l.tag) tag(current.canvas, cell, i, o) else label(current.canvas, cell, i, o)
        }
        if (page == null) page = doc.startWhitePage(pw, ph, 1)
        doc.finishPage(page)
        val f = File(File(ctx.cacheDir, "share").apply { mkdirs() }, "Labels_${fileStamp()}.pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    private fun fit(text: String, p: Paint, width: Float): String {
        val n = p.breakText(text, true, width, null)
        return if (n < text.length) text.take((n - 1).coerceAtLeast(0)) + "…" else text
    }

    /** Where one label goes on the page (points). */
    private class Cell(val x0: Float, val y0: Float, val cw: Float, val ch: Float)

    /** A barcode sticker; text sizes follow the label's height so small labels stay readable. */
    private fun label(c: Canvas, cell: Cell, i: Item, o: Options) {
        val x0 = cell.x0
        val y0 = cell.y0
        val cw = cell.cw
        val ch = cell.ch
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
        }
        val bar = Paint().apply { color = Color.BLACK }
        val small = (ch * 0.11f).coerceIn(5f, 8f)
        val pad = (cw * 0.06f).coerceAtMost(12f)
        val cx = x0 + cw / 2
        var y = y0 + small + 3f
        if (o.shopName.isNotBlank()) {
            text.textSize = small * 0.9f
            text.typeface = Typeface.DEFAULT
            c.drawText(fit(o.shopName, text, cw - 2 * pad), cx, y, text)
            y += small
        }
        text.textSize = small + 0.5f
        text.typeface = Typeface.DEFAULT_BOLD
        c.drawText(fit(i.name, text, cw - 2 * pad), cx, y, text)
        val price = if (o.showPrice) priceText(i, o) else ""
        val below = small + 3f + if (price.isNotEmpty()) small + 3f else 0f
        val by = y + 3f
        val bh = (y0 + ch - 3f - below - by).coerceAtLeast(6f)
        val (b, total) = bars(i.barcode)
        val unit = (cw - 2 * pad) / total
        val bx = x0 + pad
        b.forEach { (s, w) -> c.drawRect(bx + s * unit, by, bx + (s + w) * unit, by + bh, bar) }
        text.typeface = Typeface.MONOSPACE
        text.textSize = small
        y = by + bh + small + 1f
        c.drawText(i.barcode, cx, y, text)
        if (price.isNotEmpty()) {
            text.typeface = Typeface.DEFAULT_BOLD
            text.textSize = small + 1f
            c.drawText(fit(price, text, cw - 2 * pad), cx, y + small + 3f, text)
        }
    }

    /** A shelf price tag: shop name, the item's name on up to two lines, the price large, the MRP below. */
    private fun tag(c: Canvas, cell: Cell, i: Item, o: Options) {
        val x0 = cell.x0
        val y0 = cell.y0
        val cw = cell.cw
        val ch = cell.ch
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
            color = Color.GRAY
        }
        c.drawRoundRect(x0 + 4f, y0 + 4f, x0 + cw - 4f, y0 + ch - 4f, 8f, 8f, border)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
        }
        val cx = x0 + cw / 2
        val w = cw - 24f
        var y = y0 + 20f
        if (o.shopName.isNotBlank()) {
            text.textSize = 8f
            text.color = Color.DKGRAY
            c.drawText(fit(o.shopName, text, w), cx, y, text)
            y += 14f
        }
        text.color = Color.BLACK
        text.textSize = 12f
        text.typeface = Typeface.DEFAULT_BOLD
        val n = text.breakText(i.name, true, w, null)
        c.drawText(i.name.take(n), cx, y, text)
        if (n < i.name.length) c.drawText(fit(i.name.drop(n).trimStart(), text, w), cx, y + 14f, text)
        val sell = i.salePrice.takeIf { it > 0 } ?: i.mrp
        text.textSize = 26f
        if (sell > 0) c.drawText(fit(money(sell), text, w), cx, y0 + ch * 0.68f, text)
        text.typeface = Typeface.DEFAULT
        text.textSize = 8.5f
        val foot = when {
            o.showMrp && i.mrp > sell + 0.004 -> t("MRP {0}  You save {1}", money(i.mrp), money(i.mrp - sell))
            i.unit.isNotBlank() -> t("per {0}", t(i.unit))
            else -> ""
        }
        if (foot.isNotEmpty()) c.drawText(fit(foot, text, w), cx, y0 + ch - 16f, text)
    }
}
