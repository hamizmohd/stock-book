@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.THEME_DARK
import com.stockbook.app.data.THEME_LIGHT
import com.stockbook.app.util.Display
import com.stockbook.app.util.Period
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.localToUtcPick
import com.stockbook.app.util.startOfDay
import com.stockbook.app.util.t
import com.stockbook.app.util.utcPickToLocal

// ---------- theme: "the modern bahi-khata" ----------
// Deep indigo ink and a marigold accent, from the red-and-gold ledger books Indian shops have always kept,
// on clean white pages. Green / red keep their money meaning (in / out); amounts use tabular digits so they line up.

/**
 * Whether the app shows its dark look (C17 in docs/QUALITY.md): the owner's choice in Settings > Appearance, or the
 * phone's own dark theme when it is "Follow phone". Every colour below follows it, on screens and in code outside
 * them. Changing the choice recomposes the screens (it is read from the settings); Android restarts the screen when
 * the phone's dark theme is switched.
 */
fun darkLook(): Boolean = when (Display.settings().theme) {
    THEME_DARK -> true

    THEME_LIGHT -> false

    else -> (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
}

/**
 * Each colour of the app in its light and dark look. The dark ones are lighter accents on a near-black page, chosen
 * so text still meets WCAG's 4.5:1 contrast on the page and on cards (AccessibilityTest checks both looks).
 */
private enum class Tone(val light: Long, val dark: Long) {
    INK(0xFF15172B, 0xFFE7E9F0),
    BRAND(0xFF3730A3, 0xFFA5ADFF),
    ON_BRAND(0xFFFFFFFF, 0xFF16183A),
    BRAND_DARK(0xFF1E1B4B, 0xFFD6DAFF),
    BRAND_SOFT(0xFFEEF0FF, 0xFF262A4D),
    MARIGOLD(0xFFF59E0B, 0xFFF5A524),
    MARIGOLD_SOFT(0xFFFFF4DB, 0xFF3A2E12),
    TEAL(0xFF0F9F8F, 0xFF2DD4BF),
    TEAL_SOFT(0xFFE2F6F3, 0xFF10302D),
    CARD_GRAY(0xFFF4F6F9, 0xFF1F222A),
    CHIP_GRAY(0xFFEEF0F3, 0xFF2A2E37),
    IN_GREEN(0xFF047857, 0xFF4ADE9B),
    IN_GREEN_SOFT(0xFFE3F6EE, 0xFF12301F),
    OUT_RED(0xFFC81E1E, 0xFFFF8A8A),
    OUT_RED_SOFT(0xFFFDE8E8, 0xFF3B1A1C),
    AMBER(0xFFB45309, 0xFFFBBF4D),
    SURFACE(0xFFFFFFFF, 0xFF15171D),
    TEXT_MUTED(0xFF5B6472, 0xFFA7AFBD),
    HAIRLINE(0xFFE5E7EB, 0xFF2E333D),
    ICON_MUTED(0xFF7B8494, 0xFF8E97A8),
    HANDLE_GRAY(0xFFD6D6D6, 0xFF4B515E),
    OUTLINE(0xFFCBCBCB, 0xFF4B515E),
    ;

    val color: Color get() = of(darkLook())

    fun of(dark: Boolean) = Color(if (dark) this.dark else light)
}

/** Main text colour (warm near-black, easier on the eyes than pure black; near-white in the dark look). */
val Ink: Color get() = Tone.INK.color

/** Brand ink: buttons, selected tabs and chips, links. */
val Brand: Color get() = Tone.BRAND.color

/** Text and icons on a [Brand] background: white, or dark navy on the dark look's lighter brand colour. */
val OnBrand: Color get() = Tone.ON_BRAND.color

/** Text on [BrandSoft]. */
val BrandDark: Color get() = Tone.BRAND_DARK.color

/** Very light indigo for selected chips and icon backgrounds. */
val BrandSoft: Color get() = Tone.BRAND_SOFT.color

/** Marigold accent: highlights, "needs attention", the signature underline. */
val Marigold: Color get() = Tone.MARIGOLD.color

val MarigoldSoft: Color get() = Tone.MARIGOLD_SOFT.color

/** Calm teal for money received. */
val Teal: Color get() = Tone.TEAL.color

val TealSoft: Color get() = Tone.TEAL_SOFT.color

/** Light grey used for tiles and list cards. */
val CardGray: Color get() = Tone.CARD_GRAY.color

/** Neutral grey for unselected pills. */
val ChipGray: Color get() = Tone.CHIP_GRAY.color

// Money in / out and warnings are read as text, so they meet WCAG's 4.5:1 contrast on the page and on CardGray in
// both looks (AccessibilityTest checks it). The earlier, lighter shades were 3.4:1 (green), 4.4:1 (red on grey) and
// 3.5:1 (amber).
val InGreen: Color get() = Tone.IN_GREEN.color

val InGreenSoft: Color get() = Tone.IN_GREEN_SOFT.color

val OutRed: Color get() = Tone.OUT_RED.color

val OutRedSoft: Color get() = Tone.OUT_RED_SOFT.color

val Amber: Color get() = Tone.AMBER.color

/** Screen and card background: white, or near-black in the dark look. */
val Surface2: Color get() = Tone.SURFACE.color

val TextMuted: Color get() = Tone.TEXT_MUTED.color

val Hairline: Color get() = Tone.HAIRLINE.color

/** Unselected tab icons/labels and quiet chevrons. */
val IconMuted: Color get() = Tone.ICON_MUTED.color

/** Bottom-sheet drag handle. */
val HandleGray: Color get() = Tone.HANDLE_GRAY.color

// The big blue areas (the Today card, the PIN screen) keep their deep indigo in both looks, with white text on them.

/**
 * A4: eight soft tones for letter avatars. A name always gets the same one (from a hash of the name), so
 * "Balaji Distributors" and "Basmati Rice" no longer look alike. Letters meet 4.5:1 on their tone in both looks.
 */
private enum class AvatarTone(val ink: Tone2, val soft: Tone2) {
    INDIGO(Tone2(0xFF3730A3, 0xFFA5ADFF), Tone2(0xFFEEF0FF, 0xFF262A4D)),
    TEAL(Tone2(0xFF0F766E, 0xFF5EEAD4), Tone2(0xFFE0F5F2, 0xFF0F2F2C)),
    GREEN(Tone2(0xFF166534, 0xFF86EFAC), Tone2(0xFFE5F6EA, 0xFF12301F)),
    AMBER(Tone2(0xFF9A4A07, 0xFFFCD34D), Tone2(0xFFFFF1DC, 0xFF3A2E12)),
    ROSE(Tone2(0xFFBE123C, 0xFFFDA4AF), Tone2(0xFFFDE7EC, 0xFF3B1A22)),
    VIOLET(Tone2(0xFF6D28D9, 0xFFC4B5FD), Tone2(0xFFF0E9FE, 0xFF2A1F45)),
    SKY(Tone2(0xFF0369A1, 0xFF7DD3FC), Tone2(0xFFE2F2FB, 0xFF0F2A3A)),
    SLATE(Tone2(0xFF475569, 0xFFCBD5E1), Tone2(0xFFEDF0F4, 0xFF262B33)),
}

/** A colour in its light and dark look (for sets of colours, such as [AvatarTone]). */
private class Tone2(val light: Long, val dark: Long) {
    fun of(dark: Boolean) = Color(if (dark) this.dark else light)
}

/** The letter colour and background of [name]'s avatar: always the same pair for the same name. */
fun avatarColors(name: String): Pair<Color, Color> {
    val tones = AvatarTone.entries
    val tone = tones[Math.floorMod(name.trim().lowercase().hashCode(), tones.size)]
    val dark = darkLook()
    return tone.ink.of(dark) to tone.soft.of(dark)
}

/** Every avatar letter colour on its background, light and dark, for AccessibilityTest. */
internal fun avatarPairsForTest(): List<Pair<Color, Color>> =
    AvatarTone.entries.flatMap { listOf(it.ink.of(false) to it.soft.of(false), it.ink.of(true) to it.soft.of(true)) }

/** Background of the PIN screen and the start of the Today card. */
val HeroBlue = Color(0xFF3730A3)

/** The end of the Today card's colour. */
val HeroBlueDeep = Color(0xFF1E1B4B)

/** Error text shown on the blue lock screen (readable on [HeroBlue]). */
val OnBrandError = Color(0xFFFFCDD2)

/** Money in and money out on the Today card (readable on [HeroBlue]). */
val OnHeroIn = Color(0xFF8BF0C7)

/** See [OnHeroIn]. */
val OnHeroOut = Color(0xFFFFB4B4)

/** The small dark note at the bottom while a file is being made; the same in both looks, like a toast. */
val NoticeDark = Color(0xFF263238)

private fun scheme(dark: Boolean): ColorScheme {
    fun c(t: Tone) = t.of(dark)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = c(Tone.BRAND),
        onPrimary = c(Tone.ON_BRAND),
        primaryContainer = c(Tone.BRAND_SOFT),
        onPrimaryContainer = c(Tone.BRAND_DARK),
        secondary = c(Tone.BRAND),
        onSecondary = c(Tone.ON_BRAND),
        secondaryContainer = c(Tone.BRAND_SOFT),
        onSecondaryContainer = c(Tone.BRAND_DARK),
        tertiary = c(Tone.BRAND),
        background = c(Tone.SURFACE),
        onBackground = c(Tone.INK),
        surface = c(Tone.SURFACE),
        onSurface = c(Tone.INK),
        surfaceVariant = c(Tone.CARD_GRAY),
        onSurfaceVariant = c(Tone.TEXT_MUTED),
        surfaceTint = c(Tone.SURFACE),
        surfaceContainerLowest = c(Tone.SURFACE),
        surfaceContainerLow = c(Tone.SURFACE),
        // Dialogs, menus and sheets: a step lighter than the page in the dark look, so they stand out from it.
        surfaceContainer = c(if (dark) Tone.CARD_GRAY else Tone.SURFACE),
        surfaceContainerHigh = c(if (dark) Tone.CARD_GRAY else Tone.SURFACE),
        surfaceContainerHighest = c(Tone.CARD_GRAY),
        outline = c(Tone.OUTLINE),
        outlineVariant = c(Tone.HAIRLINE),
        error = c(Tone.OUT_RED),
        inverseSurface = c(Tone.INK),
        inverseOnSurface = c(Tone.SURFACE),
    )
}

private val lightScheme = scheme(false)
private val darkScheme = scheme(true)

/**
 * P4 and A1: the corner sizes. Everything rounded in the app uses one of three radii (8, 14 and 22 dp) or a full
 * circle.
 */
object Corners {
    /** Small badges such as "To pay". */
    val Tag = RoundedCornerShape(8.dp)

    /** Chips, text boxes, menus, photos, banners and small tiles. */
    val Small = RoundedCornerShape(8.dp)

    /** Cards and list rows. */
    val Card = RoundedCornerShape(14.dp)

    /** Dialogs, the hero card on Home, and the top of a bottom sheet. */
    val Panel = RoundedCornerShape(22.dp)

    /** Fully round ends: the search box. */
    val Pill: Shape = CircleShape

    /** A bottom sheet: rounded on top only. */
    val Sheet = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
}

// Material's own parts take their corners from here, so text boxes, menus, dialogs and sheets match [Corners].
private val shapes = Shapes(
    extraSmall = Corners.Small,
    small = Corners.Small,
    medium = Corners.Card,
    large = Corners.Panel,
    extraLarge = Corners.Panel,
)

/** A white card with a hairline border: the standard surface for grouped content ([Corners.Panel] for Home's). */
fun Modifier.softCard(shape: Shape = Corners.Card): Modifier =
    clip(shape).background(Surface2).border(1.dp, Hairline, shape)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = darkLook()
    // The phone's bars follow the look: dark clock and icons on the light look, light ones on the dark look, and the
    // window behind the navigation bar in the page colour. Set as the screen is put together (before a screen inside
    // it, such as the blue PIN screen, sets its own), not afterwards, so it never overrides that screen.
    val view = LocalView.current
    DisposableEffect(dark) {
        (view.context as? ComponentActivity)?.let { a ->
            val page = Tone.SURFACE.of(dark).toArgb()
            a.window.setBackgroundDrawable(ColorDrawable(page))
            val clear = android.graphics.Color.TRANSPARENT
            a.enableEdgeToEdge(
                statusBarStyle = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear),
                navigationBarStyle = if (dark) SystemBarStyle.dark(page) else SystemBarStyle.light(page, page),
            )
        }
        onDispose {}
    }
    // Read once per screen start: the phone's "Remove animations" setting (A3), so every animation can keep still.
    val still = remember(view) { reducedMotion(view.context) }
    MaterialTheme(
        colorScheme = if (dark) darkScheme else lightScheme,
        shapes = shapes,
        typography = SbType.material(),
    ) {
        CompositionLocalProvider(LocalReducedMotion provides still, content = content)
    }
}

/**
 * The colour of a kind of entry, the same on every screen: sales and money coming in green, purchases and payments
 * to suppliers orange, expenses and returns red, stock taken in green and out red, transfers blue.
 */
fun typeColor(t: EntryType): Color = when (t) {
    EntryType.SALE, EntryType.SALES_ORDER, EntryType.QUOTATION, EntryType.DELIVERY_CHALLAN,
    EntryType.CHALLAN_BILLED, EntryType.PAYMENT_IN, EntryType.INCOME, EntryType.STOCK_IN,
    EntryType.OLD_RECEIVABLE,
    -> InGreen

    EntryType.PURCHASE, EntryType.PURCHASE_ORDER, EntryType.PAYMENT_OUT, EntryType.PURCHASE_RETURN,
    EntryType.OLD_PAYABLE,
    -> Amber

    EntryType.EXPENSE, EntryType.SALES_RETURN, EntryType.STOCK_OUT -> OutRed

    EntryType.TRANSFER_IN, EntryType.TRANSFER_OUT, EntryType.CONTRA -> Brand
}

fun typeIcon(t: EntryType): ImageVector = when {
    t == EntryType.EXPENSE -> Icons.Default.MoneyOff
    t == EntryType.INCOME -> Icons.Default.Savings
    t == EntryType.CONTRA -> Icons.Default.SyncAlt
    t.isPayment -> Icons.Default.Payments
    t.isTransfer -> Icons.Default.SwapHoriz
    t.stockSign > 0 -> Icons.Default.SouthWest
    t.stockSign < 0 -> Icons.Default.NorthEast
    else -> Icons.Default.Description
}
