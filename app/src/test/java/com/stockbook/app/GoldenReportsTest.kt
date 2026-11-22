package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.sync.HybridClock
import com.stockbook.app.util.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.TimeZone
import kotlin.random.Random

/**
 * Safety net for refactors: builds one sample shop from a fixed seed and fixed dates, writes every number the app
 * produces (all reports for both stores, the books, every balance, stock and average cost, loyalty points, the
 * Tally XML and the e-invoice and e-way bill JSON) as text, and compares it with golden/shop.txt.
 *
 * A refactor must not change a single character. If the output differs, the refactor changed behaviour.
 * To record the file again (only when a change is meant to alter a number): GOLDEN_RECORD=1 gradlew testDebugUnitTest
 * --tests '*GoldenReportsTest'.
 */
class GoldenReportsTest {
    private val golden = File("src/test/resources/golden/shop.txt")

    @Test fun everyNumberMatchesTheGoldenFile() {
        val out = buildOutput()
        if (System.getenv("GOLDEN_RECORD") == "1") {
            golden.parentFile.mkdirs()
            golden.writeText(out)
            println("golden file recorded: ${golden.absolutePath} (${out.length} characters)")
            return
        }
        val expected = golden.readText().replace("\r\n", "\n")
        if (expected != out) {
            val a = expected.lines()
            val b = out.lines()
            val i = (0 until maxOf(a.size, b.size)).first { a.getOrNull(it) != b.getOrNull(it) }
            assertEquals("first difference at line ${i + 1} of golden/shop.txt", a.getOrNull(i), b.getOrNull(i))
        }
    }

    /** 31 Mar 2026, 6 pm in India: the "today" every report sees. */
    private val now = 1_774_960_200_000L
    private val day = 86_400_000L
    private val yearStart = now - 364 * day

    private fun buildOutput(): String {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        Locale.setDefault(Locale.forLanguageTag("en-IN"))
        Db.hybridClock = HybridClock { now }
        buildShop()
        return describeShop()
    }

    private fun buildShop() {
        val r = Random(20260331)
        val dir = Files.createTempDirectory("golden").toFile()
        Db.reopen(dir)
        Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        Db.updateSettings {
            it.copy(
                businessName = "Golden Traders",
                state = "Madhya Pradesh",
                gstin = "23AABCG1234K1Z5",
                address = "12 MG Road",
                city = "Indore",
                pincode = "452001",
                roundOff = true,
                loyalty = true,
            )
        }
        val main = Db.currentStore
        val godown = Store(id = "store-godown", name = "Godown").also { Db.saveStore(it) }
        Db.saveAccount(Db.account(BANK_ACCOUNT)!!.copy(name = "HDFC Bank", openingBalance = Paise.of(75_000.0)))

        fun money(max: Int) = r.nextInt(max * 100) / 100.0
        fun dateIn() = yearStart + r.nextInt(0, 360) * day + r.nextInt(9, 20) * 3_600_000L

        val items = (1..40).map { k ->
            Item(
                id = "item-%02d".format(k), storeId = if (k <= 32) main.id else godown.id,
                name = "Item %02d".format(k), openingStock = r.nextInt(0, 80).toDouble(),
                purchasePrice = money(500) + 1, salePrice = money(700) + 2,
                gst = listOf(0.0, 5.0, 12.0, 18.0, 28.0)[k % 5], cess = if (k == 3) 12.0 else 0.0,
                hsn = listOf("1006", "3401", "8517", "6109")[k % 4],
                unit = listOf("PCS", "KG", "BOX")[k % 3],
                trackBatch = k % 7 == 4, trackSerial = k % 9 == 5, createdAt = yearStart + k * day,
            ).also { Db.saveItem(it) }
        }
        Db.saveItem(Db.item(items[11].id)!!.copy(bom = listOf(BomLine(items[0].id, 2.0), BomLine(items[1].id, 0.5))))
        val parties = (1..30).map { k ->
            val gujarat = k % 6 == 0
            Party(
                id = "party-%02d".format(k), name = "Party %02d".format(k),
                type = if (k % 3 == 0) PartyType.SUPPLIER else PartyType.CUSTOMER,
                openingBalance = Paise.of(money(6000) - 3000),
                state = if (gujarat) "Gujarat" else "Madhya Pradesh",
                gstin = if (k % 2 == 0) "%sABCDE%04dF1Z%d".format(if (gujarat) "24" else "23", k, k % 10) else "",
                address = "Shop $k, Main Road", city = if (gujarat) "Surat" else "Indore",
                pincode = if (gujarat) "395003" else "452001",
                creditDays = if (k % 4 == 1) 15 else 0, creditLimit = Paise.of(if (k == 1) 5000.0 else 0.0),
                createdAt = yearStart,
            ).also { Db.saveParty(it) }
        }
        Db.savePriceList(PriceList(id = "pl-hotels", name = "Hotels", prices = mapOf(items[0].id to 99.5)))

        val types = EntryType.entries.filter { it != EntryType.CHALLAN_BILLED && it != EntryType.TRANSFER_IN }
        var serial = 0
        repeat(620) { step ->
            val date = dateIn()
            when (r.nextInt(20)) {
                in 0..13 -> {
                    val t = types[step % types.size]
                    val store = if (t == EntryType.TRANSFER_OUT || r.nextInt(5) > 0) main else godown
                    Db.updateSettings { it.copy(currentStoreId = store.id) }
                    val p = if (t.usesParty || t.isPayment || r.nextBoolean()) parties.random(r) else null
                    val pool = items.filter { it.storeId == store.id }
                    val lines = if (t.noItems) {
                        emptyList()
                    } else {
                        (1..r.nextInt(1, 4)).map {
                            val i = Db.item(pool.random(r).id)!!
                            val q = if (i.trackSerial) 1.0 else r.nextInt(1, 400) / 10.0
                            val sn = when {
                                i.trackSerial && t.stockSign > 0 -> "SN-${++serial}"
                                i.trackSerial && t.stockSign < 0 -> Db.serialsInStock(i.id).firstOrNull() ?: ""
                                else -> ""
                            }
                            EntryLine(
                                i.id, i.name, q, money(800) + 0.5, i.gst, i.unit,
                                discPct = if (r.nextInt(5) == 0) r.nextInt(0, 30).toDouble() else 0.0,
                                batch = if (i.trackBatch) "B" + r.nextInt(3) else "",
                                expiry = if (i.trackBatch) now + (r.nextInt(0, 200) - 60) * day else 0,
                                cess = i.cess, serials = sn,
                            )
                        }.filter { !(Db.item(it.itemId)!!.trackSerial && it.serials.isBlank()) }
                    }
                    if (!t.noItems && lines.isEmpty()) return@repeat
                    var e = Entry(
                        id = "entry-%03d".format(step), type = t, storeId = store.id, partyId = p?.id, lines = lines,
                        discount = Paise.of(if (r.nextInt(6) == 0) money(50) else 0.0),
                        charges = Paise.of(if (r.nextInt(6) == 0) money(80) else 0.0),
                        accountId = if (r.nextBoolean()) CASH_ACCOUNT else BANK_ACCOUNT, igst = Db.isInterState(p),
                        category = if (t.usesCategory) listOf("Rent", "Tea & Food", "Commission").random(r) else "",
                        date = date, createdAt = date,
                        // A sale to a party with credit days is due that many days later (as the bill screen sets it).
                        dueDate = if (t == EntryType.SALE && p != null && p.creditDays > 0) {
                            date + p.creditDays * day
                        } else {
                            0
                        },
                        otherStoreId = if (t == EntryType.TRANSFER_OUT) godown.id else null,
                        toAccountId = if (t == EntryType.CONTRA) BANK_ACCOUNT else null,
                    )
                    val rounds = !t.noItems && !t.isTransfer && t != EntryType.STOCK_IN && t != EntryType.STOCK_OUT
                    if (rounds) e = e.copy(roundOff = Paise.of(Math.round(e.rawTotal.rupees()) - e.rawTotal.rupees()))
                    val paid = when {
                        t.noItems -> money(3000) + 1
                        t.tracksPayment && p == null -> e.billTotal.rupees().coerceAtLeast(0.0)
                        t.tracksPayment -> listOf(0.0, e.billTotal.rupees(), money(1000)).random(r)
                        else -> 0.0
                    }
                    e = e.copy(paid = Paise.of(Math.round(paid * 100) / 100.0))
                    if (t == EntryType.TRANSFER_OUT) Db.saveTransfer(e) else Db.saveEntry(e)
                }

                14 -> Db.entries.filter { !it.type.isTransfer && it.storeId == main.id }.randomOrNull(r)?.let { old ->
                    val ls = old.lines.map {
                        it.copy(qty = if (Db.item(it.itemId)?.trackSerial == true) it.qty else it.qty + 1)
                    }
                    var e = old.copy(lines = ls, paid = if (old.type.noItems) old.paid + Paise(100L) else old.paid)
                    if (!old.type.noItems && old.roundOff.isZero.not()) {
                        e =
                            e.copy(roundOff = Paise.ZERO).let { x ->
                                x.copy(roundOff = Paise.of(Math.round(x.rawTotal.rupees()) - x.rawTotal.rupees()))
                            }
                    }
                    Db.saveEntry(e)
                }

                15 -> Db.entries.randomOrNull(r)?.let { Db.deleteEntry(it.id) }

                16 -> {
                    Db.updateSettings { it.copy(currentStoreId = main.id) }
                    Db.produce(Db.item(items[11].id)!!, r.nextInt(1, 5).toDouble(), date = date, remark = "Batch $step")
                }

                17 -> Db.entries.filter { it.type == EntryType.DELIVERY_CHALLAN }.randomOrNull(r)?.let { ch ->
                    Db.saveEntry(
                        Entry(
                            id = "entry-%03d".format(step), type = EntryType.SALE, storeId = ch.storeId,
                            partyId = ch.partyId, lines = ch.lines, linkId = ch.id, paid = Paise.of(0.0),
                            date = maxOf(date, ch.date), createdAt = maxOf(date, ch.date),
                        ),
                    )
                }

                18 -> Db.recycleBin().randomOrNull(r)?.let { Db.restoreDeleted(it) }

                else -> items.random(r).let { i ->
                    Db.item(i.id)?.let { Db.saveItem(it.copy(salePrice = it.salePrice + 1)) }
                }
            }
        }
        Db.updateSettings { it.copy(currentStoreId = main.id) }

        // A bank statement: some lines match bills paid by bank, some don't.
        val byBank = Db.entries.filter {
            it.accountId == BANK_ACCOUNT && it.paid > Paise.ZERO
        }.sortedBy { it.date }.take(12)
        val lines = byBank.mapIndexed { k, e ->
            BankLine(
                id = "bank-%02d".format(k),
                accountId = BANK_ACCOUNT,
                date = e.date,
                desc = "UPI ${e.numberStr}",
                ref = "REF$k",
                amount = e.paid * e.type.cashSign,
            )
        } + (1..6).map { k ->
            BankLine(
                id = "bank-x$k",
                accountId = BANK_ACCOUNT,
                date = yearStart + k * 40 * day,
                desc = "Charges $k",
                ref = "CHG$k",
                amount = Paise.of(-(k * 11.5)),
            )
        }
        Db.addBankLines(lines)
        byBank.take(6).forEachIndexed { k, e -> Db.matchBankLine("bank-%02d".format(k), e.id) }
    }

    private fun describeShop(): String {
        val sb = StringBuilder()
        fun line(s: String) = sb.append(s).append('\n')
        val range = yearStart..now
        Db.stores.forEach { store ->
            Db.updateSettings { it.copy(currentStoreId = store.id) }
            REPORT_KINDS.forEach { k ->
                val rep = buildReport(Db.queries, k.key, range, "FY 2025-26")
                line("=== report ${k.key} @ ${store.name}: ${rep.title} / ${rep.subtitle}")
                line(rep.headers.joinToString(" | "))
                rep.rows.forEach { line(it.joinToString(" | ")) }
                rep.footer?.let { line("footer: " + it.joinToString(" | ")) }
            }
            line("=== stock and average cost @ ${store.name}")
            val avg = Db.avgCostMap()
            Db.storeItems().sortedBy { it.name }.forEach {
                line("${it.name}: stock ${Db.stockOf(it.id)} avg ${avg[it.id]}")
            }
        }
        Db.updateSettings { it.copy(currentStoreId = Db.stores.first().id) }
        line("=== trial balance")
        Books.trialBalance(Db.queries).forEach { line(it.toString()) }
        line("=== profit and loss")
        line(Books.profitAndLoss(Db.queries).toString())
        line("=== balance sheet")
        line(Books.balanceSheet(Db.queries).toString())
        line("=== party balances and loyalty points")
        Db.parties.sortedBy { it.name }.forEach { line("${it.name}: ${Db.partyBalance(it)} points ${Db.points(it)}") }
        line("=== account balances")
        Db.accounts.sortedBy { it.name }.forEach { line("${it.name}: ${Db.accountBalance(it)}") }
        line("=== bank lines")
        // importedAt is the real time the statement was read in; it is not a number the app shows.
        Db.bankLines.forEach { line(it.toJson().apply { remove("importedAt") }.toString()) }
        val vs = TallyExport.vouchers(Db.queries, Db.entries.toList())
        line("=== tally masters")
        line(TallyExport.mastersXml(TallyExport.ledgers(Db.queries, vs)))
        line("=== tally vouchers")
        line(TallyExport.vouchersXml(vs))
        val (inv, invBad) = EInvoice.build(Db.queries, range)
        line("=== e-invoice")
        line(inv.toString(1))
        invBad.forEach { (e, why) -> line("not ready: ${e.numberStr}: $why") }
        val (ewb, ewbBad) = EWayBill.build(Db.queries, range)
        line("=== e-way bill")
        line(ewb.toString(1))
        ewbBad.forEach { (e, why) -> line("not ready: ${e.numberStr}: $why") }
        return stableIds(sb.toString().replace("\r\n", "\n"))
    }

    /** Records the app creates itself (transfer halves, production, deleted copies) get random ids: name them by order. */
    private fun stableIds(text: String): String {
        val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        val names = LinkedHashMap<String, String>()
        (Db.stores.map { it.id } + Db.entries.map { it.id } + Db.accounts.map { it.id }).forEach { id ->
            if (uuid.matches(id)) names.getOrPut(id) { "id-${names.size + 1}" }
        }
        return uuid.replace(text) { m -> names.getOrPut(m.value) { "id-${names.size + 1}" } }
    }
}
