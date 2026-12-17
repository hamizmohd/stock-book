package com.stockbook.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.stockbook.app.util.t
import kotlinx.coroutines.delay

// The moment a bill is saved (A3): a tick pops in over the bill, then the bill slides up into place. Both are drawn
// with graphicsLayer only, so the bill is laid out once and the moment costs no recomposition.

/** How far below its place (a share of its height) a just-saved bill waits while the tick shows. */
private const val RISE_FROM = 0.06f

/** How long the tick shows before the bill rises. */
private const val TICK_MS = 520L

/** How far the tick starts shrunk before it pops to full size. */
private const val TICK_FROM = 0.6f

/**
 * Where a just-saved bill is, as a share of its height below its place: [RISE_FROM] while the tick shows, then up to
 * 0. Still (0) at once when nothing was just saved or "Remove animations" is on.
 */
@Composable
fun rememberBillRise(justSaved: Boolean): Animatable<Float, *> {
    val still = LocalReducedMotion.current
    val rise = remember { Animatable(if (justSaved && !still) RISE_FROM else 0f) }
    LaunchedEffect(Unit) {
        if (rise.value != 0f) {
            delay(TICK_MS)
            rise.animateTo(0f, Motion.enter(Motion.EMPHASISED))
        }
    }
    return rise
}

/** A green tick that pops in and fades away; [onDone] when it has gone. Screen readers hear "Saved". */
@Composable
fun SavedTick(modifier: Modifier = Modifier, onDone: () -> Unit) {
    val still = LocalReducedMotion.current
    val pop = remember { Animatable(if (still) 1f else TICK_FROM) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        if (!still) pop.animateTo(1f, Motion.enter(Motion.STANDARD))
        delay(TICK_MS)
        if (!still) fade.animateTo(0f, Motion.exit(Motion.STANDARD))
        onDone()
    }
    val saved = t("Saved")
    Box(
        modifier.size(88.dp).testTag("saved-tick")
            .semantics {
                contentDescription = saved
                liveRegion = LiveRegionMode.Polite
            }
            .graphicsLayer {
                scaleX = pop.value
                scaleY = pop.value
                alpha = fade.value
            }
            .shadow(Elevation.Raised, CircleShape)
            .background(InGreen, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Check, null, Modifier.size(48.dp), tint = OnBrand)
    }
}
