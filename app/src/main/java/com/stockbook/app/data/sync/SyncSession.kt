package com.stockbook.app.data.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** A network session belongs to the shop generation that authenticated it. */
internal class SyncSession(val generation: Any) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SyncSession>
}

internal suspend fun <T> checkedSyncMain(host: SyncHost, action: () -> T): T {
    val expected = coroutineContext[SyncSession]?.generation
    return withTimeout(60_000) {
        withContext(Dispatchers.Main) {
            check(host.syncAvailable && (expected == null || expected === host.syncGeneration)) {
                "The shop changed or is being restored. Sync again."
            }
            action()
        }
    }
}
