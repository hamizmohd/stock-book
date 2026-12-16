package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// P4 "one design": the single set of corners, rows, banners and buttons every screen uses. A screen never picks its own
// corner size, colour or button style; DesignRulesTest fails the build when one does.

/** A coloured strip across the screen that tells the owner something (bills on hold, demo shop, a tip). */
fun Modifier.banner(color: Color): Modifier = fillMaxWidth().clip(Corners.Small).background(color)

/**
 * One row of a list screen: the same white tile as the Items, Parties and Entries lists. [leading] is an icon or
 * badge, [trailing] an amount, switch or buttons. Without [onClick] the row is not tappable.
 */
@Composable
fun ListRow(
    headline: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    headlineColor: Color = Ink,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(modifier.listCard(onClick), verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(Space.M))
        }
        Column(Modifier.weight(1f)) {
            Text(
                headline,
                fontWeight = FontWeight.SemiBold,
                color = headlineColor,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (!supporting.isNullOrBlank()) Text(supporting, style = SbType.Caption, color = TextMuted)
        }
        if (trailing != null) {
            Spacer(Modifier.width(Space.S))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.Xs),
            ) {
                trailing()
            }
        }
    }
}

/**
 * The one "Add …" (or main action) button floating at the bottom of a list screen. While [busy], it shows a small
 * spinner in place of the icon.
 */
@Composable
fun AddFab(label: String, icon: ImageVector, busy: Boolean = false, onClick: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        // TalkBack reads this even while the button is still growing in and its words aren't shown yet.
        modifier = Modifier.semantics { contentDescription = label },
        icon = {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), color = OnBrand, strokeWidth = 2.dp)
            } else {
                Icon(icon, null)
            }
        },
        text = { Text(label) },
        containerColor = Brand,
        contentColor = OnBrand,
        shape = CircleShape,
    )
}

/**
 * A full button in one of the money colours: green for money or stock coming in, red for going out, or a bill type's
 * own colour. Every other button is the plain brand one.
 */
@Composable
fun ToneButton(
    onClick: () -> Unit,
    color: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = OnBrand),
        contentPadding = contentPadding,
        content = content,
    )
}

/**
 * Makes a whole row one checkbox: a tap anywhere on it ticks, and TalkBack reads the row's words with "ticked" or
 * "not ticked". Put `Checkbox(checked, null)` inside, so the little box is only the picture of the tick.
 */
fun Modifier.checkRow(checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit): Modifier =
    toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)

/** Space between the edge of a [banner] and what is inside it. */
fun Modifier.bannerPadding(): Modifier = padding(horizontal = Space.M, vertical = Space.M)
