package com.stockbook.app

import com.stockbook.app.data.Item
import com.stockbook.app.data.storage.EncryptedShopStorage
import com.stockbook.app.data.storage.FileShopStorage
import com.stockbook.app.data.storage.ShopStorage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * T2 (docs/PLAN_PROGRESS.md): a power cut after a new snapshot was moved in but before the journal was emptied left
 * the old journal, which was then played over the newer snapshot: old versions came back. Each snapshot now has an
 * epoch and the journal names it, so a left-over journal is set aside. Plain and encrypted files alike.
 */
class JournalEpochTest {
    /** Rice v1 in the journal, then a snapshot with Rice v2; returns the folder and the old journal's bytes. */
    private fun shop(open: (File) -> ShopStorage): Pair<File, ByteArray> {
        val dir = Files.createTempDirectory("epoch").toFile()
        testShop.reopen(open(dir))
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        val rice = Item(id = "rice", storeId = testShop.storeId, name = "Rice v1")
        testShop.saveItem(rice)
        testShop.saveItem(Item(id = "dal", storeId = testShop.storeId, name = "Dal"))
        testShop.flush()
        val journal = journalFile(dir)
        val old = journal.readBytes()
        // Rice changes and Dal is deleted; then a full snapshot is written (and the journal emptied).
        testShop.saveItem(testShop.item("rice")!!.copy(name = "Rice v2"))
        testShop.deleteItem("dal")
        testShop.restore(testShop.toJson().toString())
        testShop.flush()
        return dir to old
    }

    private fun journalFile(dir: File) =
        listOf(File(dir, "stockbook.log"), File(dir, "stockbook.enc.log")).first { it.exists() }

    private fun aLeftOverJournalIsSetAside(open: (File) -> ShopStorage) {
        val (dir, oldJournal) = shop(open)
        // The power went off after the new snapshot was moved in, before the journal was emptied.
        journalFile(dir).writeBytes(oldJournal)
        testShop.reopen(open(dir))
        assertEquals("the snapshot's version, not the old journal's", "Rice v2", testShop.item("rice")!!.name)
        assertNull("a deleted record does not come back", testShop.item("dal"))
        assertTrue(testShop.loadNotice.orEmpty().contains("lost power"))
        assertTrue("a copy of the old journal is kept", dir.listFiles()!!.any { it.name.contains(".skipped-") })
    }

    @Test fun plainFiles() = aLeftOverJournalIsSetAside { FileShopStorage(it) }

    @Test fun encryptedFiles() {
        val key = ByteArray(32) { it.toByte() }
        aLeftOverJournalIsSetAside { EncryptedShopStorage(it, key) }
    }

    /**
     * ECC review #1: the old journal stayed on disk after it was set aside, so every bill saved after that went in
     * behind its line and was set aside at the next start. The shop is now written again in full straight away.
     */
    @Test fun billsSavedAfterAPowerCutSurviveTheNextStart() {
        val (dir, oldJournal) = shop { FileShopStorage(it) }
        journalFile(dir).writeBytes(oldJournal)
        testShop.reopen(FileShopStorage(dir))
        testShop.saveItem(Item(id = "oil", storeId = testShop.storeId, name = "Oil"))
        testShop.flush()
        testShop.reopen(FileShopStorage(dir))
        assertEquals(setOf("Rice v2", "Oil"), testShop.items.map { it.name }.toSet())
        assertNull("the power cut is told once, not at every start", testShop.loadNotice)
    }

    /** As above, when the left-over journal held only its first line: nothing is set aside, but it still names the
     *  older snapshot. */
    @Test fun aLeftOverJournalWithNoChangesIsReplacedToo() {
        val (dir, oldJournal) = shop { FileShopStorage(it) }
        val firstLine = String(oldJournal).lineSequence().first()
        assertTrue(firstLine.contains("\"epoch\""))
        journalFile(dir).writeText(firstLine + "\n")
        testShop.reopen(FileShopStorage(dir))
        testShop.saveItem(Item(id = "oil", storeId = testShop.storeId, name = "Oil"))
        testShop.flush()
        testShop.reopen(FileShopStorage(dir))
        assertEquals(setOf("Rice v2", "Oil"), testShop.items.map { it.name }.toSet())
    }

    @Test fun theJournalOfTheSnapshotIsStillPlayed() {
        val (dir, _) = shop { FileShopStorage(it) }
        testShop.saveItem(Item(id = "oil", storeId = testShop.storeId, name = "Oil"))
        testShop.flush()
        testShop.reopen(FileShopStorage(dir))
        assertEquals(setOf("Rice v2", "Oil"), testShop.items.map { it.name }.toSet())
        assertNull(testShop.loadNotice)
    }

    /** Files from before epochs: the snapshot header has none and the journal no epoch line; the journal is played. */
    @Test fun olderFilesAreReadAsBefore() {
        val (dir, _) = shop { FileShopStorage(it) }
        val snap = File(dir, "stockbook.json")
        val lines = snap.readLines()
        val head = JSONObject(lines.first()).apply { remove("epoch") }
        snap.writeText((listOf(head.toString()) + lines.drop(1)).joinToString("\n") + "\n")
        File(dir, "stockbook.log").writeText(
            JSONObject().put("op", "put").put("t", "items").put(
                "v",
                Item(id = "salt", storeId = testShop.storeId, name = "Salt").toJson(),
            ).toString() + "\n",
        )
        testShop.reopen(FileShopStorage(dir))
        assertTrue(testShop.items.any { it.name == "Salt" })
        assertNull(testShop.loadNotice)
    }
}
