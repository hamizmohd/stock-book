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
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import com.stockbook.app.container
import com.stockbook.app.data.EntryType
import com.stockbook.app.util.Period
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.localToUtcPick
import com.stockbook.app.util.startOfDay
import com.stockbook.app.util.t
import com.stockbook.app.util.utcPickToLocal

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
                        tint = if (selected) OnBrand else Ink,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    if (p == Period.CUSTOM && period == Period.CUSTOM) {
                        "${from.dateStr()} - ${to.dateStr()}"
                    } else {
                        p.label
                    },
                    color = if (selected) OnBrand else Ink,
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

@Composable
fun SettingRow(
    icon: ImageVector,
    title: String,
    sub: String = "",
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    // While the Settings search has text, rows that don't match it stay out of the way.
    val q = LocalSettingsSearch.current
    if (q.isNotBlank() && !title.contains(q, true) && !sub.contains(q, true)) return
    LocalSettingsMatches.current?.let { shown ->
        DisposableEffect(title) {
            shown += title
            onDispose { shown -= title }
        }
    }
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
    val app = LocalContext.current.container
    val shop = app.shop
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
                t(shop.currentStore.name),
                fontSize = 13.sp,
                color = BrandDark,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp), tint = Brand)
        }
        DropdownMenu(expanded = open, onDismissRequest = {
            open = false
        }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, shape = Corners.Small) {
            shop.stores.forEach { s ->
                DropdownMenuItem(
                    text = {
                        Text(s.name, fontWeight = if (s.id == shop.storeId) FontWeight.Bold else FontWeight.Normal)
                    },
                    leadingIcon = { if (s.id == shop.storeId) Icon(Icons.Default.Check, null, tint = Brand) },
                    onClick = {
                        app.settings.selectStore(s.id)
                        open = false
                    },
                )
            }
            HorizontalDivider(color = Hairline)
            DropdownMenuItem(
                text = {
                    Text(t("Add / manage stores"))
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

/** What is typed in the Settings search; empty everywhere else. */
val LocalSettingsSearch = compositionLocalOf { "" }

/** The titles of the Settings rows now shown, so the Settings tab can say when a search matches none. */
val LocalSettingsMatches = compositionLocalOf<MutableSet<String>?> { null }
