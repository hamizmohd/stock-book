package com.stockbook.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.stockbook.app.container
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How long a message without a button (Undo) stays. */
private const val PLAIN_NOTICE_MS = 2_500L

/**
 * Where the app's short messages appear (quality list B15): a bar at the top of the screen in the app's own
 * style, with an action such as Undo when there is one, instead of the phone's grey pop-up. While another app or
 * screen is in front (the barcode camera) messages fall back to the phone's pop-up ([com.stockbook.app.util.Notices]).
 */
@Composable
fun NoticeHost() {
    val host = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val notices = LocalContext.current.container.notices
    DisposableEffect(host) {
        notices.post = { n ->
            scope.launch {
                host.currentSnackbarData?.dismiss()
                if (n.action == null) {
                    // A plain message is read at a glance: gone after a short while so it doesn't sit over the screen.
                    withTimeoutOrNull(PLAIN_NOTICE_MS) {
                        host.showSnackbar(n.text, duration = SnackbarDuration.Indefinite)
                    }
                } else {
                    val r = host.showSnackbar(
                        n.text,
                        actionLabel = n.action,
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                    if (r == SnackbarResult.ActionPerformed) n.onAction?.invoke()
                }
            }
        }
        onDispose { notices.post = null }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        // Just below the title bar: screens keep their buttons at the bottom (Save, Receive payment, the tabs) and
        // in the title bar (Edit, the menu), so a message at the bottom covered Receive payment, and one over the
        // title covered Edit right after saving.
        SnackbarHost(host, Modifier.statusBarsPadding().padding(top = Space.BelowTopBar))
    }
}
