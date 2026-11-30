package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.util.Books
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Files written by today's version must keep loading with the same numbers after the storage format changes (money
 * as whole paise is next). fixtures/v3 holds a version-3 data file and journal and a backup, recorded once from a
 * small shop full of awkward amounts; expected.txt holds every balance, stock and total they must give.
 *
 * FIXTURE_RECORD=1 records them again: only do that before a format change, never to make a change pass.
 */
class OldFormatsTest {
    private val fixtures = File("src/test/resources/fixtures/v3")
    private val day = 86_400_000L
    private val start = 1_743_445_800_000L // 1 Apr 2025, 00:00 in India

    @Test fun oldDataFilesAndBackupsLoadWithTheSameNumbers() {
        if (System.getenv("FIXTURE_RECORD") == "1") {
            record()
            return
        }
        val expected = File(fixtures, "expected.txt").readText().replace("\r\n", "\n")

        val dir = Files.createTempDirectory("v3").toFile()
        listOf("stockbook.json", "stockbook.log").forEach { File(fixtures, it).copyTo(File(dir, it)) }
        testShop.reopen(dir)
        assertEquals("data file + journal", expected, summary())

        testShop.reopen(Files.createTempDirectory("restore").toFile())
        testShop.restore(File(fixtures, "backup.json").readText())
        assertEquals("backup", expected, summary())
    }

    /**
     * Upgrading: version 3.0's files open, are saved again in today's format (a new snapshot, then more journal
     * lines), and open again with exactly the same numbers.
     */
    @Test fun oldDataFilesSavedInTodaysFormatReloadWithTheSameNumbers() {
        if (System.getenv("FIXTURE_RECORD") == "1") return
        val expected = File(fixtures, "expected.txt").readText().replace("\r\n", "\n")
        val dir = Files.createTempDirectory("upgrade").toFile()
        listOf("stockbook.json", "stockbook.log").forEach { File(fixtures, it).copyTo(File(dir, it)) }
        testShop.reopen(dir)
        // Saved again: the whole shop as a new snapshot in today's format; the old journal is emptied.
        testShop.restore(testShop.toJson().toString())
        testShop.flush()
        val header = JSONObject(File(dir, "stockbook.json").readText().substringBefore('\n'))
        assertEquals("today's snapshot format", 3, header.optInt("version"))
        testShop.reopen(dir)
        assertEquals("after saving in today's format", expected, summary())
        // And a change saved on top goes to the journal and survives one more restart without moving the numbers.
        testShop.saveItem(testShop.item("i1")!!.copy(location = "Shelf 2"))
        testShop.flush()
        testShop.reopen(dir)
        assertEquals("Shelf 2", testShop.item("i1")!!.location)
        assertEquals("after one more save", expected, summary())
    }

    private fun record() {
        val dir = Files.createTempDirectory("rec").toFile()
        testShop.reopen(dir)
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings { it.copy(businessName = "Old Format Shop", state = "Madhya Pradesh", roundOff = true) }
        testShop.saveAccount(testShop.account(BANK_ACCOUNT)!!.copy(openingBalance = Paise.of(10_000.10)))
        val st = testShop.storeId
        val items = listOf(
            Item(
                id = "i1",
                storeId = st,
                name = "Rice",
                unit = "KG",
                openingStock = 12.5,
                purchasePrice = 41.37,
                gst = 5.0,
            ),
            Item(
                id = "i2",
                storeId = st,
                name = "Soap",
                openingStock = 3.0,
                purchasePrice = 0.1,
                gst = 18.0,
                cess = 1.0,
            ),
            Item(
                id = "i3",
                storeId = st,
                name = "Oil",
                unit = "LTR",
                openingStock = 0.0,
                purchasePrice = 133.33,
                gst = 12.0,
            ),
        )
        items.forEach { testShop.saveItem(it) }
        val ravi =
            Party(
                id = "p1",
                name = "Ravi",
                openingBalance = Paise.of(0.01),
                state = "Madhya Pradesh",
                createdAt = start,
            )
        val asha =
            Party(
                id = "p2",
                name = "Asha",
                type = PartyType.SUPPLIER,
                openingBalance = Paise.of(-2500.55),
                state = "Gujarat",
            )
        testShop.saveParty(ravi)
        testShop.saveParty(asha.copy(createdAt = start))
        fun line(i: Item, q: Double, p: Double, disc: Double = 0.0) =
            EntryLine(i.id, i.name, q, p, i.gst, i.unit, discPct = disc, cess = i.cess)
        val bills = listOf(
            Entry(
                id = "e1", type = EntryType.PURCHASE, storeId = st, partyId = "p2", igst = true, date = start + day,
                lines = listOf(line(items[0], 100.0, 40.005), line(items[2], 7.5, 133.335)), paid = Paise.of(1000.0),
                accountId = BANK_ACCOUNT,
            ),
            Entry(
                id = "e2", type = EntryType.SALE, storeId = st, partyId = "p1", date = start + 2 * day,
                lines = listOf(line(items[0], 2.75, 52.45, 2.5), line(items[1], 33.0, 0.15)),
                discount = Paise.of(1.11), charges = Paise.of(0.99), paid = Paise.of(50.0), accountId = CASH_ACCOUNT,
            ),
            Entry(
                id = "e3",
                type = EntryType.SALES_RETURN,
                storeId = st,
                partyId = "p1",
                date = start + 3 * day,
                lines = listOf(line(items[1], 3.0, 0.15)),
                accountId = CASH_ACCOUNT,
            ),
            Entry(
                id = "e4",
                type = EntryType.PAYMENT_IN,
                storeId = st,
                partyId = "p1",
                date = start + 4 * day,
                paid = Paise.of(0.1),
            ),
            Entry(
                id = "e5",
                type = EntryType.EXPENSE,
                storeId = st,
                date = start + 5 * day,
                paid = Paise.of(333.33),
                category = "Rent",
                accountId = CASH_ACCOUNT,
            ),
            Entry(
                id = "e6",
                type = EntryType.CONTRA,
                storeId = st,
                date = start + 6 * day,
                paid = Paise.of(0.07),
                accountId = CASH_ACCOUNT,
                toAccountId = BANK_ACCOUNT,
            ),
        )
        bills.forEach { e ->
            val rounds = !e.type.noItems
            testShop.saveEntry(
                if (rounds) e.copy(roundOff = Paise.of(Math.round(e.rawTotal.rupees()) - e.rawTotal.rupees())) else e,
            )
        }
        testShop.flush()
        // The snapshot was written after the restore; the bills above are in the journal.
        check(File(dir, "stockbook.log").readLines().size > 5) { "the journal should hold the later changes" }
        fixtures.mkdirs()
        listOf("stockbook.json", "stockbook.log").forEach { File(dir, it).copyTo(File(fixtures, it), overwrite = true) }
        // An older backup: one JSON object (newer backups hold the data file's lines).
        File(fixtures, "backup.json").writeText(testShop.toJson().toString())
        File(fixtures, "expected.txt").writeText(summary())
        println("fixtures recorded in ${fixtures.absolutePath}")
    }

    private fun m(v: Double?) = "%.2f".format(java.util.Locale.US, v ?: 0.0)

    private fun q(v: Double) = "%.3f".format(java.util.Locale.US, v)

    /**
     * Every number the shop shows, in a fixed order: money to the paisa, quantities to 3 places, average cost to 4,
     * so a change in how amounts are stored doesn't count as a difference unless a shown amount moves.
     */
    private fun summary(): String = buildString {
        val avg = testShop.avgCostMap()
        testShop.items.sortedBy { it.id }.forEach {
            val cost = "%.4f".format(java.util.Locale.US, avg[it.id])
            append("stock ${it.name} ${q(testShop.stockOf(it.id))} avg $cost\n")
        }
        testShop.parties.sortedBy { it.id }.forEach { append("party ${it.name} ${m(testShop.partyBalance(it))}\n") }
        testShop.accounts.sortedBy {
            it.id
        }.forEach { append("account ${it.name} ${m(testShop.accountBalance(it))}\n") }
        testShop.entries.sortedBy { it.id }.forEach { e ->
            append(
                "${e.id} ${e.type} sub ${m(
                    e.subtotal.rupees(),
                )} tax ${m(e.tax.rupees())} cess ${m(e.cess.rupees())} round ${m(e.roundOff.rupees())} ",
            )
            append("total ${m(e.billTotal.rupees())} paid ${m(e.paid.rupees())} due ${m(e.due.rupees())}\n")
        }
        Books.trialBalance(testShop.queries).forEach { append("tb ${it.ledger} (${it.group}) ${m(it.amount)}\n") }
    }
}
