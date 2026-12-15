package com.stockbook.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.ledger.onShopSnapshot
import kotlinx.coroutines.delay

/** A shop with this many bills or more has its lists and pages worked out off the UI thread. */
internal const val BACKGROUND_FROM = 1_500

/**
 * What [work] finds in the shop, kept up to date: at once in a small shop, off the UI thread from [BACKGROUND_FROM]
 * bills on. Null only until the first answer; after a change the last one stays on screen until the new one is ready.
 */
@Composable
internal fun <T : Any> rememberShopWork(shop: ShopQueries, key: Any, work: () -> T): T? {
    val revision = shop.dataRevision
    if (shop.entries.size < BACKGROUND_FROM) return remember(key, revision) { work() }
    val answer by produceState<T?>(null, key, revision) {
        val found = onShopSnapshot(work)
        if (revision == shop.dataRevision) value = found
    }
    return answer
}

/** Shown while a page is worked out: nothing at first, so a quick answer doesn't flash a spinner. */
@Composable
internal fun LoadingPage() {
    val slow by produceState(false) {
        delay(SPINNER_AFTER_MS)
        value = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (slow) CircularProgressIndicator() }
}

/** Puts [list] back at its top when it shows another search or filter ([shown]), not when its page is opened again. */
@Composable
internal fun TopOnNewSearch(list: LazyListState, shown: String) {
    var last by rememberSaveable { mutableStateOf(shown) }
    LaunchedEffect(shown) {
        if (last != shown) {
            last = shown
            list.scrollToItem(0)
        }
    }
}

private const val SPINNER_AFTER_MS = 250L
