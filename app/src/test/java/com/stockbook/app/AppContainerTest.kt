package com.stockbook.app

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.stockbook.app.data.AppContainer
import com.stockbook.app.data.Item
import com.stockbook.app.data.ShopData
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.data.storage.RestoreFiles
import com.stockbook.app.data.storage.ShopStorage
import com.stockbook.app.util.Businesses
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/** The app builds one AppContainer at start-up, and it hands out the shop's real objects. */
@RunWith(RobolectricTestRunner::class)
class AppContainerTest {
    private val app = ApplicationProvider.getApplicationContext<StockBookApp>()

    @Test fun failedInterruptedRestoreBlocksStartupWithoutAskingForAPassword() {
        val dir = Businesses.dir(app, Businesses.current(app))
        File(dir, "stockbook.json").writeText("old")
        RestoreFiles.forShop(dir).apply {
            prepare()
            activate()
        }
        File(dir, "stockbook.json").writeText("current")
        File(dir, ".restore-rollback/records/stockbook.json").writeText("damaged")
        val container = AppContainer(app, ShopData())
        try {
            container.startLoading()
            val until = System.currentTimeMillis() + 10_000
            while (!container.restoreRecoveryFailed && System.currentTimeMillis() < until) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            assertTrue(container.restoreRecoveryFailed)
            assertFalse(container.ready)
            assertNull(container.lockedDir)
            assertEquals("current", File(dir, "stockbook.json").readText())
            assertTrue(File(dir, ".restore-rollback/pending").isFile)
        } finally {
            container.appScope.cancel()
        }
    }

    @Test fun theAppHasOneContainerWithTheShopsObjects() {
        val c = app.container
        assertSame("same container from any context", c, app.applicationContext.container)
        assertSame(testShop.queries, c.shop)
        assertSame(testShop.itemsRepo, c.items)
        assertSame(testShop.entriesRepo, c.entries)
        assertSame(testShop, c.sync)
        assertSame(testShop, c.backup)
    }

    @Test fun startingToLoadAgainKeepsTheDataInMemory() {
        // A shop saved earlier and opened again, as after an app restart.
        val storage = MemoryShopStorage()
        testShop.init(storage)
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Soap"))
        testShop.flush()
        testShop.reopen(
            MemoryShopStorage().apply {
                snapshot = storage.snapshot
                journal.append(storage.journal)
            },
        )
        assertTrue(testShop.ready)
        assertEquals(listOf("Soap"), testShop.items.map { it.name })
        // Starting to load again once the data is in memory changes nothing.
        app.container.startLoading()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("Soap"), testShop.items.map { it.name })
    }

    @Test fun openingShopCountsJournalOnlyDuringBackgroundRead() {
        val backing = MemoryShopStorage()
        val first = ShopData()
        first.init(backing)
        first.saveItem(Item(storeId = first.storeId, name = "Soap"))
        first.flush()
        var counts = 0
        val counted = object : ShopStorage by backing {
            override fun journalLineCount(): Int {
                counts++
                return backing.journalLineCount()
            }
        }
        val reopened = ShopData()
        val loaded = reopened.read(counted)
        assertEquals(1, counts)
        reopened.apply(counted, loaded)
        assertEquals(1, counts)
        assertEquals("Soap", reopened.items.single().name)
    }
}
