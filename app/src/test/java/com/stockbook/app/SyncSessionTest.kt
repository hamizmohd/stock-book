package com.stockbook.app

import android.os.Looper
import com.stockbook.app.data.Item
import com.stockbook.app.data.ShopData
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.data.sync.SyncSession
import com.stockbook.app.data.sync.checkedSyncMain
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class SyncSessionTest {
    private fun incoming(shop: ShopData, generation: Any): Result<Unit> {
        val result = AtomicReference<Result<Unit>>()
        val thread = Thread {
            result.set(
                runCatching {
                    runBlocking(SyncSession(generation)) {
                        checkedSyncMain(shop) {
                            shop.saveItem(Item(storeId = shop.storeId, name = "Incoming bill item"))
                            Unit
                        }
                    }
                },
            )
        }.apply { start() }
        val until = System.currentTimeMillis() + 10_000
        while (thread.isAlive && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        return result.get() ?: error("Incoming sync callback timed out")
    }

    @Test fun aConnectionFromBeforeRestoreCannotChangeTheNewShop() {
        val shop = ShopData().apply { init(MemoryShopStorage()) }
        val generation = shop.syncGeneration
        shop.reopen(MemoryShopStorage())
        assertTrue(incoming(shop, generation).isFailure)
        assertEquals(0, shop.items.size)
        assertTrue(incoming(shop, shop.syncGeneration).isSuccess)
        assertEquals(1, shop.items.size)
    }

    @Test fun incomingChangesAreRefusedUntilTheRestoreFinishes() {
        val shop = ShopData().apply { init(MemoryShopStorage()) }
        shop.restoreInProgress = true
        assertTrue(incoming(shop, shop.syncGeneration).isFailure)
        assertEquals(0, shop.items.size)
        shop.restoreInProgress = false
        assertTrue(incoming(shop, shop.syncGeneration).isSuccess)
        assertEquals(1, shop.items.size)
    }
}
