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

// The bill designs and their colours and fonts (H2: was part of Pdf.kt).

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

internal val SERIF_BOLD: Typeface by lazy { Typeface.create(Typeface.SERIF, Typeface.BOLD) }
internal val SERIF: Typeface by lazy { Typeface.create(Typeface.SERIF, Typeface.NORMAL) }

const val LOGO = "_logo"
const val SIGNATURE = "_signature"
internal val BRAND: Int get() = Color.rgb(26, 86, 219)
