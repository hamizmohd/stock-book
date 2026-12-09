package com.stockbook.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * White clock and icons in the phone's status bar while a screen with a dark background (the PIN pad) is shown,
 * back to the look's own ones when it goes (dark icons on the light look).
 */
@Composable
fun LightStatusBarIcons() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.isAppearanceLightStatusBars = false
        // Back to the look's own icons: dark on the light look, light on the dark one.
        onDispose { bars?.isAppearanceLightStatusBars = !darkLook() }
    }
}

/**
 * Call inside a bottom sheet: the sheet opens in a window of its own whose phone bars follow the phone's light or dark
 * setting, not the app's look, so on a light phone with the dark look a pale band covered the sheet's last row. This
 * gives the sheet's window the app's look and no band.
 */
@Composable
fun SheetBarsFollowLook() {
    val view = LocalView.current
    val dark = darkLook()
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !dark
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
