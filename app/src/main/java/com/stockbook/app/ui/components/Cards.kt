@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.composed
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

/** Round holder with the first letter of a name, in that name's own tone ([avatarColors]). */
@Composable
fun LetterChip(name: String, shape: Shape = CircleShape) {
    val (ink, soft) = avatarColors(name)
    Box(Modifier.size(AVATAR.dp).background(soft, shape), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = ink, fontWeight = FontWeight.Bold, style = SbType.Title)
    }
}

/**
 * White rounded tile with a hairline border, used for list rows (same surface as [softCard]). A tappable row shrinks
 * slightly while pressed (A3).
 */
fun Modifier.listCard(onClick: (() -> Unit)?): Modifier = this
    .fillMaxWidth()
    .padding(horizontal = Space.Screen, vertical = Space.Xs)
    .then(if (onClick != null) Modifier.pressedCard(onClick) else Modifier.softCard())
    .padding(horizontal = Space.Card, vertical = Space.M)

private fun Modifier.pressedCard(onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    pressScale(source).softCard().clickable(source, LocalIndication.current, onClick = onClick)
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    if (LocalSettingsSearch.current.isNotBlank()) return // headings would only split up the search results
    Row(
        modifier.fillMaxWidth().padding(start = Space.Xl, end = Space.S, top = Space.Xl, bottom = Space.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            fontWeight = FontWeight.Bold,
            style = SbType.H2,
            color = Ink,
            modifier = Modifier.weight(1f),
        )
        trailing()
    }
}

@Composable
fun InfoCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.softCard().padding(Space.L), content = content)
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
                Spacer(Modifier.width(Space.S))
            }
            Text(label, style = SbType.BodySmall, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(Space.S))
        Text(
            value,
            fontWeight = FontWeight.Bold,
            style = SbType.H2,
            color = if (color == Color.Unspecified) Ink else color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A one-line amount that shrinks its font (down to 60%) instead of wrapping or being cut off, so big numbers like
 * ₹1,23,45,678.00 stay readable on small phones. The size is picked in the same layout pass, so it never flickers.
 */
@Composable
fun AmountText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = SbType.Title,
    color: Color = Ink,
    fontWeight: FontWeight = FontWeight.Bold,
    textAlign: TextAlign? = null,
) {
    // One layout pass that picks the largest size that fits (it was several passes, hidden until the last one).
    Text(
        text,
        modifier,
        color = color,
        style = style,
        fontWeight = fontWeight,
        textAlign = textAlign,
        maxLines = 1,
        softWrap = false,
        autoSize = SbType.fit(style),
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
        style = SbType.Caption,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.background(color.copy(alpha = .1f), Corners.Tag)
            .padding(horizontal = Space.Xs, vertical = 2.dp),
    )
}

@Composable
fun EmptyState(icon: ImageVector, title: String, hint: String = "", action: Pair<String, () -> Unit>? = null) {
    Column(Modifier.fillMaxWidth().padding(Space.Huge), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(80.dp).background(BrandSoft, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(36.dp), tint = Brand)
        }
        Spacer(Modifier.height(Space.L))
        Text(title, fontWeight = FontWeight.Bold, style = SbType.Title, color = Ink, textAlign = TextAlign.Center)
        if (hint.isNotEmpty()) {
            Text(
                hint,
                color = TextMuted,
                style = SbType.BodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Space.Xs),
            )
        }
        // An empty list says what to do first, with the button right there.
        action?.let { (label, onClick) ->
            Spacer(Modifier.height(Space.L))
            Button(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) { Text(label) }
        }
    }
}
