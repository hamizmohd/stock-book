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
import com.stockbook.app.data.Db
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
val InGreen = Color(0xFF0E9F6E)
val InGreenSoft = Color(0xFFE3F6EE)
val OutRed = Color(0xFFE02424)
val OutRedSoft = Color(0xFFFDE8E8)
val Amber = Color(0xFFC27803)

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
    extraLarge = RoundedCornerShape(28.dp),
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

fun typeColor(t: EntryType): Color = when {
    t == EntryType.CONTRA -> Brand
    t.noItems -> if (t == EntryType.PAYMENT_IN || t == EntryType.INCOME) InGreen else OutRed
    t.stockSign > 0 -> InGreen
    t.stockSign < 0 -> OutRed
    else -> Amber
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

@Composable
private fun barColors() = TopAppBarDefaults.topAppBarColors(
    containerColor = Color.White,
    scrolledContainerColor = Color.White,
    titleContentColor = Ink,
    navigationIconContentColor = Ink,
    actionIconContentColor = Ink,
)

/**
 * Goes back one screen, but never past the home screen. A screen that is closing can ask to go back a second time
 * (deleting a bill closes the bill screen, and the closing screen then notices its bill is gone; or a quick double
 * tap on Back): without this check the home screen itself was removed and the app showed a blank white page.
 */
fun androidx.navigation.NavController.back() {
    if (previousBackStackEntry != null) popBackStack()
}

// ---------- building blocks ----------

/** Round icon holder. Grey on white screens; pass [bg] = White when it sits on a grey card. */
@Composable
fun IconChip(icon: ImageVector, tint: Color = Brand, size: Int = 40, shape: Shape = CircleShape, bg: Color? = null) {
    Box(Modifier.size(size.dp).background(bg ?: tint.copy(alpha = .12f), shape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size((size * 0.5f).dp))
    }
}

/** Round holder with the first letter of a name. */
@Composable
fun LetterChip(name: String, tint: Color = Brand, shape: Shape = CircleShape, bg: Color = Color.White) {
    Box(Modifier.size(44.dp).background(bg, shape), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = tint, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}

/** White rounded tile with a hairline border, used for list rows (same surface as [softCard]). */
fun Modifier.listCard(onClick: () -> Unit): Modifier = this
    .fillMaxWidth()
    .padding(horizontal = 16.dp, vertical = 4.dp)
    .softCard(16)
    .clickable(onClick = onClick)
    .padding(horizontal = 14.dp, vertical = 14.dp)

@Composable
fun BackBar(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = {
            Column {
                Text(
                    title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    letterSpacing = (-0.3).sp,
                )
                subtitle?.let { Text(it, fontSize = 13.sp, color = TextMuted, maxLines = 1) }
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.padding(start = 4.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
            }
        },
        actions = actions,
        colors = barColors(),
    )
}

@Composable
fun HomeBar(title: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(title = title, actions = actions, colors = barColors())
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 20.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            letterSpacing = (-0.3).sp,
            color = Ink,
            modifier = Modifier.weight(1f),
        )
        trailing()
    }
}

@Composable
fun InfoCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.softCard(16).padding(16.dp), content = content)
}

@Composable
fun StatBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    icon: ImageVector? = null,
) {
    InfoCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                IconChip(icon, if (color == Color.Unspecified) Brand else color, size = 30)
                Spacer(Modifier.width(8.dp))
            }
            Text(label, fontSize = 14.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            value,
            fontWeight = FontWeight.Bold,
            fontSize = 22.sp,
            letterSpacing = (-0.4).sp,
            color = if (color == Color.Unspecified) Ink else color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A one-line amount that shrinks its font (down to 60%) instead of wrapping or being cut off, so big numbers like
 * ₹1,23,45,678.00 stay readable on small phones. Drawing waits until the size is settled, so it never flickers.
 */
@Composable
fun AmountText(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 18.sp,
    color: Color = Ink,
    fontWeight: FontWeight = FontWeight.Bold,
    textAlign: TextAlign? = null,
) {
    var size by remember(text, fontSize) { mutableStateOf(fontSize) }
    var ready by remember(text, fontSize) { mutableStateOf(false) }
    Text(
        text,
        modifier.drawWithContent {
            if (ready) drawContent()
        },
        color = color, fontSize = size, fontWeight = fontWeight,
        textAlign = textAlign, maxLines = 1, softWrap = false,
        onTextLayout = { r ->
            if (r.didOverflowWidth &&
                size.value > fontSize.value * 0.6f
            ) {
                size = (size.value * 0.92f).sp
            } else {
                ready = true
            }
        },
    )
}

/**
 * Keeps screens at a comfortable reading width on tablets (centred, like a phone in landscape) instead of stretching
 * lists and forms edge to edge. On phones it changes nothing.
 */
@Composable
fun ReadableWidth(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Surface2), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 720.dp).fillMaxSize().background(Color.White)) { content() }
    }
}

@Composable
fun TagBadge(text: String, color: Color) {
    Text(
        text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.background(
            color.copy(alpha = .1f),
            RoundedCornerShape(4.dp),
        ).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
fun EmptyState(icon: ImageVector, title: String, hint: String = "") {
    Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(80.dp).background(BrandSoft, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(36.dp), tint = Brand)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink)
        if (hint.isNotEmpty()) Text(hint, color = TextMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    unfocusedContainerColor = CardGray,
    focusedContainerColor = Color.White,
    unfocusedBorderColor = Hairline,
    focusedBorderColor = Brand,
    focusedLabelColor = Brand,
    cursorColor = Brand,
    unfocusedLabelColor = TextMuted,
)

// Fills the width unless the caller passes its own modifier: every form in the app relies on that default.
@SuppressLint("ModifierParameter")
@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    number: Boolean = false,
    phone: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    trailing: @Composable (() -> Unit)? = null,
    error: String? = null,
    prefix: String? = null,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, modifier = modifier,
        singleLine = singleLine, minLines = minLines,
        keyboardOptions = KeyboardOptions(
            keyboardType = when {
                number -> KeyboardType.Decimal
                phone -> KeyboardType.Phone
                else -> KeyboardType.Text
            },
        ),
        trailingIcon = trailing, isError = error != null,
        supportingText = error?.let { { Text(it) } },
        prefix = prefix?.let { { Text(it) } },
        shape = RoundedCornerShape(10.dp),
        colors = fieldColors(),
    )
}

/** A read-only field that opens a picker when tapped. */
// Fills the width unless the caller passes its own modifier: every form in the app relies on that default.
@SuppressLint("ModifierParameter")
@Composable
fun PickField(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    Box(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { Icon(Icons.Default.KeyboardArrowDown, null) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            colors = fieldColors(),
        )
        // The tap layer carries the field's name and value so screen readers (TalkBack) can announce it.
        Box(
            Modifier.matchParentSize()
                .semantics { contentDescription = "$label: $value" }
                .clickable(onClick = onClick, role = Role.DropdownList),
        )
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String = "Delete",
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(text, color = TextMuted) },
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onDismiss()
            }) { Text(confirm, color = OutRed, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel"), color = Ink) } },
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
    )
}

@Composable
fun SearchBox(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    onScan: (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, placeholder = {
            Text(hint, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }, singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null, tint = TextMuted) },
        trailingIcon = {
            Row {
                if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, "Clear") }
                onScan?.let {
                    IconButton(onClick = it) { Icon(Icons.Default.QrCodeScanner, "Scan barcode", tint = Brand) }
                }
            }
        },
        shape = CircleShape,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = CardGray,
            focusedContainerColor = Color.White,
            unfocusedBorderColor = Hairline,
            focusedBorderColor = Brand,
            cursorColor = Brand,
        ),
        textStyle = TextStyle(fontSize = 16.sp, color = Ink, fontWeight = FontWeight.Medium),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Returns a function that launches the camera barcode scanner. */
@Composable
fun rememberScanner(onResult: (String) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let(onResult) }
    return {
        launcher.launch(
            ScanOptions().setPrompt("Scan item barcode").setBeepEnabled(true).setOrientationLocked(false),
        )
    }
}

@Composable
fun DatePick(initial: Long, onDismiss: () -> Unit, restrictPast: Boolean = false, onPick: (Long) -> Unit) {
    val today = localToUtcPick(System.currentTimeMillis())
    val state = rememberDatePickerState(
        initialSelectedDateMillis = localToUtcPick(initial),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = !restrictPast || utcTimeMillis >= today
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(utcPickToLocal(it, initial)) }
                onDismiss()
            }) { Text(t("OK")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    ) { DatePicker(state) }
}

/** Period filter chips with a custom date range option. */
@Composable
fun PeriodBar(
    period: Period,
    from: Long,
    to: Long,
    onChange: (Period, Long, Long) -> Unit,
    options: List<Period> =
        listOf(Period.TODAY, Period.WEEK, Period.MONTH, Period.LAST_MONTH, Period.YEAR, Period.ALL, Period.CUSTOM),
) {
    var pickFrom by remember { mutableStateOf(false) }
    var pickTo by remember { mutableStateOf<Long?>(null) }
    Row(
        Modifier.fillMaxWidth().horizontalScrollCompat().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { p ->
            val selected = p == period
            Row(
                Modifier.height(40.dp).clip(CircleShape).background(if (selected) Brand else ChipGray)
                    .clickable { if (p == Period.CUSTOM) pickFrom = true else onChange(p, from, to) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (p == Period.CUSTOM) {
                    Icon(
                        Icons.Default.CalendarToday,
                        null,
                        Modifier.size(15.dp),
                        tint = if (selected) Color.White else Ink,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    if (p == Period.CUSTOM &&
                        period == Period.CUSTOM
                    ) {
                        "${from.dateStr()} - ${to.dateStr()}"
                    } else {
                        p.label
                    },
                    color = if (selected) Color.White else Ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
    if (pickFrom) DatePick(from, { pickFrom = false }) { f -> pickTo = f }
    pickTo?.let { f ->
        DatePick(maxOf(f, to), { pickTo = null }) { t -> onChange(Period.CUSTOM, startOfDay(f), maxOf(t, f)) }
    }
}

@Composable
fun Modifier.horizontalScrollCompat(): Modifier = this.then(Modifier.horizontalScroll(rememberScrollState()))

/** Searchable single-choice list dialog. */
@Composable
fun <T> PickerDialog(
    title: String,
    options: List<T>,
    label: (T) -> String,
    sub: (T) -> String = { "" },
    onDismiss: () -> Unit,
    onAddNew: (() -> Unit)? = null,
    addLabel: String = "Add New",
    onPick: (T) -> Unit,
) {
    var q by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
        text = {
            Column {
                if (options.size > 6) SearchBox(q, { q = it }, t("Search"))
                onAddNew?.let {
                    TextButton(onClick = {
                        onDismiss()
                        it()
                    }) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(4.dp))
                        Text(addLabel)
                    }
                }
                val filtered = options.filter {
                    q.isBlank() || label(it).contains(q, true) || sub(it).contains(q, true)
                }
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(filtered) { o ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                onPick(o)
                                onDismiss()
                            }
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                        ) {
                            Text(label(o), fontWeight = FontWeight.SemiBold, color = Ink)
                            val s = sub(o)
                            if (s.isNotEmpty()) Text(s, fontSize = 13.sp, color = TextMuted)
                        }
                        HorizontalDivider(color = Hairline)
                    }
                }
                if (filtered.isEmpty()) Text(t("Nothing found"), color = TextMuted, modifier = Modifier.padding(8.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t("Close")) } },
    )
}

@Composable
fun MenuButton(content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "More") }
        DropdownMenu(expanded = open, onDismissRequest = {
            open = false
        }, containerColor = Color.White, shape = RoundedCornerShape(12.dp)) {
            content { open = false }
        }
    }
}

@Composable
fun SettingRow(
    icon: ImageVector,
    title: String,
    sub: String = "",
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconChip(icon, Brand, size = 42)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Ink)
            if (sub.isNotEmpty()) Text(sub, fontSize = 13.sp, color = TextMuted)
        }
        trailing()
    }
}

@Composable
fun StoreSwitcher(onManage: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.padding(top = 4.dp).clip(CircleShape).background(BrandSoft).clickable { open = true }
                .padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Store, null, Modifier.size(15.dp), tint = Brand)
            Spacer(Modifier.width(5.dp))
            Text(
                Db.currentStore.name,
                fontSize = 13.sp,
                color = BrandDark,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp), tint = Brand)
        }
        DropdownMenu(expanded = open, onDismissRequest = {
            open = false
        }, containerColor = Color.White, shape = RoundedCornerShape(12.dp)) {
            Db.stores.forEach { s ->
                DropdownMenuItem(
                    text = {
                        Text(
                            s.name,
                            fontWeight = if (s.id ==
                                Db.storeId
                            ) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                        )
                    },
                    leadingIcon = { if (s.id == Db.storeId) Icon(Icons.Default.Check, null, tint = Brand) },
                    onClick = {
                        Db.selectStore(s.id)
                        open = false
                    },
                )
            }
            HorizontalDivider(color = Hairline)
            DropdownMenuItem(
                text = {
                    Text(t("Add / Manage Stores"))
                },
                leadingIcon = { Icon(Icons.Default.Settings, null) },
                onClick = {
                    open = false
                    onManage()
                },
            )
        }
    }
}
