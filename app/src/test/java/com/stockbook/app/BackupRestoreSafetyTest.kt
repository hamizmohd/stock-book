package com.stockbook.app

import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.printToString
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Settings
import com.stockbook.app.data.storage.SnapshotWriter
import com.stockbook.app.ui.RestoreBackupDialog
import com.stockbook.app.ui.restoreInBackground
import com.stockbook.app.ui.restoreProblem
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupAdvice
import com.stockbook.app.util.BackupFolder
import com.stockbook.app.util.BackupLeftovers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Date

/**
 * The daily backups and restoring them, as found in the 10 Dec backup check: a restore keeps the shop as it was so it
 * can be undone and says what the backup holds first; a new shop's first backup waits for something to keep; a backup
 * that fails on the phone says so; copies in the chosen folder don't pile up.
 */
@RunWith(RobolectricTestRunner::class)
class BackupRestoreSafetyTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val hour = 3_600_000L
    private val ctx get() = rule.activity

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(
                    businessName = "Test Shop", language = "en", pin = "", backupKey = "", autoBackup = true,
                    lastAutoBackup = 0, phoneBackupFailedAt = 0, backupProblemAt = 0,
                )
            }
            testShop.session.user = null
            testShop.session.unlocked = true
        }
        AutoBackup.baseDir(ctx).deleteRecursively()
        rule.waitForIdle()
    }

    private fun addRice() = rule.runOnUiThread {
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Rice", openingStock = 5.0, salePrice = 50.0))
    }

    @Test fun undoBackupRetainsPhotoBytesBeforeTheyAreOverwritten() {
        addRice()
        val photo = File(testShop.imagesDir.apply { mkdirs() }, "test-undo.jpg")
        photo.writeText("original photo")
        var lines: ((SnapshotWriter) -> Unit)? = null
        rule.runOnUiThread { lines = testShop.backupLines() }
        val kept = AutoBackup.saveBeforeRestore(testShop, ctx, checkNotNull(lines))
        photo.writeText("replacement photo")
        val prepared = AutoBackup.prepareRestore(testShop, { kept.inputStream() })
        rule.runOnUiThread { AutoBackup.applyRestore(testShop, prepared) }
        assertEquals("original photo", photo.readText())
    }

    private fun sellRice() = rule.runOnUiThread {
        val rice = testShop.items.first { it.name == "Rice" }
        testShop.saveEntry(
            Entry(
                type = EntryType.SALE,
                storeId = testShop.storeId,
                lines = listOf(EntryLine(rice.id, "Rice", 1.0, 50.0, 0.0, "PCS")),
            ),
        )
    }

    private fun exists(text: String) =
        rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String) = rule.waitUntil(10_000) { exists(text) }

    private fun click(text: String, substring: Boolean = false) {
        if (!exists(text)) {
            runCatching { rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text)) }
            rule.waitForIdle()
        }
        val target = rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes()
            .firstNotNullOfOrNull { start ->
                var n: SemanticsNode? = start
                while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
                n
            } ?: error("nothing to tap for $text\n${rule.onAllNodes(isRoot()).printToString()}")
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action?.invoke() }
        rule.waitForIdle()
    }

    private fun tab(name: String) {
        rule.onAllNodesWithText(name).filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    @Test fun aNewShopsFirstBackupWaitsForSomethingToKeep() {
        rule.runOnUiThread { AutoBackup.runIfDue(testShop, ctx, ctx.container.appScope) }
        rule.waitForIdle()
        assertTrue("nothing written for an empty shop", AutoBackup.list(ctx).isEmpty())
        assertEquals(0L, testShop.settings.lastAutoBackup)

        addRice()
        rule.runOnUiThread { AutoBackup.runIfDue(testShop, ctx, ctx.container.appScope) }
        rule.waitUntil(10_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            testShop.settings.lastAutoBackup > 0
        }
        assertEquals(1, AutoBackup.contents({ AutoBackup.list(ctx).single().inputStream() }, "").items)
    }

    /**
     * ECC review #3: daily backups were kept on shared storage, readable from a PC over USB. They are now in the app's
     * private storage, and an older version's backups are moved there once, with nothing lost.
     */
    @Test fun dailyBackupsAreKeptInPrivateStorageAndOldOnesMoveThere() {
        assertTrue(AutoBackup.baseDir(ctx).path.startsWith(ctx.filesDir.path))
        val old = File(ctx.getExternalFilesDir(null), "backups")
        val day1 = File(old, "StockBook_auto_2026-12-01.json").apply {
            parentFile?.mkdirs()
            writeText("day 1")
        }
        day1.setLastModified(1_700_000_000_000)
        File(old, "b2/StockBook_auto_2026-12-02.zip").apply {
            parentFile?.mkdirs()
            writeText("other business")
        }
        File(old, "StockBook_auto_2026-12-03.json.part").writeText("half")
        // Already in private storage (written by this version): that copy is kept.
        File(AutoBackup.baseDir(ctx), "StockBook_auto_2026-12-04.json").apply {
            parentFile?.mkdirs()
            writeText("new")
        }
        File(old, "StockBook_auto_2026-12-04.json").writeText("old")

        AutoBackup.moveToPrivateStorage(ctx)

        val base = AutoBackup.baseDir(ctx)
        assertEquals("day 1", File(base, "StockBook_auto_2026-12-01.json").readText())
        assertEquals(1_700_000_000_000, File(base, "StockBook_auto_2026-12-01.json").lastModified())
        assertEquals("other business", File(base, "b2/StockBook_auto_2026-12-02.zip").readText())
        assertEquals("new", File(base, "StockBook_auto_2026-12-04.json").readText())
        assertFalse("a half-written file is not moved", File(base, "StockBook_auto_2026-12-03.json.part").exists())
        assertFalse("nothing is left on shared storage", old.exists())
        AutoBackup.moveToPrivateStorage(ctx) // nothing left to move: does nothing
        assertEquals(3, base.walkTopDown().count { it.isFile })
    }

    @Test fun whenADailyBackupIsDue() {
        val now = 1_000 * hour
        assertTrue("never made", AutoBackup.isDue(Settings(), now))
        assertFalse("made an hour ago", AutoBackup.isDue(Settings(lastAutoBackup = now - hour), now))
        assertTrue("made a day ago", AutoBackup.isDue(Settings(lastAutoBackup = now - 21 * hour), now))
        assertTrue("the clock was set back", AutoBackup.isDue(Settings(lastAutoBackup = now + 5 * hour), now))
        val failed = Settings(lastAutoBackup = now - 2 * hour, phoneBackupFailedAt = now - 10 * 60_000)
        assertFalse("a failure is retried after an hour, not at once", AutoBackup.isDue(failed, now))
        assertTrue(AutoBackup.isDue(failed, now + hour))
        val folderFailed = Settings(lastAutoBackup = now, backupProblemAt = now - hour)
        assertTrue("a folder failure too", AutoBackup.isDue(folderFailed, now))
    }

    @Test fun aBackupThatFailsOnThePhoneSaysSoUntilOneWorks() {
        addRice()
        // The phone's backup folder can't be made: a file is in its place (as when the storage is full).
        val base = AutoBackup.baseDir(ctx)
        base.parentFile?.mkdirs()
        base.writeText("in the way")
        rule.runOnUiThread { assertTrue(AutoBackup.runNow(testShop, ctx) != null) }
        assertTrue(testShop.settings.phoneBackupFailedAt > 0)
        assertEquals("no time is shown for a backup that wasn't made", 0L, testShop.settings.lastAutoBackup)
        assertTrue(BackupAdvice.phoneFailed(testShop.settings))
        rule.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasText("Today's backup on this phone failed. Is the phone's storage full?"))

        base.delete()
        rule.runOnUiThread { assertEquals(null, AutoBackup.runNow(testShop, ctx)) }
        assertEquals(0L, testShop.settings.phoneBackupFailedAt)
        assertTrue(testShop.settings.lastAutoBackup > 0)
        assertFalse(BackupAdvice.phoneFailed(testShop.settings))
    }

    @Test fun aRestoreKeepsTheShopAsItWasAndCanBeUndone() {
        addRice()
        sellRice()
        rule.runOnUiThread { assertEquals(null, AutoBackup.runNow(testShop, ctx)) }
        val daily = AutoBackup.list(ctx).single()
        // A second sale after today's backup: the one a restore would lose.
        sellRice()
        assertEquals(2, testShop.entries.size)

        tab("Settings")
        click("More backup options")
        click("Restore automatic backup")
        waitFor("1 item · 1 bill")
        click("1 item · 1 bill")
        waitFor("In the backup: 1 item · 1 bill")
        assertTrue("what the shop has now", exists("Your shop now: 1 item · 2 bills"))
        assertTrue(exists("It is saved first: to go back, use Restore automatic backup."))
        click("Restore")
        rule.waitUntil(10_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            !ctx.container.restoring && testShop.entries.size == 1
        }

        // The shop as it was (two bills) is kept with the daily backups, marked as such, and brings both bills back.
        val kept = AutoBackup.list(ctx).single { AutoBackup.isBeforeRestore(it) }
        assertTrue(AutoBackup.list(ctx).contains(daily))
        assertEquals(AutoBackup.Contents(1, 2), AutoBackup.contents({ kept.inputStream() }, ""))
        click("Restore automatic backup")
        waitFor("Your shop just before a restore")
        click("Your shop just before a restore", substring = true)
        waitFor("In the backup: 1 item · 2 bills")
        click("Restore")
        rule.waitUntil(10_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            !ctx.container.restoring && testShop.entries.size == 2
        }
        rule.runOnUiThread { testShop.reopen(checkNotNull(testShop.restoreDirectory)) }
        assertEquals("Both bills survive reopening the committed restore", 2, testShop.entries.size)
    }

    /** Waits for [done] while the app's own background work goes on. */
    private fun waitForApp(done: () -> Boolean) = rule.waitUntil(10_000) {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        done()
    }

    /** A backup of the shop as it is, then one more sale: the shop and the backup differ by a bill. */
    private fun backupThenSell(): File {
        addRice()
        sellRice()
        var lines: ((SnapshotWriter) -> Unit)? = null
        rule.runOnUiThread { lines = testShop.backupLines() }
        val backup = AutoBackup.saveBeforeRestore(testShop, ctx, checkNotNull(lines))
        sellRice()
        return backup
    }

    @Test fun aRestoreThatFailsHalfwayBringsTheShopBackAndSaysSo() {
        val backup = backupThenSell()
        val app = ctx.container
        var result: Result<Unit>? = null
        rule.runOnUiThread {
            val point = app.restorePoint()
            val read = AutoBackup.prepareRestore(testShop, { backup.inputStream() })
            checkNotNull(read.photos).deleteRecursively()
            // The photos unpacked for the restore are gone: putting them in place fails after the restore has begun.
            app.appScope.launch { result = runCatching { app.restorePrepared(read, point) } }
        }
        waitForApp { result != null }
        val e = result?.exceptionOrNull()
        assertTrue("$e", e is AutoBackup.NotFinished)
        assertEquals(
            "The restore couldn't be finished, so your shop is as it was. Free some storage and try again.",
            restoreProblem(checkNotNull(e)),
        )
        assertTrue("the shop is open again", app.ready)
        assertFalse(app.restoring)
        assertFalse(app.restoreRecoveryFailed)
        assertEquals("with both bills", 2, testShop.entries.size)
        sellRice()
        assertEquals("and still saves", 3, testShop.entries.size)
    }

    @Test fun aRestoreIsRefusedWhenTheShopChangedWhileTheBackupWasRead() {
        val backup = backupThenSell()
        val app = ctx.container
        var result: Result<Unit>? = null
        rule.runOnUiThread {
            val point = app.restorePoint()
            val read = AutoBackup.prepareRestore(testShop, { backup.inputStream() })
            testShop.saveItem(Item(storeId = testShop.storeId, name = "Came in by sync"))
            app.appScope.launch { result = runCatching { app.restorePrepared(read, point) } }
        }
        waitForApp { result != null }
        assertTrue("${result?.exceptionOrNull()}", result?.exceptionOrNull() is AutoBackup.ShopChanged)
        assertEquals("nothing was replaced", 2, testShop.entries.size)
        assertEquals(2, testShop.items.size)
    }

    @Test fun aDailyBackupFinishingFirstDoesNotStopTheRestore() {
        val backup = backupThenSell()
        var result: Result<Boolean>? = null
        rule.runOnUiThread {
            AutoBackup.runIfDue(testShop, ctx, ctx.container.appScope)
            restoreInBackground(ctx, { backup.inputStream() }, null) { result = it }
        }
        waitForApp { result != null }
        assertTrue("${result?.exceptionOrNull()}", result?.getOrNull() == true)
        assertEquals(1, testShop.entries.size)
        assertTrue("the daily backup was made too", AutoBackup.list(ctx).any { "_auto_" in it.name })
    }

    @Test fun onlyFilesLeftBeforeTheAppStartedAreCleared() {
        val half = File(AutoBackup.dir(ctx).apply { mkdirs() }, "backup-1.part").apply { writeText("half") }
        val daily = File(AutoBackup.dir(ctx), "StockBook_auto_2026-12-01.json").apply { writeText("{}") }
        val photos = File(ctx.filesDir, "images-restoring-1").apply { mkdirs() }
        val shared = BackupLeftovers.newShareFolder(ctx)
        BackupLeftovers.clear(ctx, startedAt = 0)
        assertTrue("may be in use", half.exists() && photos.exists())
        BackupLeftovers.clear(ctx, startedAt = System.currentTimeMillis() + 60_000)
        assertFalse(half.exists())
        assertFalse(photos.exists())
        assertTrue("a backup is never cleared", daily.exists())
        assertTrue("a shared backup stays a day", shared.exists())
        BackupLeftovers.clear(ctx, startedAt = System.currentTimeMillis() + 25 * hour)
        assertFalse(shared.exists())
    }

    @Test fun anEmptyBackupIsCalledOutBeforeItReplacesTheShop() {
        addRice()
        val empty = File(ctx.cacheDir, "empty.json").apply {
            writeText(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        }
        assertTrue(AutoBackup.contents({ empty.inputStream() }, "").isEmpty)
        rule.runOnUiThread { ctx.setContent { RestoreBackupDialog({ empty.inputStream() }) {} } }
        waitFor("This backup is empty.")
        assertTrue(exists("In the backup: 0 items · 0 bills"))
        assertTrue(exists("Your shop now: 1 item · 0 bills"))
    }

    @Test fun onlyAFewBeforeRestoreCopiesAreKept() {
        addRice()
        repeat(5) { i ->
            var lines: ((SnapshotWriter) -> Unit)? = null
            rule.runOnUiThread { lines = testShop.backupLines() }
            AutoBackup.saveBeforeRestore(testShop, ctx, checkNotNull(lines), Date(1_000_000L + i * 1_000L))
        }
        assertEquals(3, AutoBackup.list(ctx).count { AutoBackup.isBeforeRestore(it) })
    }

    @Test fun twoRestoresInTheSameSecondKeepSeparateUndoCopies() {
        addRice()
        var lines: ((SnapshotWriter) -> Unit)? = null
        rule.runOnUiThread { lines = testShop.backupLines() }
        val at = Date(1_000_000L)
        val first = AutoBackup.saveBeforeRestore(testShop, ctx, checkNotNull(lines), at)
        val second = AutoBackup.saveBeforeRestore(testShop, ctx, checkNotNull(lines), at)
        assertFalse(first == second)
        assertTrue(first.isFile)
        assertTrue(second.isFile)
        assertEquals(2, AutoBackup.list(ctx).count { AutoBackup.isBeforeRestore(it) })
    }

    @Test fun theChosenFolderKeepsAMonthOfDailyCopies() {
        fun f(name: String, id: String = name) = BackupFolder.File(name, id)
        val days = (1..31).map { d -> f("StockBook_auto_2026-11-%02d.json".format(d)) }
        val others = listOf(f("StockBook_backup_20261130_1331.zip"), f("notes.txt"), f("StockBook_auto_x.json"))
        val today = f("StockBook_auto_2026-12-01.json", "new")
        val earlierToday = f("StockBook_auto_2026-12-01.json", "old")
        val sameDayCopy = f("StockBook_auto_2026-12-01 (1).json")
        val gone = BackupFolder.toDelete(days + others + listOf(today, earlierToday, sameDayCopy), newestId = "new")
        val expected = setOf(
            "old",
            "StockBook_auto_2026-12-01 (1).json",
            "StockBook_auto_2026-11-01.json",
            "StockBook_auto_2026-11-02.json",
        )
        assertEquals("today's earlier copies, and the days past the newest 30 (today included)", expected, gone.toSet())
        assertTrue("other files are never touched", others.none { it.id in gone })
        assertTrue("the new copy stays", "new" !in gone)
    }
}
