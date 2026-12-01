@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.stockbook.app.data.EntryType
import com.stockbook.app.util.Period
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.localToUtcPick
import com.stockbook.app.util.startOfDay
import com.stockbook.app.util.t
import com.stockbook.app.util.utcPickToLocal

// ---------- theme: "the modern bahi-khata" ----------
// Deep indigo ink and a marigold accent, from the red-and-gold ledger books Indian shops have always kept,
// on clean white pages. Green / red keep their money meaning (in / out); amounts use tabular digits so they line up.

/** Main text colour (warm near-black, easier on the eyes than pure black). */
val Ink = Color(0xFF15172B)

/** Brand ink: buttons, selected tabs, the Today card. */
val Brand = Color(0xFF3730A3)

val BrandDark = Color(0xFF1E1B4B)

/** Very light indigo for selected chips and icon backgrounds. */
val BrandSoft = Color(0xFFEEF0FF)

/** Marigold accent: highlights, "needs attention", the signature underline. */
val Marigold = Color(0xFFF59E0B)

val MarigoldSoft = Color(0xFFFFF4DB)

/** Calm teal for money received. */
val Teal = Color(0xFF0F9F8F)

val TealSoft = Color(0xFFE2F6F3)

/** Light grey used for tiles and list cards. */
val CardGray = Color(0xFFF4F6F9)

/** Neutral grey for unselected pills. */
val ChipGray = Color(0xFFEEF0F3)

// Money in / out and warnings are read as text, so they meet WCAG's 4.5:1 contrast on white and on CardGray
// (AccessibilityTest checks it). The earlier, lighter shades were 3.4:1 (green), 4.4:1 (red on grey) and 3.5:1 (amber).
val InGreen = Color(0xFF047857)

val InGreenSoft = Color(0xFFE3F6EE)

val OutRed = Color(0xFFC81E1E)

val OutRedSoft = Color(0xFFFDE8E8)

val Amber = Color(0xFFB45309)

/** Screen background. */
val Surface2 = Color.White

val TextMuted = Color(0xFF5B6472)

val Hairline = Color(0xFFE5E7EB)

/** Unselected tab icons/labels and quiet chevrons. */
val IconMuted = Color(0xFF7B8494)

/** Bottom-sheet drag handle. */
val HandleGray = Color(0xFFD6D6D6)

/** Error text shown on the blue lock screen (readable on Brand). */
val OnBrandError = Color(0xFFFFCDD2)

private val scheme = lightColorScheme(
    primary = Brand,
    onPrimary = Color.White,
    primaryContainer = BrandSoft,
    onPrimaryContainer = BrandDark,
    secondary = Brand,
    onSecondary = Color.White,
    secondaryContainer = BrandSoft,
    onSecondaryContainer = BrandDark,
    tertiary = Brand,
    background = Color.White,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = CardGray,
    onSurfaceVariant = TextMuted,
    surfaceTint = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = CardGray,
    outline = Color(0xFFCBCBCB),
    outlineVariant = Hairline,
    error = OutRed,
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    // Dialogs and sheets: one corner size everywhere (some dialogs set 20 dp themselves).
    extraLarge = RoundedCornerShape(20.dp),
)

/** A white card with a hairline border: the standard surface for grouped content. */
fun Modifier.softCard(radius: Int = 20): Modifier =
    clip(RoundedCornerShape(radius.dp)).background(Color.White).border(1.dp, Hairline, RoundedCornerShape(radius.dp))

private val typography = Typography().let { t ->
    // "tnum": every digit has the same width, so money and quantities line up in lists and bills.
    fun TextStyle.ledger() = copy(fontFeatureSettings = "tnum")
    t.copy(
        displaySmall = t.displaySmall.ledger(),
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp).ledger(),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp).ledger(),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp).ledger(),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp).ledger(),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold).ledger(),
        titleSmall = t.titleSmall.ledger(),
        bodyLarge = t.bodyLarge.ledger(),
        bodyMedium = t.bodyMedium.ledger(),
        bodySmall = t.bodySmall.ledger(),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp).ledger(),
        labelMedium = t.labelMedium.ledger(),
        labelSmall = t.labelSmall.ledger(),
    )
}

@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = scheme, shapes = shapes, typography = typography, content = content)

/**
 * The colour of a kind of entry, the same on every screen: sales and money coming in green, purchases and payments
 * to suppliers orange, expenses and returns red, stock taken in green and out red, transfers blue.
 */
fun typeColor(t: EntryType): Color = when (t) {
    EntryType.SALE, EntryType.SALES_ORDER, EntryType.QUOTATION, EntryType.DELIVERY_CHALLAN,
    EntryType.CHALLAN_BILLED, EntryType.PAYMENT_IN, EntryType.INCOME, EntryType.STOCK_IN,
    -> InGreen

    EntryType.PURCHASE, EntryType.PURCHASE_ORDER, EntryType.PAYMENT_OUT, EntryType.PURCHASE_RETURN -> Amber

    EntryType.EXPENSE, EntryType.SALES_RETURN, EntryType.STOCK_OUT -> OutRed

    EntryType.TRANSFER_IN, EntryType.TRANSFER_OUT, EntryType.CONTRA -> Brand
}

/** The light background behind an entry kind's icon ([typeColor]). */
fun typeSoftColor(t: EntryType): Color = when (typeColor(t)) {
    InGreen -> InGreenSoft
    Amber -> MarigoldSoft
    OutRed -> OutRedSoft
    else -> BrandSoft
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
