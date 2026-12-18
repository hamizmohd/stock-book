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
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.FieldKind
import com.stockbook.app.data.Paise
import com.stockbook.app.data.PriceKind
import com.stockbook.app.data.Settings
import com.stockbook.app.data.fieldLines
import com.stockbook.app.data.gstHalves
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.sumOfPaise
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// A4 PDF writer: pages, text, tables, the business header (H2: was part of Pdf.kt).

/** Minimal A4 PDF writer with automatic page breaks and simple tables. */
class PdfWriter {
    private val doc = PdfDocument()
    private var page: PdfDocument.Page? = null
    private lateinit var canvas: Canvas
    private var pageNo = 0
    val w = 595f
    private val h = 842f
    val m = 32f
    var y = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint().apply {
        color = Color.rgb(200, 200, 210)
        strokeWidth = 0.8f
    }
    private val fill = Paint().apply { color = Color.rgb(235, 237, 252) }
    var onNewPage: (() -> Unit)? = null

    /** Extra left margin for text (used next to the logo). */
    var indent = 0f

    /** Colour of shaded table header rows. */
    fun shadeColor(c: Int) {
        fill.color = c
    }

    /** Colour of the thin lines under table rows and [rule]. */
    fun lineColor(c: Int) {
        linePaint.color = c
    }

    /** Every text in a serif face (the Elegant design). */
    var serif = false

    /** Header rows of tables: fill colour (null = no fill) and text colour. */
    var headerFill: Int? = Color.rgb(235, 237, 252)
    var headerText: Int = Color.BLACK

    /** Tables drawn as a grid (lines between columns and round each row). */
    var grid = false

    /** Every other body row of a table filled with this colour (null = no stripes). */
    var zebra: Int? = null
    private var bodyRow = 0

    /** How a bill's title is drawn: "center", "left", "banner", "underline" or "boxed". */
    var titleStyle = "center"

    /** How the grand total is drawn: "plain", "box" (filled), "tint" (pale strip) or "double" (double rule above). */
    var totalStyle = "plain"

    /** The design's colour, for title banners, boxes and the total. */
    var accent: Int = Color.rgb(26, 86, 219)

    /** A coloured strip at the bottom of every page (page number in white), or a stripe down the left edge. */
    var footerBand: Int? = null
    var sideStripe: Int? = null

    /** A bill's title (TAX INVOICE…) in the design's title style. */
    fun title(s: String) {
        val size = 13f
        when (titleStyle) {
            "banner" -> {
                ensure(30f)
                canvas.drawRect(m, y, w - m, y + 24f, Paint().apply { color = accent })
                style(size, true, Color.WHITE, Paint.Align.CENTER)
                canvas.drawText(s, w / 2, y + 17f, paint)
                y += 30f
            }

            "underline" -> {
                text(s, size + 1, bold = true, align = Paint.Align.CENTER, color = accent)
                val half = paint.measureText(s) / 2
                canvas.drawLine(
                    w / 2 - half, y - 3, w / 2 + half, y - 3,
                    Paint().apply {
                        color = accent
                        strokeWidth = 1.2f
                    },
                )
                y += 4f
            }

            "boxed" -> {
                ensure(30f)
                style(size, true, Color.BLACK, Paint.Align.CENTER)
                val half = paint.measureText(s) / 2 + 14f
                canvas.drawRect(
                    w / 2 - half, y, w / 2 + half, y + 22f,
                    Paint().apply {
                        color = Color.BLACK
                        style = Paint.Style.STROKE
                        strokeWidth = 1.2f
                    },
                )
                canvas.drawText(s, w / 2, y + 16f, paint)
                y += 28f
            }

            "left" -> text(s.uppercase(), 11f, bold = true, color = accent)

            else -> text(s, size, bold = true, align = Paint.Align.CENTER)
        }
    }

    /** The grand total line in the design's total style. */
    fun grandTotal(label: String, value: String) {
        val size = 12f
        when (totalStyle) {
            "box" -> {
                ensure(28f)
                canvas.drawRect(m, y, w - m, y + 24f, Paint().apply { color = accent })
                style(size + 1, true, Color.WHITE, Paint.Align.LEFT)
                canvas.drawText(label, m + 8, y + 17f, paint)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(value, w - m - 8, y + 17f, paint)
                y += 30f
            }

            "tint" -> {
                ensure(24f)
                val pale = BillStyle.tint(Color.WHITE, accent, 0.82f)
                canvas.drawRect(m, y - 2, w - m, y + 18f, Paint().apply { color = pale })
                pair(label, value, size, bold = true)
                y += 2f
            }

            "double" -> {
                rule()
                pair(label, value, size + 1, bold = true)
            }

            else -> pair(label, value, size, bold = true)
        }
    }

    private fun newPage() {
        page?.let { doc.finishPage(it) }
        pageNo++
        val p = doc.startWhitePage(595, 842, pageNo)
        page = p
        canvas = p.canvas
        y = m
        sideStripe?.let { canvas.drawRect(0f, 0f, 8f, h, Paint().apply { color = it }) }
        footerBand?.let { canvas.drawRect(0f, h - 24f, w, h, Paint().apply { color = it }) }
        paint.textSize = 8f
        paint.typeface = Typeface.DEFAULT
        paint.color = if (footerBand != null) Color.WHITE else Color.GRAY
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText("Page $pageNo", w - m, h - 9f, paint)
        onNewPage?.invoke()
    }

    /** Starts a new page now (each copy of a bill begins on its own page). */
    fun pageBreak() = newPage()

    /** Whether [space] more points fit on this page. */
    fun fits(space: Float): Boolean = page != null && y + space <= h - m

    fun ensure(space: Float) {
        if (page == null || y + space > h - m) newPage()
    }

    /**
     * [s] on as many lines as it needs: long terms, remarks, addresses and footers are broken at spaces to fit
     * between the margins (a word too long for a line is broken where it must), and lines typed in [s] are kept.
     */
    fun text(
        s: String,
        size: Float = 10f,
        bold: Boolean = false,
        align: Paint.Align = Paint.Align.LEFT,
        color: Int = Color.BLACK,
    ) {
        val x = when (align) {
            Paint.Align.LEFT -> m + indent
            Paint.Align.CENTER -> w / 2
            else -> w - m
        }
        style(size, bold, color, align)
        val room = w - 2 * m - if (align == Paint.Align.LEFT) indent else 0f
        wrapText(s, room) { paint.measureText(it) }.forEach { line ->
            ensure(size + 6)
            // A new page sets the paint for its page number: set it again for the text.
            style(size, bold, color, align)
            canvas.drawText(line, x, y + size, paint)
            y += size + 6
        }
    }

    /** Two texts on the same line (left and right). */
    fun pair(left: String, right: String, size: Float = 10f, bold: Boolean = false) {
        ensure(size + 6)
        style(size, bold, Color.BLACK, Paint.Align.LEFT)
        canvas.drawText(left, m, y + size, paint)
        style(size, bold, Color.BLACK, Paint.Align.RIGHT)
        canvas.drawText(right, w - m, y + size, paint)
        y += size + 6
    }

    fun rule() {
        ensure(6f)
        canvas.drawLine(m, y + 3, w - m, y + 3, linePaint)
        y += 6
    }
    fun space(v: Float) {
        y += v
    }

    private fun style(size: Float, bold: Boolean, color: Int, align: Paint.Align) {
        paint.textSize = size
        paint.color = color
        paint.textAlign = align
        paint.typeface = when {
            serif && bold -> SERIF_BOLD
            serif -> SERIF
            bold -> Typeface.DEFAULT_BOLD
            else -> Typeface.DEFAULT
        }
    }

    fun row(
        cells: List<String>,
        weights: List<Float>,
        rightFrom: Int,
        bold: Boolean = false,
        shade: Boolean = false,
        size: Float = 9f,
    ) {
        val rowH = size + 9
        ensure(rowH)
        val total = weights.sum()
        val avail = w - 2 * m
        val header = shade && bold
        if (header) bodyRow = 0 else bodyRow++
        rowBackground(header, shade)?.let { canvas.drawRect(m, y, w - m, y + rowH, Paint().apply { color = it }) }
        val ink = if (header) headerText else Color.BLACK
        var x = m
        cells.forEachIndexed { i, raw ->
            val cw = avail * weights[i] / total
            val right = i >= rightFrom
            style(size, bold, ink, if (right) Paint.Align.RIGHT else Paint.Align.LEFT)
            val n = paint.breakText(raw, true, cw - 6, null)
            val s = if (n < raw.length) raw.take((n - 1).coerceAtLeast(0)) + "…" else raw
            canvas.drawText(s, if (right) x + cw - 3 else x + 3, y + size + 3, paint)
            x += cw
            if (grid) canvas.drawLine(x, y, x, y + rowH, linePaint)
        }
        if (grid) {
            canvas.drawLine(m, y, m, y + rowH, linePaint)
            canvas.drawLine(m, y, w - m, y, linePaint)
        }
        y += rowH
        canvas.drawLine(m, y, w - m, y, linePaint)
    }

    /** A table row's fill: the header colour, the shade of a total row, a stripe on every other row, or none. */
    private fun rowBackground(header: Boolean, shade: Boolean): Int? = when {
        header -> headerFill
        shade -> fill.color
        bodyRow % 2 == 0 -> zebra
        else -> null
    }

    /** Draws a square bitmap of [size] points at the right margin, with an optional caption under it. */
    fun image(bmp: android.graphics.Bitmap, size: Float, caption: String = "") {
        ensure(size + 16)
        val left = w - m - size
        canvas.drawBitmap(bmp, null, android.graphics.RectF(left, y, left + size, y + size), null)
        if (caption.isNotEmpty()) {
            style(8f, false, Color.DKGRAY, Paint.Align.CENTER)
            canvas.drawText(caption, left + size / 2, y + size + 10f, paint)
        }
        y += size + 16
    }

    /** Draws a bitmap at the left margin ([left] = true) or right margin without moving down. */
    fun imageBox(bmp: android.graphics.Bitmap, wPts: Float, hPts: Float, left: Boolean, top: Float = y) {
        ensure(0f)
        val scale = minOf(wPts / bmp.width, hPts / bmp.height)
        val bw = bmp.width * scale
        val bh = bmp.height * scale
        val x = if (left) m else w - m - bw
        canvas.drawBitmap(bmp, null, android.graphics.RectF(x, top, x + bw, top + bh), null)
    }

    /** A filled band across the page from [top] with [height] (for the "modern" bill design). */
    fun band(top: Float, height: Float, color: Int) {
        ensure(0f)
        canvas.drawRect(0f, top, w, top + height, Paint().apply { this.color = color })
    }

    fun finish(ctx: Context, name: String): File {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        return File(dir, safeFileName(name)).also(::writeTo)
    }

    /** Ends the last page and writes the PDF to [f]. */
    fun writeTo(f: File) {
        if (page == null) newPage()
        page?.let { doc.finishPage(it) }
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
    }
}

/**
 * Starts a page painted white. Without the white, a page of only text and lines (a payment receipt, an old unpaid
 * bill) opened blank in Google Drive's PDF viewer until it was touched; pages with any filled box showed at once.
 */
internal fun PdfDocument.startWhitePage(width: Int, height: Int, number: Int): PdfDocument.Page =
    startPage(PdfDocument.PageInfo.Builder(width, height, number).create()).also {
        it.canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), WHITE_PAGE)
    }

private val WHITE_PAGE = Paint().apply { color = Color.WHITE }

/** Business name, address and logo at the top of bills and reports, in the chosen bill design and colour. */
fun PdfWriter.businessHeader(shop: ShopQueries) {
    val s = shop.settings
    val style = BillStyle.of(s)
    val lines = listOfNotNull(
        s.address.ifBlank { null },
        listOf(s.city, s.pincode).filter { it.isNotBlank() }.joinToString(" - ").ifBlank { null },
        listOf(s.phone, s.email).filter { it.isNotBlank() }.joinToString("  |  ").ifBlank { null },
        s.gstin.takeIf { it.isNotBlank() }?.let { "GSTIN: $it" },
    )
    val logo = runCatching { Photos.load(LOGO, 400) }.getOrNull()
    style.applyTo(this)
    ensure(100f)
    val top = y
    val headH = (if (style.design == "bold") 30f else 22f) + lines.size * 15f
    if (style.band) band(0f, top + headH + 8f, if (style.design == "bold") style.deep else style.accent)
    if (style.design == "stripe") band(0f, 10f, style.accent)
    if (logo != null) {
        imageBox(logo, 64f, maxOf(48f, headH - 6f), left = true, top = top)
        indent = 74f
    }
    val align = if (style.centred && logo == null) Paint.Align.CENTER else Paint.Align.LEFT
    text(s.businessName.ifBlank { "My Business" }, style.nameSize, bold = true, align = align, color = style.nameColor)
    lines.forEach { text(it, 9f, align = align, color = style.detailColor) }
    indent = 0f
    if (logo != null && y < top + 54f) y = top + 54f
    style.underHeader(this)
}

/**
 * [s] broken into lines no wider than [room], as [measure] measures them: at spaces where it can, inside a word too
 * long for a whole line, keeping the lines typed in [s]. An empty line stays (a blank line between paragraphs).
 */
internal fun wrapText(s: String, room: Float, measure: (String) -> Float): List<String> =
    s.split('\n').flatMap { typed ->
        val out = ArrayList<String>()
        var line = ""
        typed.trimEnd().split(' ').filter { it.isNotEmpty() }.forEach { word ->
            val joined = if (line.isEmpty()) word else "$line $word"
            if (measure(joined) <= room) {
                line = joined
            } else {
                if (line.isNotEmpty()) out += line
                line = word
                // A word wider than the line on its own: as much of it as fits, then the rest on the next line.
                while (measure(line) > room && line.length > 1) {
                    var cut = line.length - 1
                    while (cut > 1 && measure(line.substring(0, cut)) > room) cut--
                    out += line.substring(0, cut)
                    line = line.substring(cut)
                }
            }
        }
        out += line
        out
    }
