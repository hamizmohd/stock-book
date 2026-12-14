package com.stockbook.app

import com.stockbook.app.util.BackupFolder
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupNamespaceTest {
    @Test fun retentionNeverDeletesAnotherBusinessOrLegacyCopies() {
        val files = listOf(
            BackupFolder.File("StockBook_auto_main_2026-12-12.json", "new"),
            BackupFolder.File("StockBook_auto_main_2026-12-12 (1).json", "old"),
            BackupFolder.File("StockBook_auto_other_2026-12-12.json", "other"),
            BackupFolder.File("StockBook_auto_2026-12-12.json", "legacy"),
        )
        assertEquals(listOf("old"), BackupFolder.toDelete(files, "new"))
    }
}
