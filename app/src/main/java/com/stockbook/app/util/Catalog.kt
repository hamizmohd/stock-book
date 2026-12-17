package com.stockbook.app.util

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.stockbook.app.data.Item
import com.stockbook.app.data.ledger.ShopQueries
import java.io.File

/**
 * A catalogue to send to customers (docs/COMPETITORS.md, backlog 9): the store's items with their photos and sale
 * prices, as an A4 PDF of 2 × 4 cards, shared like any file (WhatsApp, e-mail). No purchase prices, never anything
 * a customer shouldn't see.
 */
object Catalog {
    private const val COLS = 2
    private const val ROWS = 4
    private const val W = 595f
    private const val H = 842f
    private const val MARGIN = 28f
    private const val HEADER = 64f

    /** What goes in: one category (null = all), only items in stock, and whether prices are shown. */
    data class Options(val categoryId: String? = null, val inStockOnly: Boolean = false, val showPrice: Boolean = true)

    /** The current store's items for [o], by name. */
    fun items(shop: ShopQueries, o: Options): List<Item> {
        val stock = shop.stockMap()
        return shop.storeItems()
            // Archived items are no longer sold, so a customer shouldn't see them.
            .filter { !it.archived }
            .filter { o.categoryId == null || it.categoryId == o.categoryId }
            .filter { !o.inStockOnly || (stock[it.id] ?: 0.0) > 0 }
            .sortedBy { it.name.lowercase() }
    }

    /** The price as printed on a card: the sale price, with the MRP when it is higher. */
    fun priceText(i: Item): String = money(i.salePrice) + if (i.mrp > i.salePrice) "   MRP ${money(i.mrp)}" else ""

    /** The catalogue PDF in the app's share folder. Photos are read one at a time, scaled down, so a big list fits. */
    fun pdf(ctx: Context, shop: ShopQueries, items: List<Item>, showPrice: Boolean): File {
        val doc = PdfDocument()
        val perPage = COLS * ROWS
        val cw = (W - 2 * MARGIN) / COLS
        val ch = (H - 2 * MARGIN - HEADER) / ROWS
        val pages = maxOf(1, (items.size + perPage - 1) / perPage)
        for (p in 0 until pages) {
            val page = doc.startWhitePage(W.toInt(), H.toInt(), p + 1)
            header(page.canvas, shop, p + 1, pages)
            items.drop(p * perPage).take(perPage).forEachIndexed { k, i ->
                val x = MARGIN + (k % COLS) * cw
                val y = MARGIN + HEADER + (k / COLS) * ch
                card(page.canvas, i, RectF(x + 4, y + 4, x + cw - 4, y + ch - 4), showPrice)
            }
            doc.finishPage(page)
        }
        val f = File(File(ctx.cacheDir, "share").apply { mkdirs() }, "Catalogue_${fileStamp()}.pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    private fun header(c: android.graphics.Canvas, shop: ShopQueries, page: Int, pages: Int) {
        val s = shop.settings
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        p.textSize = 18f
        p.typeface = Typeface.DEFAULT_BOLD
        c.drawText(s.businessName.ifBlank { "Catalogue" }, MARGIN, MARGIN + 18f, p)
        p.textSize = 9f
        p.typeface = Typeface.DEFAULT
        p.color = Color.DKGRAY
        val contact = listOf(s.phone, s.address.lineSequence().firstOrNull().orEmpty()).filter { it.isNotBlank() }
        c.drawText(contact.joinToString("  ·  "), MARGIN, MARGIN + 34f, p)
        p.textAlign = Paint.Align.RIGHT
        c.drawText("Catalogue · ${shop.now().dateStr()} · page $page of $pages", W - MARGIN, MARGIN + 34f, p)
        p.color = Color.LTGRAY
        c.drawLine(MARGIN, MARGIN + 44f, W - MARGIN, MARGIN + 44f, p)
    }

    private fun card(c: android.graphics.Canvas, i: Item, r: RectF, showPrice: Boolean) {
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.LTGRAY
            style = Paint.Style.STROKE
        }
        c.drawRoundRect(r, 8f, 8f, border)
        val photoBox = RectF(r.left + 8, r.top + 8, r.right - 8, r.top + r.height() * 0.62f)
        drawPhoto(c, i, photoBox)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        p.textSize = 11f
        p.typeface = Typeface.DEFAULT_BOLD
        var y = photoBox.bottom + 16f
        fitLines(i.name, p, r.width() - 16, 2).forEach {
            c.drawText(it, r.left + 8, y, p)
            y += 14f
        }
        if (showPrice) {
            p.textSize = 12f
            p.color = Color.rgb(0x1A, 0x56, 0xDB)
            c.drawText(priceText(i), r.left + 8, y + 4f, p)
            y += 16f
        }
        p.textSize = 9f
        p.typeface = Typeface.DEFAULT
        p.color = Color.GRAY
        c.drawText("per ${i.unit}", r.left + 8, y + 4f, p)
    }

    /** The item's photo, scaled into [box] keeping its shape; a light box with its first letter when it has none. */
    private fun drawPhoto(c: android.graphics.Canvas, i: Item, box: RectF) {
        val f = Photos.file(i.id)
        val bmp = if (f.exists()) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 600 || bounds.outHeight / (sample * 2) >= 600) sample *= 2
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        } else {
            null
        }
        if (bmp == null) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xF1, 0xF3, 0xF6) }
            c.drawRoundRect(box, 6f, 6f, p)
            p.color = Color.GRAY
            p.textSize = 36f
            p.textAlign = Paint.Align.CENTER
            c.drawText(i.name.take(1).uppercase(), box.centerX(), box.centerY() + 12f, p)
            return
        }
        val scale = minOf(box.width() / bmp.width, box.height() / bmp.height)
        val w = bmp.width * scale
        val h = bmp.height * scale
        val dst = RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2)
        c.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
        bmp.recycle()
    }

    /** [text] in at most [max] lines of [width], the last one cut short with "…". */
    private fun fitLines(text: String, p: Paint, width: Float, max: Int): List<String> {
        val out = ArrayList<String>()
        var rest = text.trim()
        while (rest.isNotEmpty() && out.size < max) {
            var n = p.breakText(rest, true, width, null).coerceAtLeast(1)
            if (n < rest.length) rest.lastIndexOf(' ', n).takeIf { it > 0 }?.let { n = it }
            val last = out.size == max - 1 && n < rest.length
            out += if (last) rest.take(maxOf(1, n - 1)) + "…" else rest.take(n)
            rest = rest.drop(n).trim()
        }
        return out
    }
}
