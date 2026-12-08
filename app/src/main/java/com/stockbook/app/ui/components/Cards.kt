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

// ---------- building blocks ----------

/**
 * Round icon holder. Grey on white screens; pass [bg] = White when it sits on a grey card. [description] is what
 * TalkBack reads when the icon itself means something (such as "Current").
 */
@Composable
fun IconChip(
    icon: ImageVector,
    tint: Color = Brand,
    size: Int = 40,
    shape: Shape = CircleShape,
    bg: Color? = null,
    description: String? = null,
) {
    Box(Modifier.size(size.dp).background(bg ?: tint.copy(alpha = .12f), shape), contentAlignment = Alignment.Center) {
        Icon(icon, description, tint = tint, modifier = Modifier.size((size * 0.5f).dp))
    }
}

/** Round holder with the first letter of a name. */
@Composable
fun LetterChip(name: String, tint: Color = Brand, shape: Shape = CircleShape, bg: Color = tint.copy(alpha = .12f)) {
    Box(Modifier.size(44.dp).background(bg, shape), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = tint, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}

/** White rounded tile with a hairline border, used for list rows (same surface as [softCard]). */
fun Modifier.listCard(onClick: (() -> Unit)?): Modifier = this
    .fillMaxWidth()
    .padding(horizontal = 16.dp, vertical = 4.dp)
    .softCard()
    .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    .padding(horizontal = 14.dp, vertical = 14.dp)

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    if (LocalSettingsSearch.current.isNotBlank()) return // headings would only split up the search results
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
    Column(modifier.softCard().padding(16.dp), content = content)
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
            if (r.didOverflowWidth && size.value > fontSize.value * 0.6f) {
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
        Box(Modifier.widthIn(max = 720.dp).fillMaxSize().background(Surface2)) { content() }
    }
}

@Composable
fun TagBadge(text: String, color: Color) {
    Text(
        text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.background(color.copy(alpha = .1f), Corners.Tag)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
fun EmptyState(icon: ImageVector, title: String, hint: String = "", action: Pair<String, () -> Unit>? = null) {
    Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(80.dp).background(BrandSoft, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(36.dp), tint = Brand)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink, textAlign = TextAlign.Center)
        if (hint.isNotEmpty()) {
            Text(
                hint,
                color = TextMuted,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        // An empty list says what to do first, with the button right there.
        action?.let { (label, onClick) ->
            Spacer(Modifier.height(16.dp))
            Button(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) { Text(label) }
        }
    }
}
