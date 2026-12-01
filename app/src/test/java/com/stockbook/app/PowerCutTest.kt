package com.stockbook.app

import com.stockbook.app.data.Item
import com.stockbook.app.data.ShopData
import com.stockbook.app.data.storage.DiskWrite
import com.stockbook.app.data.storage.EncryptedShopStorage
import com.stockbook.app.data.storage.FileShopStorage
import com.stockbook.app.data.storage.ShopStorage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * G3 (docs/PLAN_PROGRESS.md): the power goes off at every point of a save, for plain and encrypted files. Opening
 * again must give the shop as it was before that save or as it was after it, never a mix: after the temporary file is
 * written, after the old snapshot is moved to .bak, after the new one is moved in, before and after the journal is
 * replaced, and in the middle of a journal line.
 */
class PowerCutTest {
    private class PowerCut : RuntimeException("power cut")

    private val key = ByteArray(32) { (it * 7).toByte() }

    @After fun powerBack() {
        DiskWrite.powerCut = null
    }

    private val before = setOf("Rice", "Dal")
    private val after = setOf("Rice v2", "Oil")

    /** A shop on disk with Rice in the snapshot and Dal in the journal. */
    private fun shop(open: (File) -> ShopStorage): File {
        val dir = Files.createTempDirectory("powercut").toFile()
        testShop.reopen(open(dir))
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.saveItem(Item(id = "rice", storeId = testShop.storeId, name = "Rice"))
        testShop.restore(testShop.toJson().toString())
        testShop.saveItem(Item(id = "dal", storeId = testShop.storeId, name = "Dal"))
        testShop.flush()
        assertEquals(before, read(dir, open))
        return dir
    }

    /** What a phone switched on again finds in [dir]. */
    private fun read(dir: File, open: (File) -> ShopStorage): Set<String> {
        val phone = ShopData()
        phone.reopen(open(dir))
        return phone.items.map { it.name }.toSet()
    }

    /** From now on the power is off from the [n]th time [step] is reached on a file named [name]. */
    private fun cutAt(step: DiskWrite.Step, name: String, n: Int = 1) {
        var seen = 0
        var off = false
        DiskWrite.powerCut = { s, f ->
            if (off) throw PowerCut()
            if (s == step && f.name == name && ++seen == n) {
                off = true
                throw PowerCut()
            }
        }
    }

    /** The whole change as one full snapshot (as after a restore or a compaction). */
    private fun changeBySnapshot() {
        val json = testShop.toJson()
        val items = JSONArray()
            .put(Item(id = "rice", storeId = testShop.storeId, name = "Rice v2").toJson())
            .put(Item(id = "oil", storeId = testShop.storeId, name = "Oil").toJson())
        testShop.restore(json.put("items", items).toString())
        testShop.flush()
    }

    private fun snapshotPoints(snap: String, log: String) = listOf(
        DiskWrite.Step.TEMP_WRITTEN to snap,
        DiskWrite.Step.OLD_KEPT to snap,
        DiskWrite.Step.NEW_MOVED_IN to snap, // the new snapshot is in; the old journal is still there
        DiskWrite.Step.START to log, // just before the journal is replaced
        DiskWrite.Step.TEMP_WRITTEN to log,
        DiskWrite.Step.NEW_MOVED_IN to log,
    )

    private fun everyPointGivesBeforeOrAfter(open: (File) -> ShopStorage, snap: String, log: String) {
        for ((step, file) in snapshotPoints(snap, log)) {
            val dir = shop(open)
            cutAt(step, file)
            changeBySnapshot()
            DiskWrite.powerCut = null
            val found = read(dir, open)
            assertTrue("cut at $step of $file: $found", found == before || found == after)
        }
        // A cut in the middle of a journal line: the torn line is left out.
        val dir = shop(open)
        cutAt(DiskWrite.Step.HALF_APPENDED, log)
        testShop.saveItem(Item(id = "salt", storeId = testShop.storeId, name = "Salt"))
        testShop.flush()
        DiskWrite.powerCut = null
        assertEquals(before, read(dir, open))
    }

    @Test fun plainFiles() = everyPointGivesBeforeOrAfter({ FileShopStorage(it) }, "stockbook.json", "stockbook.log")

    @Test fun encryptedFiles() =
        everyPointGivesBeforeOrAfter({ EncryptedShopStorage(it, key) }, "stockbook.enc", "stockbook.enc.log")

    /** Without T2's epoch the cut after the new snapshot moved in brought back Dal and the old Rice. */
    @Test fun theCutT2FoundGivesTheNewSnapshot() {
        val open: (File) -> ShopStorage = { FileShopStorage(it) }
        val dir = shop(open)
        cutAt(DiskWrite.Step.NEW_MOVED_IN, "stockbook.json")
        changeBySnapshot()
        DiskWrite.powerCut = null
        assertEquals(after, read(dir, open))
    }
}
