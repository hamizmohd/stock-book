package com.stockbook.app

import com.stockbook.app.data.Item
import com.stockbook.app.data.Party
import com.stockbook.app.data.ShopData
import com.stockbook.app.data.storage.EncryptedShopStorage
import com.stockbook.app.data.storage.FileShopStorage
import com.stockbook.app.data.storage.ShopStorage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.random.Random

/**
 * T4 (Road to 10): a property test for the journal. In each random case a shop makes a random run of saves (each
 * one a line added to the journal), then the journal is cut at a random byte, as a power cut or a full disk leaves
 * it. Opening the shop again must give exactly the shop as it was after one of those saves (never a mix, never an
 * error), keeping every save whose line was written in full; and the shop must keep saving normally afterwards.
 * Every point of a single save (snapshot, temporary files, renames) is covered by PowerCutTest.
 */
class JournalCutPropertyTest {
    private val key = ByteArray(32) { (it * 11).toByte() }

    /** What the owner would see: every item and party. */
    private fun books(p: ShopData): List<String> =
        (p.items.map { "${it.id}=${it.name}/${it.salePrice}" } + p.parties.map { "${it.id}=${it.name}/${it.phone}" })
            .sorted()

    private fun open(storage: ShopStorage) = ShopData().apply {
        reopen(storage)
        session.unlocked = true
    }

    private fun everyCutGivesAShopThatExisted(storage: (File) -> ShopStorage, journalName: String, cases: Int) {
        repeat(cases) { seed ->
            val rnd = Random(seed)
            val dir = Files.createTempDirectory("journalcut").toFile()
            val shop = open(storage(dir))
            shop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            shop.flush()
            val journal = File(dir, journalName)
            // The shop after each save, with the journal's length at that moment.
            val states = mutableListOf(books(shop) to journal.length())
            repeat(1 + rnd.nextInt(12)) { n ->
                when (rnd.nextInt(4)) {
                    0 -> shop.saveItem(Item(id = "i$n", storeId = shop.storeId, name = "Item $n"))

                    1 -> shop.items.randomOrNull(rnd)?.let {
                        shop.saveItem(it.copy(salePrice = rnd.nextInt(500).toDouble()))
                    }

                    2 -> shop.items.randomOrNull(rnd)?.let { shop.deleteItem(it.id) }

                    else -> shop.saveParty(
                        Party(id = "p${rnd.nextInt(3)}", name = "Party", phone = "${rnd.nextInt(1000)}"),
                    )
                }
                shop.flush()
                states += books(shop) to journal.length()
            }
            val cut = rnd.nextLong(states.first().second, journal.length() + 1)
            val written = journal.readBytes()
            RandomAccessFile(journal, "rw").use { it.setLength(cut) }

            val reopened = open(storage(dir))
            val found = books(reopened)
            // Every save whose journal line was written in full before the cut is kept. A line that lost only its
            // line break, or (locked) the "=" padding at the end of its text, still holds the whole save, so keeping
            // that save too is right.
            val kept = states.indexOfLast { it.second <= cut }
            val alsoWhole = states.getOrNull(kept + 1)?.takeIf { next ->
                (cut until next.second).all { written[it.toInt()].toInt().toChar() in "=\n" }
            }?.first
            assertTrue(
                "seed $seed: journal cut at byte $cut of ${states.last().second}: $found",
                found == states[kept].first || found == alsoWhole,
            )

            // The torn end must not spoil the next save.
            reopened.saveItem(Item(id = "after", storeId = reopened.storeId, name = "After the cut"))
            reopened.flush()
            val again = books(open(storage(dir)))
            assertTrue("seed $seed: a save after the cut is kept", again.any { it.startsWith("after=") })
            assertEquals("seed $seed: nothing else changes", found, again.filterNot { it.startsWith("after=") })
            dir.deleteRecursively()
        }
    }

    @Test fun plainJournal() = everyCutGivesAShopThatExisted({ FileShopStorage(it) }, "stockbook.log", CASES)

    @Test fun encryptedJournal() =
        everyCutGivesAShopThatExisted({ EncryptedShopStorage(it, key) }, "stockbook.enc.log", CASES)

    private companion object {
        /** Random cases per property; -Dstockbook.propertyCases=N runs more (as a long nightly run would). */
        val CASES = System.getProperty("stockbook.propertyCases")?.toIntOrNull() ?: 300
    }
}
