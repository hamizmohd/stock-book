package com.stockbook.app

import androidx.test.core.app.ApplicationProvider
import com.stockbook.app.data.Item
import com.stockbook.app.data.ShopData
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.util.CapturedBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CapturedBackupTest {
    @Test fun aQueuedStatusUpdateCannotAlterTheNextShop() {
        val host = ShopData()
        host.init(MemoryShopStorage())
        val captured = CapturedBackup.capture(host, ApplicationProvider.getApplicationContext())
        val worker = Thread { captured.updateSettings { it.copy(lastAutoBackup = 456L) } }
        worker.start()
        worker.join()
        host.reopen(MemoryShopStorage())
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(0L, host.settings.lastAutoBackup)
    }

    @Test fun capturedRecordsAndSettingsSurviveClosingShopAndCannotUpdateTheNextShop() {
        val host = ShopData()
        host.init(MemoryShopStorage())
        host.saveItem(Item(storeId = host.storeId, name = "Original soap"))
        val captured = CapturedBackup.capture(host, ApplicationProvider.getApplicationContext())
        host.reopen(MemoryShopStorage())
        captured.updateSettings { it.copy(lastAutoBackup = 123L) }
        assertEquals(0L, host.settings.lastAutoBackup)
        val lines = mutableListOf<String>()
        captured.backupLines().invoke { lines += it }
        assertTrue(lines.any { it.contains("Original soap") })
        assertEquals(0, host.items.size)
    }
}
