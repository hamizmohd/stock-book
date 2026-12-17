package com.stockbook.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.stockbook.app.util.t

/**
 * Grey rows shaped like the list that is coming (A6): a screen being added up shows its outline, never a lone
 * spinner. The rows pulse gently; the pulse only changes how they are drawn, so it costs no recomposition. With
 * "Remove animations" on they stay still. Screen readers hear "Loading".
 */
@Composable
fun SkeletonRows(modifier: Modifier = Modifier, count: Int = 6, avatar: Boolean = true) {
    val still = LocalReducedMotion.current
    val pulse = if (still) {
        null
    } else {
        rememberInfiniteTransition(label = "skeleton").animateFloat(
            initialValue = 1f,
            targetValue = DIM,
            animationSpec = infiniteRepeatable(tween(PULSE_MS, easing = Motion.Enter), RepeatMode.Reverse),
            label = "pulse",
        )
    }
    val loading = t("Loading")
    Column(
        modifier.fillMaxWidth().testTag("skeleton").semantics { contentDescription = loading }
            .graphicsLayer { alpha = pulse?.value ?: 1f },
        verticalArrangement = Arrangement.spacedBy(Space.L),
    ) {
        repeat(count) { i ->
            Row(Modifier.padding(horizontal = Space.L), verticalAlignment = Alignment.CenterVertically) {
                if (avatar) {
                    Box(Modifier.size(40.dp).background(Hairline, CircleShape))
                    Spacer(Modifier.width(Space.M))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.Xs)) {
                    // Lines of a few lengths, so the outline reads as names and figures, not a grid.
                    val name = WIDTHS[i % WIDTHS.size]
                    val detail = WIDTHS[(i + 2) % WIDTHS.size] / 2
                    Box(Modifier.fillMaxWidth(name).height(12.dp).background(Hairline, Corners.Tag))
                    Box(Modifier.fillMaxWidth(detail).height(10.dp).background(Hairline, Corners.Tag))
                }
                Spacer(Modifier.width(Space.M))
                Box(Modifier.width(56.dp).height(12.dp).background(Hairline, Corners.Tag))
            }
        }
    }
}

private const val DIM = 0.45f
private const val PULSE_MS = 700
private val WIDTHS = listOf(0.7f, 0.5f, 0.85f, 0.6f)
