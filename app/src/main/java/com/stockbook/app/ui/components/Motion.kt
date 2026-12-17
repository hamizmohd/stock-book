package com.stockbook.app.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.navigation.NavBackStackEntry

// A3 of docs/ROAD_TO_10_UI.md: how things move. Three speeds and two curves, used by every animation in the app.
// Animations only move or fade what is already drawn (on the GPU layer); none of them measures a screen again, so
// they cost almost nothing even on a slow phone. With the phone's "Remove animations" setting on, screens change
// with a quick fade or at once, and nothing scales or slides.

object Motion {
    /** Press states, chips, ticks and small fades. */
    const val FAST = 140

    /** Screen changes, cards opening, sheets. */
    const val STANDARD = 240

    /** Bill saved, a total counting up, first-run moments. */
    const val EMPHASISED = 400

    /** Things coming in slow down at the end (Material's emphasised decelerate). */
    val Enter = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** Things going out speed up as they leave (Material's emphasised accelerate). */
    val Exit = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** How far a screen slides when the next one opens: a short nudge, not a full swipe. */
    internal const val NUDGE = 0.08f

    /** A press shrinks a tile or row this much. */
    internal const val PRESSED = 0.97f

    fun <T> enter(duration: Int = STANDARD): FiniteAnimationSpec<T> = tween(duration, easing = Enter)

    fun <T> exit(duration: Int = FAST): FiniteAnimationSpec<T> = tween(duration, easing = Exit)
}

/** True when the phone's "Remove animations" setting (animator duration scale 0) is on. */
fun reducedMotion(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Whether the screens should keep still; set once for the whole app in AppTheme. */
val LocalReducedMotion = staticCompositionLocalOf { false }

// ---------- screen changes ----------

/** Opening a screen: it slides in a little from the side and fades in over the one before. */
fun AnimatedContentTransitionScope<NavBackStackEntry>.screenEnter(reduced: Boolean): EnterTransition = if (reduced) {
    fadeIn(Motion.enter(Motion.FAST))
} else {
    slideInHorizontally(Motion.enter()) { (it * Motion.NUDGE).toInt() } + fadeIn(Motion.enter())
}

/** The screen being covered moves back a little and fades. */
fun AnimatedContentTransitionScope<NavBackStackEntry>.screenExit(reduced: Boolean): ExitTransition = if (reduced) {
    fadeOut(Motion.exit())
} else {
    slideOutHorizontally(Motion.exit(Motion.STANDARD)) { -(it * Motion.NUDGE).toInt() } + fadeOut(Motion.exit())
}

/** Going back: the screen underneath comes forward again. */
fun AnimatedContentTransitionScope<NavBackStackEntry>.screenPopEnter(reduced: Boolean): EnterTransition = if (reduced) {
    fadeIn(Motion.enter(Motion.FAST))
} else {
    slideInHorizontally(Motion.enter()) { -(it * Motion.NUDGE).toInt() } + fadeIn(Motion.enter())
}

/** Going back: the closed screen slides away to the side it came from. */
fun AnimatedContentTransitionScope<NavBackStackEntry>.screenPopExit(reduced: Boolean): ExitTransition = if (reduced) {
    fadeOut(Motion.exit())
} else {
    slideOutHorizontally(Motion.exit(Motion.STANDARD)) { (it * Motion.NUDGE).toInt() } + fadeOut(Motion.exit())
}

/**
 * Switching bottom tabs: the new tab is drawn at once and brightens from 40% over a short moment. Only the drawing
 * changes (the tab is laid out once), and the old tab is gone straight away: a cross-fade kept both tabs on screen
 * and doubled the slow frames of a tab change on the vivo (16 Dec 2026).
 */
@Composable
fun FadeInOnChange(key: Any, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val still = LocalReducedMotion.current
    val shown = remember(key) { Animatable(if (still) 1f else ARRIVE_FROM) }
    LaunchedEffect(key) { shown.animateTo(1f, tween(Motion.STANDARD, easing = Motion.Enter)) }
    Box(
        modifier.graphicsLayer {
            alpha = shown.value
            // Fades each drawing on its own, without first drawing the tab into an extra off-screen picture.
            compositingStrategy = CompositingStrategy.ModulateAlpha
        },
    ) { content() }
}

private const val ARRIVE_FROM = 0.4f

// ---------- lists and cards ----------

/**
 * A list row that fades in when added, fades out when removed and slides into its new place (A3). Use it only on
 * lists the owner changes one row at a time (bill lines), not on search results, where every key press would set
 * dozens of rows moving.
 */
@Composable
fun LazyItemScope.movingRow(): Modifier = if (LocalReducedMotion.current) {
    Modifier.animateItem(fadeInSpec = null, placementSpec = null, fadeOutSpec = null)
} else {
    Modifier.animateItem(
        fadeInSpec = tween(Motion.STANDARD, easing = Motion.Enter),
        placementSpec = tween(Motion.STANDARD, easing = Motion.Enter),
        fadeOutSpec = tween(Motion.FAST, easing = Motion.Exit),
    )
}

/** A card whose height changes (opening "More details") grows smoothly instead of jumping. */
fun Modifier.growing(): Modifier = composed {
    if (LocalReducedMotion.current) this else animateContentSize(tween(Motion.STANDARD, easing = Motion.Enter))
}

/**
 * An amount that counts from the last figure shown to [value] when it changes (A3): back on Home after a sale, "Sales
 * today" runs up to the new total. The first time it shows it is simply there, so the busiest frame (opening Home)
 * does no extra work; with "Remove animations" on it never counts.
 */
@Composable
fun CountingAmount(value: Double, content: @Composable (Double) -> Unit) {
    val still = LocalReducedMotion.current
    // Kept with the screen's saved state, so coming back from a bill still knows the figure it left.
    var last by rememberSaveable { mutableDoubleStateOf(value) }
    var from by remember { mutableDoubleStateOf(value) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(value) {
        // Only a rise counts up (a sale); a drop (a bill deleted) shows at once. A change mid-count carries on from
        // the figure on screen, so it never jumps back.
        if (value > last && !still) {
            from = if (progress.isRunning) from + (last - from) * progress.value else last
            last = value
            progress.snapTo(0f)
            progress.animateTo(1f, Motion.enter(Motion.EMPHASISED))
        } else {
            last = value
            progress.snapTo(1f)
        }
    }
    val p = progress.value
    content(if (p >= 1f) value else from + (value - from) * p)
}

// ---------- presses ----------

/** Shrinks what it is on to 97% while [source] is pressed, and springs it back on release. */
fun Modifier.pressScale(source: InteractionSource): Modifier = composed {
    val pressed by source.collectIsPressedAsState()
    val still = LocalReducedMotion.current
    val scale by animateFloatAsState(
        if (pressed && !still) Motion.PRESSED else 1f,
        tween(Motion.FAST, easing = Motion.Enter),
        label = "press",
    )
    // The scale is read while drawing, so a press never makes the row compose again.
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * A tap target with the app's press feedback: the ripple and a slight shrink while held. Put it before the
 * background so the whole tile shrinks.
 */
fun Modifier.tappable(role: Role? = Role.Button, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    pressScale(source).clickable(source, LocalIndication.current, role = role, onClick = onClick)
}

// ---------- haptics ----------

/** The three feelings of the app: a light tick, a confirm pulse and a reject buzz. */
@Stable
class Haptics(private val feedback: HapticFeedback) {
    /** A quantity step, a chip choice. */
    fun tick() = feedback.performHapticFeedback(HapticFeedbackType.SegmentTick)

    /** A bill saved, a backup made. */
    fun confirm() = feedback.performHapticFeedback(HapticFeedbackType.Confirm)

    /** An action that was refused. */
    fun reject() = feedback.performHapticFeedback(HapticFeedbackType.Reject)
}

@Composable
fun rememberHaptics(): Haptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback) { Haptics(feedback) }
}
