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
        val p = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNo).create())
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

    fun ensure(space: Float) {
        if (page == null || y + space > h - m) newPage()
    }

    fun text(
        s: String,
        size: Float = 10f,
        bold: Boolean = false,
        align: Paint.Align = Paint.Align.LEFT,
        color: Int = Color.BLACK,
    ) {
        ensure(size + 6)
        style(size, bold, color, align)
        val x = when (align) {
            Paint.Align.LEFT -> m + indent
            Paint.Align.CENTER -> w / 2
            else -> w - m
        }
        canvas.drawText(s, x, y + size, paint)
        y += size + 6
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

/** Colours a design is described with; [BillStyle] turns them into real colours for the chosen brand colour. */
internal enum class Tone {
    NONE,
    ACCENT,
    DARK,
    PALE,
    SOFT_LINE,
    WHITE,
    BLACK,
    GREY,
    LIGHT_GREY,
    MID_GREY,
    DARK_LINE,
    HAIRLINE,
}

/** One design's choices: table header fill and text, lines, grid, stripes, title, total, fonts and page furniture. */
internal class Look(
    val headerFill: Tone,
    val headerText: Tone,
    val lines: Tone,
    val title: String,
    val total: String,
    val extras: Set<Extra> = emptySet(),
)

/** Optional touches of a design: grid table, striped rows, serif type, colour footer, colour stripe down the side. */
internal enum class Extra { GRID, ZEBRA, SERIF, FOOTER, SIDE_STRIPE }

/** The nine designs (see [BillStyle]). */
internal val LOOKS = mapOf(
    "classic" to Look(Tone.PALE, Tone.BLACK, Tone.NONE, "center", "plain", extras = setOf(Extra.GRID)),
    "modern" to Look(Tone.ACCENT, Tone.WHITE, Tone.NONE, "center", "box", extras = setOf(Extra.ZEBRA, Extra.FOOTER)),
    "simple" to Look(Tone.LIGHT_GREY, Tone.BLACK, Tone.HAIRLINE, "center", "plain"),
    "bold" to Look(Tone.DARK, Tone.WHITE, Tone.NONE, "banner", "box", extras = setOf(Extra.FOOTER)),
    "elegant" to Look(Tone.NONE, Tone.ACCENT, Tone.SOFT_LINE, "underline", "double", extras = setOf(Extra.SERIF)),
    "minimal" to Look(Tone.NONE, Tone.GREY, Tone.HAIRLINE, "left", "plain"),
    "retail" to Look(Tone.PALE, Tone.BLACK, Tone.NONE, "boxed", "box", extras = setOf(Extra.ZEBRA)),
    "wholesale" to Look(Tone.MID_GREY, Tone.BLACK, Tone.DARK_LINE, "boxed", "plain", extras = setOf(Extra.GRID)),
    "stripe" to Look(Tone.NONE, Tone.ACCENT, Tone.SOFT_LINE, "left", "tint", extras = setOf(Extra.SIDE_STRIPE)),
)

/**
 * How bills look: the design chosen in Bill Settings and its brand colour ([Settings.billColor], or the design's own
 * blue). Each design differs in its header, title, table and total, not just its colour:
 * - Classic: name on the left, a grid table with a pale header, plain total.
 * - Modern: a colour band with the name in white, a coloured table header with white text, striped rows, a coloured
 *   total box and a coloured footer.
 * - Simple: black and grey only, no grid, lots of room; for printing on any printer.
 * - Bold: a deep band with a large name, the title on a colour banner, coloured table header, total box, footer.
 * - Elegant: serif type throughout, centred name, double fine lines, an underlined title, a double rule over the total.
 * - Minimal: no fills at all, hairlines, a small left-aligned title and a quiet header.
 * - Retail: a big centred name in colour, a boxed title, striped rows, a coloured total box.
 * - Wholesale: compact black-and-grey grid with a boxed title, for long item lists.
 * - Stripe: a colour stripe down the left edge and across the top, a coloured left title, pale total strip.
 * Reports use the same header.
 */
internal class BillStyle(val design: String, val accent: Int) {
    val band = design == "modern" || design == "bold"
    val centred = design == "elegant" || design == "retail"
    val nameSize = when (design) {
        "bold" -> 22f
        "retail" -> 20f
        "wholesale" -> 13f
        "simple", "minimal" -> 14f
        else -> 16f
    }
    val nameColor = when {
        band -> Color.WHITE
        design in setOf("classic", "simple", "wholesale") -> Color.BLACK
        else -> accent
    }
    val detailColor = if (band) tint(Color.WHITE, accent, 0.15f) else Color.DKGRAY
    private val dark = tint(Color.BLACK, accent, 0.25f)

    /** The deeper colour of the Bold design's band, banner and total. */
    val deep: Int get() = dark
    private val pale = tint(Color.WHITE, accent, 0.88f)
    private val stripes = tint(Color.WHITE, accent, 0.94f)

    /** Everything the writer draws differently in this design: tables, title, total, fonts and page furniture. */
    fun applyTo(p: PdfWriter) {
        val look = LOOKS.getValue(design)
        p.accent = if (design == "bold") dark else accent
        p.serif = Extra.SERIF in look.extras
        p.grid = Extra.GRID in look.extras
        p.zebra = if (Extra.ZEBRA in look.extras) stripes else null
        p.headerFill = colour(look.headerFill)
        p.headerText = colour(look.headerText) ?: Color.BLACK
        p.shadeColor(pale)
        p.lineColor(colour(look.lines) ?: Color.rgb(195, 195, 205))
        p.titleStyle = look.title
        p.totalStyle = look.total
        p.footerBand = if (Extra.FOOTER in look.extras) p.accent else null
        p.sideStripe = if (Extra.SIDE_STRIPE in look.extras) accent else null
    }

    /** A colour named in [LOOKS] for this design's brand colour. */
    private fun colour(c: Tone): Int? = when (c) {
        Tone.NONE -> null
        Tone.ACCENT -> accent
        Tone.DARK -> dark
        Tone.PALE -> pale
        Tone.SOFT_LINE -> tint(Color.WHITE, accent, 0.55f)
        Tone.WHITE -> Color.WHITE
        Tone.BLACK -> Color.BLACK
        Tone.GREY -> Color.GRAY
        Tone.LIGHT_GREY -> Color.rgb(240, 240, 240)
        Tone.MID_GREY -> Color.rgb(222, 222, 222)
        Tone.DARK_LINE -> Color.rgb(150, 150, 155)
        Tone.HAIRLINE -> Color.rgb(228, 228, 228)
    }

    /** What closes the header: room under the band, a double fine line, white space or a plain line. */
    fun underHeader(p: PdfWriter) {
        when (design) {
            "modern", "bold" -> p.space(10f)

            "elegant" -> {
                p.rule()
                p.rule()
            }

            "minimal", "simple" -> p.space(10f)

            else -> p.rule()
        }
    }

    companion object {
        val DESIGNS = listOf(
            "classic", "modern", "simple", "bold", "elegant", "minimal", "retail", "wholesale", "stripe",
        )

        fun of(s: Settings) = BillStyle(s.billTheme.takeIf { it in DESIGNS } ?: "classic", accentOf(s.billColor))

        /** The bill colour as an Android colour: 0xRRGGBB, or the designs' own blue when none was chosen. */
        private fun accentOf(rgb: Int): Int =
            if (rgb == 0) BRAND else Color.rgb(rgb shr 16 and 255, rgb shr 8 and 255, rgb and 255)

        /** [c] moved [amount] (0..1) of the way towards [white]: tint(WHITE, c, 0.88) is a pale version of c. */
        fun tint(white: Int, c: Int, amount: Float): Int {
            fun mix(a: Int, b: Int) = (b + (a - b) * amount).toInt().coerceIn(0, 255)
            return Color.rgb(
                mix(Color.red(white), Color.red(c)),
                mix(Color.green(white), Color.green(c)),
                mix(Color.blue(white), Color.blue(c)),
            )
        }
    }
}

private val SERIF_BOLD: Typeface by lazy { Typeface.create(Typeface.SERIF, Typeface.BOLD) }
private val SERIF: Typeface by lazy { Typeface.create(Typeface.SERIF, Typeface.NORMAL) }

const val LOGO = "_logo"
const val SIGNATURE = "_signature"
private val BRAND: Int get() = Color.rgb(26, 86, 219)

fun shareFile(ctx: Context, f: File, mime: String, title: String = "Share") {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", f)
    val i = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(i, title))
}

fun shareFiles(ctx: Context, files: List<File>, mime: String, title: String = "Share") {
    val uris = ArrayList(files.map { FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", it) })
    val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = mime
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(i, title))
}

fun openFile(ctx: Context, f: File, mime: String) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", f)
    val i = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { ctx.startActivity(i) }.onFailure { shareFile(ctx, f, mime) }
}

/** A short message: in the app's message bar when the app is in front, else the phone's pop-up. */
fun toast(ctx: Context, msg: String) {
    if (!Notices.show(msg)) Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
}

/**
 * Runs [block] (making a PDF / Excel / backup file); if it fails (phone storage full, out of memory, bad data)
 * the user sees a short message instead of the app closing. Returns null on failure.
 */
fun <T> runSafely(ctx: Context, block: () -> T): T? = try {
    block()
} catch (e: Throwable) {
    if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
    toast(ctx, t("Couldn't make the file: {0}", e.message ?: e.javaClass.simpleName))
    null
}

/** Hands a finished file to another app; if that fails (no app can take it, the file can't be shared) the user is told. */
private fun handOver(ctx: Context, block: () -> Unit) = try {
    block()
} catch (e: Exception) {
    toast(ctx, t("Couldn't share the file: {0}", e.message ?: e.javaClass.simpleName))
}

/**
 * Runs [make] (a PDF, Excel or backup file: seconds for a year of bills on a cheap phone) on the container's worker,
 * off the main thread, then [then] with its result on the main thread. A failure in either shows a short message
 * instead of closing the app.
 */
fun <T> makeInBackground(ctx: Context, make: () -> T, then: (T) -> Unit) {
    val app = ctx.container
    app.appScope.launch {
        app.filesInProgress++
        try {
            val r = withContext(app.worker) { runCatching(make) }
            r.exceptionOrNull()?.let { if (it is VirtualMachineError && it !is OutOfMemoryError) throw it }
            r.onSuccess { handOver(ctx) { then(it) } }.onFailure {
                toast(ctx, t("Couldn't make the file: {0}", it.message ?: it.javaClass.simpleName))
            }
        } finally {
            app.filesInProgress--
        }
    }
}

/** Makes a file in the background, then opens it. */
fun openFile(ctx: Context, mime: String, make: () -> File) {
    makeInBackground(ctx, make) { f -> openFile(ctx, f, mime) }
}

/** Makes a file in the background, then shows the share sheet. */
fun shareFile(ctx: Context, mime: String, title: String = "Share", make: () -> File) {
    makeInBackground(ctx, make) { f -> shareFile(ctx, f, mime, title) }
}

fun billTitle(shop: ShopQueries, e: Entry): String = if (e.proforma) {
    "PROFORMA INVOICE"
} else {
    when (e.type) {
        EntryType.SALE -> if (e.tax > Paise.ZERO && !shop.settings.composition) "TAX INVOICE" else "BILL OF SUPPLY"
        EntryType.PURCHASE -> "PURCHASE BILL"
        EntryType.SALES_RETURN -> "CREDIT NOTE (SALES RETURN)"
        EntryType.PURCHASE_RETURN -> "DEBIT NOTE (PURCHASE RETURN)"
        EntryType.STOCK_IN -> "STOCK RECEIPT VOUCHER"
        EntryType.STOCK_OUT -> "STOCK ISSUE VOUCHER"
        EntryType.TRANSFER_IN -> "STOCK TRANSFER - IN"
        EntryType.TRANSFER_OUT -> "STOCK TRANSFER - OUT"
        EntryType.SALES_ORDER -> "SALES ORDER"
        EntryType.PURCHASE_ORDER -> "PURCHASE ORDER"
        EntryType.QUOTATION -> "QUOTATION / ESTIMATE"
        EntryType.DELIVERY_CHALLAN, EntryType.CHALLAN_BILLED -> "DELIVERY CHALLAN"
        EntryType.PAYMENT_IN -> "PAYMENT RECEIPT"
        EntryType.PAYMENT_OUT -> "PAYMENT VOUCHER"
        EntryType.EXPENSE -> "EXPENSE VOUCHER"
        EntryType.INCOME -> "INCOME RECEIPT"
        EntryType.CONTRA -> "CONTRA VOUCHER (CASH / BANK TRANSFER)"
    }
}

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
 * A rate for the bill: always two decimals like every other amount on it ("525.50", not "525.5"); a rate that needs
 * more (a GST-inclusive price worked back to 84.7458) keeps up to four so the line still adds up.
 */
fun rate(v: Double): String {
    val two = Math.rint(v * 100) / 100
    return if (Math.abs(v - two) < 1e-6) {
        String.format(java.util.Locale.US, "%.2f", two)
    } else {
        java.math.BigDecimal(v).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }
}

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
    p.pair(
        "Store: ${shop.store(e.storeId)?.name ?: ""}",
        e.otherStoreId?.let {
            (if (e.type == EntryType.TRANSFER_OUT) "To: " else "From: ") + (shop.store(it)?.name ?: "")
        } ?: (if (e.dueDate > 0 && e.due > Paise.of(0.004)) "Due date: ${e.dueDate.dateStr()}" else ""),
        10f,
    )
    if (shop.settings.state.isNotBlank() && e.lines.any { it.gst > 0 }) {
        p.text("Place of supply: ${party?.state?.ifBlank { null } ?: shop.settings.state}", 9f)
    }
    if (party != null) {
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
    // The owner's own bill fields ticked "On bills", e.g. PO number.
    fieldLines(shop.settings.fieldsOf(FieldKind.BILL), e.fields, onBill = true).forEach { p.text(it, 9f) }
    transportBlock(p, e)
    p.space(6f)

    if (e.type.noItems) {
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
                party?.let { p.pair("Balance after this", balanceLabel(shop.partyBalance(it))) }
            }
        }
    } else {
        val showTax = e.lines.any { it.gst > 0 }
        val showDisc = e.lines.any { it.discPct > 0 }
        val showCess = e.lines.any { it.cess > 0 }
        val mrp = mrpColumn(shop, e)
        val headers = mutableListOf("#", "Item").apply {
            if (mrp != null) add("MRP")
            add("Qty")
            add("Rate")
            if (showDisc) add("Disc%")
            if (showTax) {
                add("GST%")
                add("Tax")
            }
            if (showCess) add("Cess")
            add("Amount")
        }
        val weights = mutableListOf(0.4f, if (mrp != null) 2.6f else 3.2f).apply {
            if (mrp != null) add(0.9f)
            add(1.1f)
            add(1.1f)
            if (showDisc) add(0.7f)
            if (showTax) {
                add(0.7f)
                add(1.0f)
            }
            if (showCess) add(0.9f)
            add(1.4f)
        }
        p.row(headers, weights, rightFrom = 2, bold = true, shade = true)
        val itemFieldDefs = shop.settings.fieldsOf(FieldKind.ITEM)
        e.lines.forEachIndexed { i, l ->
            val expiry = if (l.expiry > 0) " Exp " + l.expiry.dateStr() else ""
            val itemFields = shop.item(l.itemId)?.let { fieldLines(itemFieldDefs, it.fields, onBill = true) }.orEmpty()
            val hsn = (shop.lineHsn(l).takeIf { it.isNotBlank() }?.let { " (HSN $it)" } ?: "") +
                (if (l.batch.isNotBlank()) " [Batch ${l.batch}$expiry]" else "") +
                (if (itemFields.isNotEmpty()) " · " + itemFields.joinToString(", ") else "")
            val cells = mutableListOf("${i + 1}", l.name + hsn).apply {
                if (mrp != null) add(mrp[i])
                add("${l.qty.q()} ${l.unit}" + if (l.free > 0) " + ${l.free.q()} free" else "")
                add(rate(l.price))
                if (showDisc) add(if (l.discPct > 0) l.discPct.q() else "")
                if (showTax) {
                    add(l.gst.q())
                    add("%.2f".format(java.util.Locale.US, l.tax.rupees()))
                }
                if (showCess) add(if (l.cess > 0) "%.2f".format(java.util.Locale.US, l.cessAmt.rupees()) else "")
                add("%.2f".format(java.util.Locale.US, l.amount.rupees() + l.tax.rupees() + l.cessAmt.rupees()))
            }
            p.row(cells, weights, rightFrom = 2)
            if (l.serials.isNotBlank()) {
                p.text("     Serial / IMEI: " + l.serialList.joinToString(", "), 8f, color = Color.DKGRAY)
            }
        }
        taxSummary(p, shop, e)
        p.space(6f)
        p.pair("Total Quantity", e.totalQty.q())
        p.pair("Taxable Amount", money(e.subtotal.rupees()))
        taxSplit(e).forEach { (k, v) -> p.pair(k, money(v)) }
        if (e.discount > Paise.ZERO) p.pair("Discount", "- " + money(e.discount.rupees()))
        if (e.charges > Paise.ZERO) p.pair("Extra Charges", money(e.charges.rupees()))
        if (e.pointsUsed > 0) p.pair("Loyalty points used", e.pointsUsed.q())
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
            p.pair("Balance Due", money(e.due.rupees()), 10f, bold = true)
            shop.billBalance(e)?.let { (before, total) ->
                p.pair("Previous Balance", dueText(before, english = true))
                p.pair("Total Due", dueText(total, english = true), 11f, bold = true)
            }
        }
    }
    if (e.remark.isNotBlank()) {
        p.space(6f)
        p.text("Remark: ${e.remark}", 9f)
    }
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
    termsBlock(p, s, e)
    p.space(16f)
    if (s.billFooter.isNotBlank()) p.text(s.billFooter, 9f, align = Paint.Align.CENTER, color = Color.DKGRAY)
    p.text("For ${s.businessName.ifBlank { "My Business" }}", 9f, align = Paint.Align.RIGHT)
    runCatching { Photos.load(SIGNATURE, 400) }.getOrNull()?.let { sig ->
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
