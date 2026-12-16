package com.stockbook.app.ui

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockbook.app.R
import com.stockbook.app.util.shownLanguage

// A1 and A2 of docs/ROAD_TO_10_UI.md: the only text sizes, spaces and icon sizes in the app. A screen names one of
// these and never writes its own number; DesignRulesTest fails the build on a literal `.sp` outside this file.

/**
 * Inter (SIL Open Font License, assets/inter-OFL.txt), one variable font file for every weight. It is inside the app,
 * so the first screen never waits for a download and never changes its look after opening. Letters Inter does not
 * have (Hindi, Tamil, Malayalam and the other Indian scripts) come from the phone's own fonts: Noto Sans on Android,
 * which matches Inter's height and weight, with nothing to download.
 */
val Inter = FontFamily(
    Font(R.font.inter, FontWeight.Normal),
    Font(R.font.inter, FontWeight.Medium),
    Font(R.font.inter, FontWeight.SemiBold),
    Font(R.font.inter, FontWeight.Bold),
)

/**
 * The type scale: nine styles, each with its size, line height, weight and letter spacing. Every digit has the same
 * width ("tnum"), so money and quantities line up in lists and bills.
 *
 * Indian scripts get lines about 15% taller: their vowel signs above and below the letters were cut off at the
 * English line heights. The styles follow the language the screens are shown in.
 */
object SbType {
    /** The one big amount on a screen: "Sales today", a bill's grand total. */
    val Display: TextStyle get() = scale().display

    /** The largest heading: a screen's main number or name. */
    val H1: TextStyle get() = scale().h1

    /** Screen titles and card headings. */
    val H2: TextStyle get() = scale().h2

    /** Row titles, amounts in lists, dialog titles. */
    val Title: TextStyle get() = scale().title

    /** Normal text. */
    val Body: TextStyle get() = scale().body

    /** Secondary lines under a row title. */
    val BodySmall: TextStyle get() = scale().bodySmall

    /** Buttons and tabs. */
    val Label: TextStyle get() = scale().label

    /** Notes, hints, chart labels and the smallest words on a screen. */
    val Caption: TextStyle get() = scale().caption

    /** An amount in a row: semibold with even digits. */
    val Number: TextStyle get() = scale().number

    /**
     * Text that may not fit (a long shop name, an amount in a narrow column) shrinks step by step down to 60% of
     * [style]'s size instead of being cut off.
     */
    fun fit(style: TextStyle): TextAutoSize =
        TextAutoSize.StepBased(minFontSize = style.fontSize * MIN_FIT, maxFontSize = style.fontSize, stepSize = 0.5.sp)

    private const val MIN_FIT = 0.6f

    private val latin = Scale(lineFactor = 1f)
    private val indic = Scale(lineFactor = 1.15f)

    private fun scale(): Scale = if (shownLanguage() == "en") latin else indic

    /** The Material styles built from the scale, so Material's own parts (top bars, dialogs, tabs) match it. */
    fun material(): Typography = scale().material
}

private class Scale(private val lineFactor: Float) {
    private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
        fontFamily = Inter,
        fontSize = size.sp,
        lineHeight = (line * lineFactor).sp,
        fontWeight = weight,
        letterSpacing = tracking.sp,
        fontFeatureSettings = "tnum",
        // Even space above and below, never trimmed: tall Indian vowel signs and ₹ stay inside the line.
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )

    val display = style(size = 34, line = 40, weight = FontWeight.Bold, tracking = -0.6)
    val h1 = style(size = 26, line = 32, weight = FontWeight.Bold, tracking = -0.5)
    val h2 = style(size = 20, line = 26, weight = FontWeight.Bold, tracking = -0.3)
    val title = style(size = 17, line = 22, weight = FontWeight.SemiBold, tracking = -0.1)
    val body = style(size = 16, line = 22, weight = FontWeight.Normal)
    val bodySmall = style(size = 13, line = 18, weight = FontWeight.Normal)
    val label = style(size = 15, line = 20, weight = FontWeight.SemiBold)
    val caption = style(size = 12, line = 16, weight = FontWeight.Normal)
    val number = style(size = 16, line = 22, weight = FontWeight.SemiBold)

    val material = Typography(
        displayLarge = display,
        displayMedium = display,
        displaySmall = display,
        headlineLarge = h1,
        headlineMedium = h1,
        headlineSmall = h2,
        titleLarge = h2,
        titleMedium = title,
        titleSmall = label,
        bodyLarge = body,
        bodyMedium = bodySmall,
        bodySmall = caption,
        labelLarge = label,
        labelMedium = caption.copy(fontWeight = FontWeight.Medium),
        labelSmall = caption,
    )
}

/** A1: the spaces between and inside things, on a 4 dp grid. */
object Space {
    val Xs = 4.dp
    val S = 8.dp
    val M = 12.dp
    val L = 16.dp
    val Xl = 20.dp
    val Xxl = 24.dp
    val Xxxl = 32.dp
    val Huge = 40.dp

    /** Left and right edge of a screen. */
    val Screen = L

    /** Inside a card. */
    val Card = L

    /** Between two cards. */
    val Gap = M

    /** Room under the last row of a list, so the floating button never covers it. */
    val UnderFab = 96.dp

    /** Where a row's words start after a tick box or icon, so the lines under it line up with them. */
    val Indent = 48.dp

    /** A message that drops in below the top bar. */
    val BelowTopBar = 72.dp
}

/** A1: the four icon sizes. */
object IconSize {
    val Small = 16.dp
    val Medium = 20.dp
    val Large = 24.dp

    /** The icon box of a quick-action tile or a list row's leading badge. */
    val Tile = 40.dp
}

/** A1: shadows. Flat with hairline borders by default; one raised level for bars and sheets, one for the main button. */
object Elevation {
    val Flat = 0.dp
    val Raised = 3.dp
    val Fab = 6.dp
}
