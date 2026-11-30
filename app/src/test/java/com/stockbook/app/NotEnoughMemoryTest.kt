package com.stockbook.app

import com.stockbook.app.data.ShopData
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.data.storage.ShopStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.concurrent.ExecutionException

/**
 * A phone running out of memory while the shop opens is not damaged data: the files are never set aside and no older
 * copy is opened instead (either would open an empty or old shop, and new bills would be saved over the data). The
 * app says there isn't enough memory and lets the owner try again.
 */
class NotEnoughMemoryTest {
    private var keptAside = 0
    private var olderCopyOpened = 0

    private fun storage(problem: Throwable): ShopStorage = object : ShopStorage by MemoryShopStorage() {
        override fun hasData() = true

        override fun readSnapshot(line: (String) -> Unit): Boolean = throw problem

        override fun readBackupSnapshot(line: (String) -> Unit): Boolean {
            olderCopyOpened++
            return false
        }

        override fun keepUnreadable() {
            keptAside++
        }
    }

    @Test fun runningOutOfMemoryNeverCountsAsDamagedData() {
        assertThrows(ShopData.NotEnoughMemory::class.java) { ShopData().read(storage(OutOfMemoryError("test"))) }
        // The same when a parsing thread ran out and its error arrives wrapped.
        assertThrows(ShopData.NotEnoughMemory::class.java) {
            ShopData().read(storage(ExecutionException(OutOfMemoryError("test"))))
        }
        assertEquals("files never set aside", 0, keptAside)
        assertEquals("no older copy opened instead", 0, olderCopyOpened)
    }

    @Test fun realDamageIsStillSetAside() {
        assertEquals(null, ShopData().read(storage(IllegalStateException("The data file could not be decrypted"))))
        assertEquals(1, olderCopyOpened)
        assertEquals(1, keptAside)
    }
}
