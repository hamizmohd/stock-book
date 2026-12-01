package com.stockbook.app.util

/**
 * Short messages ("Saved", "Bill deleted · Undo"). Shown by the app's own message bar ([com.stockbook.app.ui.NoticeHost])
 * while the app is in front; otherwise [show] returns false and the caller uses the phone's pop-up. One per app, made
 * by the app container ([com.stockbook.app.data.AppContainer.notices]).
 */
class Notices {
    /** One message, with an optional action (e.g. "Undo") and what it does. */
    data class Notice(val text: String, val action: String? = null, val onAction: (() -> Unit)? = null)

    /** Set while the app's screen is on top (MainActivity resumed). */
    @Volatile var foreground: Boolean = false

    /** The message bar, while it is on screen. */
    @Volatile var post: ((Notice) -> Unit)? = null

    /** Shows [text] in the app's message bar; false if the bar isn't showing (the caller then uses a pop-up). */
    fun show(text: String, action: String? = null, onAction: (() -> Unit)? = null): Boolean {
        val p = post ?: return false
        if (!foreground) return false
        p(Notice(text, action, onAction))
        return true
    }
}
