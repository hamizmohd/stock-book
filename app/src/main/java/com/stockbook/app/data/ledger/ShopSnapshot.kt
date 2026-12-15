package com.stockbook.app.data.ledger

import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Runs [work] off the main thread on the shop as it is now, whatever is saved meanwhile. */
internal suspend fun <T> onShopSnapshot(work: () -> T): T {
    val snapshot = Snapshot.takeSnapshot()
    try {
        return withContext(Dispatchers.Default) { snapshot.enter(work) }
    } finally {
        snapshot.dispose()
    }
}
