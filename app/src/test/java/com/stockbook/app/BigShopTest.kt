package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.assistant.AssistantIndex
import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.HelpSearch
import com.stockbook.app.data.assistant.IntentParser
import com.stockbook.app.data.assistant.PeriodWord
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.ui.assistant.AssistantAnswer
import com.stockbook.app.ui.assistant.AssistantAnswerer
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.MemoryDeviceKey
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Four years of a busy shop on a phone's memory: 100 bills a day with 4 items each (144,000 bills), a full activity log
 * (its newest 5,000 rows), 2,000 items, 1,000 parties. The shop opens, saves a bill, writes its data file again, makes and checks a
 * password-locked backup with photos, turns data encryption on and opens that, and restores the backup, all inside
 * the heap a phone gives an app.
 *
 * Runs on its own with a 384 MB heap (`testDebugBigShopTests`, see app/build.gradle.kts; the app asks for a large
 * heap, which most phones give as 512 MB or more): if any of these ever needs the whole shop in memory more than once
 * again, it runs out of memory and fails. On 30 Nov 2026 it held about 155 MB throughout. Before the data file was
 * read and written line by line, opening one year of such a shop peaked at about 380 MB and four years at over 2 GB.
 */
class BigShopTest {
    private val bills = 144_000
    private val auditRows = com.stockbook.app.data.repo.AuditRepository.MAX

    /** Writes the shop's data file straight to disk, a line at a time, the way the app writes it. */
    private fun writeFourYears(dir: File): Pair<String, String> {
        val store = Store(name = "Main Store")
        val items = (1..2_000).map {
            Item(
                storeId = store.id, name = "Item $it", unit = "PCS", salePrice = 50.0, purchasePrice = 40.0,
                openingStock = 1e6,
            )
        }
        val parties = (1..1_000).map { Party(name = "Party $it", phone = "98765${it.toString().padStart(5, '0')}") }
        val start = System.currentTimeMillis() - 4L * 365 * 86_400_000
        File(dir, "stockbook.json").bufferedWriter().use { w ->
            fun line(t: String, at: Long, v: JSONObject) {
                w.write(t)
                w.write("\t$at\t$at\t")
                w.write(v.toString())
                w.write("\n")
            }
            val settings = Settings(businessName = "Big Shop", currentStoreId = store.id, autoBackup = false)
            val head = JSONObject().put("version", 3).put("settings", settings.toJson()).put("_tombs", JSONObject())
            w.write(head.toString())
            w.write("\n")
            line("stores", 1, store.toJson())
            items.forEach { line("items", 1, it.toJson()) }
            parties.forEach { line("parties", 1, it.toJson()) }
            val ids = ArrayList<String>(bills)
            for (k in 0 until bills) {
                val e = Entry(
                    type = EntryType.SALE, number = k + 1, storeId = store.id, partyId = parties[k % 1_000].id,
                    date = start + k * 864_000L, createdBy = "Owner",
                    lines = (0 until 4).map { j ->
                        items[(k * 7 + j) % 2_000].let { EntryLine(it.id, it.name, 2.0, 50.0, 5.0, it.unit) }
                    },
                    paid = Paise.of(420.0),
                )
                ids += e.id
                line("entries", start + k, e.toJson())
            }
            // The activity log keeps its newest rows only (AuditRepository.MAX), as on a phone.
            for (k in bills - auditRows until bills) {
                val row =
                    Audit(at = start + k, by = "Owner", action = "add", entryId = ids[k], summary = "S-${k + 1} added")
                line("audits", start + k, row.toJson())
            }
        }
        return items[0].id to store.id
    }

    @Test fun fourYearsOfABusyShopFitInAPhonesMemory() {
        val dir = Files.createTempDirectory("big-shop").toFile()
        val (itemId, storeId) = writeFourYears(dir)
        if (System.getProperty("stockbook.performanceFixture") == "true") {
            val fixture = File("build/performance-fixture/stockbook_4y.json")
            checkNotNull(fixture.parentFile).mkdirs()
            File(dir, "stockbook.json").copyTo(fixture, overwrite = true)
        }
        val report = StringBuilder()
        fun step(name: String, f: () -> Unit) {
            val t0 = System.nanoTime()
            f()
            System.gc()
            val used = Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) / 1_048_576 }
            report.append("%-34s %6.1f s   %4d MB in use%n".format(name, (System.nanoTime() - t0) / 1e9, used))
        }
        testShop.session.lock()
        testShop.deviceKey = null

        step("open (144,000 bills)") { testShop.reopen(dir) }
        assertEquals(bills, testShop.entries.size)
        assertEquals(auditRows, testShop.audits.size)

        step("assistant on four years of bills") {
            val index = AssistantIndex(testShop.parties, testShop.storeItems())
            val question = IntentParser.parse("sales", index).copy(period = PeriodWord.ALL)
            assertEquals(AssistantIntent.SALES, question.intent)
            val answerer = AssistantAnswerer(testShop.queries) { AccessPolicy(Role.OWNER) }
            val answer = answerer.answer(question) as AssistantAnswer.Figure
            assertEquals(bills, answer.count)
            assertEquals(bills * 420.0, answer.amount, 0.001)
            assertEquals("google_drive_backup", HelpSearch().find("drive backup")?.topic)
            assertEquals("questions do not write bills", bills, testShop.entries.size)
        }

        step("save one more bill") {
            val sale = Entry(
                type = EntryType.SALE, storeId = storeId,
                lines = listOf(EntryLine(itemId, "Item 1", 1.0, 50.0, 0.0, "PCS")), paid = Paise.of(50.0),
            )
            assertEquals(SaveResult.Ok, testShop.saveEntry(sale))
            testShop.flush()
        }
        step("write the data file again") {
            testShop.retrySave()
            testShop.flush()
            assertEquals(null, testShop.saveError)
        }

        val backup = File(dir.parentFile, "${dir.name}-backup.zip")
        testShop.imagesDir.mkdirs()
        File(testShop.imagesDir, "$itemId.jpg").writeBytes(ByteArray(40_000) { it.toByte() })
        testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("big-shop-2026")) }
        step("locked full backup, then checked") {
            AutoBackup.fullZip(testShop, backup.outputStream())
            assertEquals(bills + 1, AutoBackup.verify({ backup.inputStream() }, testShop.settings.backupKey))
        }

        testShop.deviceKey = MemoryDeviceKey()
        step("data encryption on") { assertTrue(testShop.setDataEncryption(true)) }
        step("open the encrypted data") { testShop.reopen(dir) }
        assertEquals(bills + 1, testShop.entries.size)

        step("restore the backup") {
            AutoBackup.applyRestore(
                testShop,
                AutoBackup.prepareRestore(testShop, {
                    backup.inputStream()
                }, "big-shop-2026"),
            )
        }
        assertEquals(bills + 1, testShop.entries.size)
        assertEquals(auditRows, testShop.audits.size)

        val heap = Runtime.getRuntime().maxMemory() / 1_048_576
        File("build/big-shop.txt").writeText("Four years of a busy shop, heap limit $heap MB:\n$report")
        println("Four years of a busy shop, heap limit $heap MB:\n$report")
    }
}
