package com.stockbook.app

import com.stockbook.app.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The journal storage: survives restarts and power cuts, and stays fast with a busy shop's year of data. */
class StorageTest {
    private fun dir(): File = Files.createTempDirectory("sb").toFile()

    @Test fun journalSurvivesRestartDeleteAndTornLine() {
        val d = dir()
        Db.reopen(d)
        val rice = Item(storeId = Db.storeId, name = "Rice", openingStock = 10.0, salePrice = 50.0).also {
            Db.saveItem(it)
        }
        val ravi = Party(name = "Ravi").also { Db.saveParty(it) }
        val sale =
            Entry(
                type = EntryType.SALE,
                storeId = Db.storeId,
                partyId = ravi.id,
                lines = listOf(EntryLine(rice.id, "Rice", 3.0, 50.0, 0.0, "PCS")),
                paid = Paise.of(100.0),
            )
        Db.saveEntry(sale)
        Db.saveEntry(Entry(type = EntryType.EXPENSE, storeId = Db.storeId, paid = Paise.of(40.0), category = "Rent"))
        Db.updateSettings { it.copy(businessName = "Journal Shop") }
        Db.flush()
        assertTrue(File(d, "stockbook.log").length() > 0)

        Db.reopen(d)
        assertEquals("Journal Shop", Db.settings.businessName)
        assertEquals(2, Db.entries.size)
        assertEquals(7.0, Db.stockOf(rice.id), 1e-9)
        assertEquals(50.0, Db.partyBalance(Db.party(ravi.id)!!), 1e-9)

        Db.deleteEntry(sale.id)
        Db.flush()
        File(d, "stockbook.log").appendText("{\"op\":\"put\",\"t\":\"entr") // power cut in the middle of a write
        Db.reopen(d)
        assertEquals(1, Db.entries.size)
        assertEquals(10.0, Db.stockOf(rice.id), 1e-9)
    }

    @Test fun busyShopYearSavesFast() {
        val d = dir()
        Db.reopen(d)
        val items = (1..800).map {
            Item(storeId = Db.storeId, name = "Item $it", openingStock = 500.0, salePrice = 50.0, gst = 5.0)
        }
        val parties = (1..300).map { Party(name = "Party $it") }
        val base = JSONObject().put("stores", JSONArray().put(Db.currentStore.toJson()))
            .put("items", JSONArray(items.map { it.toJson() })).put("parties", JSONArray(parties.map { it.toJson() }))
        val n = 36_000 // about 100 bills a day for a year
        base.put(
            "entries",
            JSONArray(
                (0 until n).map { k ->
                    Entry(
                        id = "e$k",
                        type = EntryType.SALE,
                        number = k + 1,
                        storeId = Db.storeId,
                        partyId = parties[k % 300].id,
                        lines = (0 until 4).map { j ->
                            items[(k + j) % 800].let { EntryLine(it.id, it.name, 2.0, 50.0, 5.0, it.unit) }
                        },
                    ).toJson()
                },
            ),
        )
        // An old-style single-JSON file still opens.
        File(d, "stockbook.json").writeText(base.toString())
        File(d, "stockbook.log").writeText("")
        Db.reopen(d)
        assertEquals(n, Db.entries.size)
        Db.restore(base.toString())
        Db.flush()
        val snapLines = File(d, "stockbook.json").readLines()
        assertEquals(3, JSONObject(snapLines.first()).getInt("version"))
        assertTrue("new snapshot is one record per line", snapLines.size > n)
        val tl = System.nanoTime()
        Db.reopen(d)
        val loadMs = (System.nanoTime() - tl) / 1e6
        File(
            "build/load-time.txt",
        ).writeText(
            "Opening a year of data (36,000 bills): %.0f ms on %d cores\n".format(
                loadMs,
                Runtime.getRuntime().availableProcessors(),
            ),
        )
        assertEquals(n, Db.entries.size)
        assertTrue("opening took $loadMs ms", loadMs < 4000)

        // one more bill: only that bill is written. The first save after opening also warms up the JVM, which
        // varies with what else the machine runs (tests run side by side), so it is not timed; the fastest of the
        // next three saves must stay far below what rewriting 36,000 bills would take.
        fun saveOne() = Db.saveEntry(
            Entry(
                type = EntryType.SALE,
                storeId = Db.storeId,
                lines = listOf(EntryLine(items[0].id, items[0].name, 1.0, 50.0, 5.0, "PCS")),
                paid = Paise.of(52.5),
            ),
        )
        saveOne()
        val ms = (1..3).minOf {
            val t0 = System.nanoTime()
            saveOne()
            (System.nanoTime() - t0) / 1e6
        }
        Db.flush()
        assertTrue("saving one bill took $ms ms", ms < 150)
        assertEquals(8, File(d, "stockbook.log").readLines().size) // 4 bills, each with its activity-log row

        // totals come from the cache until something changes
        Db.stockMap()
        Db.partyBalances()
        val t1 = System.nanoTime()
        repeat(300) {
            Db.partyBalance(parties[it])
            Db.stockOf(items[it].id)
        }
        val cached = (System.nanoTime() - t1) / 1e6
        assertTrue("300 balance lookups took $cached ms", cached < 50)
        assertEquals(500.0 - 2.0 * (n * 4 / 800) - 4.0, Db.stockOf(items[0].id), 1e-6)
    }
}
