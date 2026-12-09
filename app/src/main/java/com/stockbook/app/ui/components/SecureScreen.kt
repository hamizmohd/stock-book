package com.stockbook.app.ui

import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.stockbook.app.R

/*
 * Screenshot protection (SEC5). Screens and dialogs that show or take a PIN, a password or a secret code (the lock
 * screen, backup passwords, the recovery code, sync and staff-phone codes) are left out of screenshots, screen
 * recordings and the recent-apps preview: Android's FLAG_SECURE. Bills, reports and balances stay shareable as
 * screenshots, which owners use every day to send them on WhatsApp.
 */

/**
 * Call at the top of a screen that shows or takes a secret: screenshots are blocked while it is open. Screens can
 * overlap (one opening while the last one closes), so each one counts itself in and out, and the protection ends only
 * when the last one closes.
 */
@Composable
fun SecureScreen() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        window?.let(::holdSecure)
        onDispose { window?.let(::releaseSecure) }
    }
}

/**
 * For a dialog that shows or takes a secret. A dialog opens in a window of its own, so the screen's protection doesn't
 * reach it: pass this as its `properties`.
 */
val SecureDialog = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)

internal fun holdSecure(window: Window) {
    val holds = secureHolds(window)
    window.decorView.setTag(R.id.secure_holds, holds + 1)
    if (holds == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

internal fun releaseSecure(window: Window) {
    val holds = (secureHolds(window) - 1).coerceAtLeast(0)
    window.decorView.setTag(R.id.secure_holds, holds)
    if (holds == 0) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

private fun secureHolds(window: Window): Int = window.decorView.getTag(R.id.secure_holds) as? Int ?: 0
