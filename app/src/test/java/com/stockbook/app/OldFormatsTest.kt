package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.Books
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    /**
     * Version 3.0 itself (the v3.0 tag) wrote these files: its data file (one JSON object, as versions before 3.0
     * did) and journal, its automatic .json backup and its full .zip backup. expected.txt was written by version
     * 3.0 from its own sums, so this proves today's code shows exactly what 3.0 showed. There was never a 2.x
     * release in this repository: the oldest real files are 3.0's.
     */
    @Test fun version30FilesShowWhatVersion30Showed() {
        val dir30 = File("src/test/resources/fixtures/3.0")
        val expected = File(dir30, "expected.txt").readText().replace("\r\n", "\n")

        testShop.reopen(copyOf(dir30, "stockbook.json", "stockbook.log"))
        assertEquals("3.0 data file + journal", expected, summary())
        assertEquals("Version 3.0 Shop", testShop.settings.businessName)

        listOf("backup.json", "backup.zip").forEach { name ->
            testShop.reopen(Files.createTempDirectory("restore30").toFile())
            AutoBackup.restoreAny(testShop, File(dir30, name).readBytes())
            assertEquals("3.0 $name", expected, summary())
        }
    }

    /**
     * Version 3.1's files: the newer parts of a shop too (an old unpaid bill, a held bill, an archived item, a
     * second unit, prices including GST) and a password-locked backup. Recorded with FIXTURE_RECORD=1 before 3.1
     * was released; record it again only if 3.1's file format changes before its release, never after.
     */
    @Test fun version31FilesLoadWithTheSameNumbers() {
        if (System.getenv("FIXTURE_RECORD") == "1") {
            record31()
            return
        }
        val dir31 = File("src/test/resources/fixtures/3.1")
        val expected = File(dir31, "expected.txt").readText().replace("\r\n", "\n")

        testShop.reopen(copyOf(dir31, "stockbook.json", "stockbook.log"))
        assertEquals("3.1 data file + journal", expected, summary())

        testShop.reopen(Files.createTempDirectory("restore31").toFile())
        AutoBackup.restoreAny(testShop, File(dir31, "backup.zip").readBytes())
        assertEquals("3.1 backup", expected, summary())

        testShop.reopen(Files.createTempDirectory("restore31locked").toFile())
        AutoBackup.restoreAny(testShop, File(dir31, "backup-locked.zip").readBytes(), LOCKED_PASSWORD)
        assertEquals("3.1 locked backup", expected, summary())
    }

    /** Every release adds its own sample (road-to-10 task E3): this version's folder must exist before it ships. */
    @Test fun thisVersionHasASampleOfItsFiles() {
        val version = Regex("""versionName = "([^"]+)"""").find(File("build.gradle.kts").readText())!!.groupValues[1]
        val folder = File("src/test/resources/fixtures/$version")
        assertTrue("add fixtures/$version (see version31FilesLoadWithTheSameNumbers)", folder.isDirectory)
        assertTrue(File(folder, "expected.txt").isFile && File(folder, "stockbook.json").isFile)
    }

    private fun copyOf(from: File, vararg names: String): File {
        val dir = Files.createTempDirectory("old").toFile()
        names.forEach { File(from, it).copyTo(File(dir, it)) }
        return dir
    }

    private fun record31() {
        val out = File("src/test/resources/fixtures/3.1")
        val dir = Files.createTempDirectory("rec31").toFile()
        testShop.reopen(dir)
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings { it.copy(businessName = "Version 3.1 Shop", state = "Maharashtra", roundOff = true) }
        testShop.saveAccount(testShop.account(BANK_ACCOUNT)!!.copy(openingBalance = Paise.of(25_000.25)))
        val st = testShop.storeId
        val items = listOf(
            Item(
                id = "i1", storeId = st, name = "Atta", unit = "KG", openingStock = 50.0, purchasePrice = 38.4,
                gst = 5.0,
            ),
            Item(
                id = "i2", storeId = st, name = "Cold Drink 750 ml", unit = "BOX", secUnit = "PCS", conversion = 24.0,
                openingStock = 2.0, purchasePrice = 720.0, salePrice = 42.0, gst = 40.0, priceInclGst = true,
            ),
            Item(
                id = "i3", storeId = st, name = "Detergent 1 kg", openingStock = 10.0, purchasePrice = 92.5,
                gst = 18.0,
            ),
            Item(id = "i4", storeId = st, name = "Loose Sugar", unit = "KG", openingStock = 30.0, purchasePrice = 41.0),
        )
        items.forEach { testShop.saveItem(it) }
        testShop.saveParty(
            Party(
                id = "p1", name = "Meena", openingBalance = Paise.of(1_500.0), state = "Maharashtra",
                createdAt = start,
            ),
        )
        testShop.saveParty(
            Party(
                id = "p2", name = "Patel Wholesale", type = PartyType.SUPPLIER, openingBalance = Paise.of(-4_000.4),
                state = "Gujarat", createdAt = start,
            ),
        )
        fun line(i: Item, q: Double, p: Double, disc: Double = 0.0) =
            EntryLine(i.id, i.name, q, p, i.gst, i.unit, discPct = disc, cess = i.cess)
        val bills = listOf(
            Entry(
                id = "f1", type = EntryType.OLD_RECEIVABLE, storeId = st, partyId = "p1", oldBillRef = "OLD-17",
                oldDueAmount = Paise.of(1_000.0), openingApplied = Paise.of(1_000.0), date = start - 30 * day,
                dueDate = start - 15 * day,
            ),
            Entry(
                id = "f2", type = EntryType.PURCHASE, storeId = st, partyId = "p2", igst = true, date = start + day,
                lines = listOf(line(items[0], 25.0, 37.95), line(items[2], 12.0, 91.255)), paid = Paise.of(500.0),
                accountId = BANK_ACCOUNT,
            ),
            Entry(
                id = "f3", type = EntryType.SALE, storeId = st, partyId = "p1", date = start + 2 * day,
                lines = listOf(line(items[1], 0.5, 720.0), line(items[3], 2.25, 44.0), line(items[0], 1.5, 46.0, 2.0)),
                paid = Paise.of(200.0), accountId = CASH_ACCOUNT,
            ),
            Entry(
                id = "f4", type = EntryType.PAYMENT_IN, storeId = st, partyId = "p1", date = start + 3 * day,
                paid = Paise.of(700.0), accountId = BANK_ACCOUNT,
            ),
            Entry(
                id = "f5", type = EntryType.SALE, storeId = st, date = start + 4 * day,
                lines = listOf(line(items[2], 1.0, 110.0)), paid = Paise.of(130.0), accountId = BANK_ACCOUNT,
            ),
        )
        bills.forEach { e ->
            val rounds = !e.type.noItems && e.lines.isNotEmpty()
            testShop.saveEntry(
                if (rounds) e.copy(roundOff = Paise.of(Math.round(e.rawTotal.rupees()) - e.rawTotal.rupees())) else e,
            )
        }
        // Later changes in the journal: an archived item and a bill on hold.
        testShop.saveItem(testShop.item("i4")!!.copy(archived = true))
        testShop.updateSettings {
            val held = Entry(id = "h1", type = EntryType.SALE, storeId = st, lines = listOf(line(items[0], 3.0, 46.0)))
            it.copy(held = listOf(held))
        }
        testShop.flush()
        check(File(dir, "stockbook.log").readLines().size > 5) { "the journal should hold the later changes" }
        out.mkdirs()
        listOf("stockbook.json", "stockbook.log").forEach { File(dir, it).copyTo(File(out, it), overwrite = true) }
        File(out, "backup.zip").writeBytes(AutoBackup.fullZip(testShop))
        testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey(LOCKED_PASSWORD)) }
        File(out, "backup-locked.zip").writeBytes(AutoBackup.fullZip(testShop))
        testShop.updateSettings { it.copy(backupKey = "") }
        File(out, "expected.txt").writeText(summary())
        println("fixtures recorded in ${out.absolutePath}")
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
        // Parts of a shop that older versions didn't have: only written when a file has them.
        testShop.items.sortedBy { it.id }.filter { it.archived || it.conversion > 0 || it.priceInclGst }.forEach {
            append("item ${it.name} 1 ${it.unit} = ${q(it.conversion)} ${it.secUnit} archived ${it.archived} ")
            append("incl ${it.priceInclGst}\n")
        }
        testShop.entries.filter { it.oldBillRef.isNotEmpty() }.sortedBy { it.id }.forEach { e ->
            val party = testShop.parties.single { it.id == e.partyId }
            val left = testShop.outstandingBills(party).firstOrNull { it.first.id == e.id }?.second
            append("old bill ${e.id} ${e.oldBillRef} ${m(e.oldDueAmount.rupees())} from opening ")
            append("${m(e.openingApplied.rupees())} unpaid ${m(left)}\n")
        }
        testShop.settings.held.sortedBy {
            it.id
        }.forEach { append("held ${it.id} total ${m(it.billTotal.rupees())}\n") }
    }

    private companion object {
        /** The password of the locked 3.1 sample backup (a test value, in the test only). */
        const val LOCKED_PASSWORD = "old-files-3.1"
    }
}
