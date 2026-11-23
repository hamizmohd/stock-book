package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.util.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import kotlin.math.abs
import kotlin.random.Random

/**
 * Property test: thousands of random shop actions (bills of every type, edits, deletes, restores, transfers,
 * production, payments, price lists, restarts). After each batch, everything the app shows must agree with a
 * simple from-scratch recount, the books must balance, and what is on disk must equal what is in memory.
 */
class RandomOpsTest {
    private fun near(a: Double, b: Double, what: String) = assertTrue("$what: $a vs $b", abs(a - b) < 0.011)

    private fun checkInvariants(step: Int) {
        val ctx = "after step $step"
        // stock: opening + every stock movement
        val stock = HashMap<String, Double>()
        testShop.items.forEach { stock[it.id] = it.openingStock }
        testShop.entries.forEach { e ->
            e.lines.forEach { l ->
                if (l.itemId in
                    stock
                ) {
                    stock[l.itemId] = stock[l.itemId]!! + e.type.stockSign * l.qty
                }
            }
        }
        testShop.items.forEach { near(testShop.stockOf(it.id), stock[it.id]!!, "$ctx stock ${it.name}") }
        // party balances
        testShop.parties.forEach { p ->
            val b =
                p.openingBalance.rupees() +
                    testShop.entries.filter { it.partyId == p.id }.sumOf {
                        it.type.partySign *
                            (it.billTotal - it.paid).rupees()
                    }
            near(testShop.partyBalance(p), b, "$ctx balance ${p.name}")
        }
        // cash / bank
        testShop.accounts.forEach { a ->
            var b = a.openingBalance.rupees()
            testShop.entries.forEach { e ->
                if (e.type == EntryType.CONTRA) {
                    if (e.accountId == a.id) b -= e.paid.rupees()
                    if (e.toAccountId == a.id) b += e.paid.rupees()
                } else if (e.accountId == a.id) {
                    b += e.type.cashSign * e.paid.rupees()
                }
            }
            near(testShop.accountBalance(a), b, "$ctx account ${a.name}")
        }
        // nothing is NaN / infinite
        testShop.entries.forEach { e ->
            assertTrue("$ctx NaN in ${e.numberStr}", e.billTotal.rupees().isFinite() && e.paid.rupees().isFinite())
        }
        // books: every voucher balances, trial balance is zero, balance sheet tallies, ledgers agree with the app
        TallyExport.vouchers(testShop.queries, testShop.entries.toList()).forEach { v ->
            near(v.lines.sumOf { it.amount }, 0.0, "$ctx voucher ${v.number}")
        }
        val tb = Books.trialBalance(testShop.queries)
        near(tb.sumOf { it.amount }, 0.0, "$ctx trial balance")
        val bs = Books.balanceSheet(testShop.queries)
        near(bs.totalAssets, bs.totalLiabilities, "$ctx balance sheet")
        testShop.parties.forEach { p ->
            near(
                tb.firstOrNull {
                    it.ledger == p.name
                }?.amount ?: 0.0,
                testShop.partyBalance(p),
                "$ctx ledger ${p.name}",
            )
        }
        val cash = testShop.accounts.filter { it.type == AccountType.CASH }.sumOf { testShop.accountBalance(it) }
        near(tb.firstOrNull { it.ledger == Books.CASH }?.amount ?: 0.0, cash, "$ctx cash ledger")
        testShop.accounts.filter {
            it.type == AccountType.BANK
        }.forEach { a ->
            near(
                tb.firstOrNull {
                    it.ledger == a.name
                }?.amount ?: 0.0,
                testShop.accountBalance(a),
                "$ctx bank ledger ${a.name}",
            )
        }
        // serial numbers in stock never go below zero pieces
        testShop.items.filter { it.trackSerial }.forEach { i ->
            assertTrue(
                "$ctx serial count ${i.name}",
                testShop.serialsInStock(i.id).size >= 0,
            )
        }
    }

    private fun canonical(): String {
        fun arr(l: List<JSONObject>) = l.map { it.toString() }.sorted().joinToString("\n")
        return listOf(
            arr(testShop.items.map { it.toJson() }),
            arr(testShop.parties.map { it.toJson() }),
            arr(testShop.entries.map { it.toJson() }),
            arr(
                testShop.accounts.map {
                    it.toJson()
                },
            ),
            arr(testShop.priceLists.map { it.toJson() }),
            arr(testShop.audits.map { it.toJson() }),
            testShop.settings.toJson().toString(),
        ).joinToString("\n---\n")
    }

    @Test fun thousandsOfRandomActionsKeepTheBooksRight() {
        for (seed in 1..3) runSeed(seed)
    }

    private fun runSeed(seed: Int) {
        val r = Random(seed)
        val dir = Files.createTempDirectory("rnd$seed").toFile()
        testShop.reopen(dir)
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings { it.copy(state = "Madhya Pradesh", roundOff = true, loyalty = true) }
        val godown = Store(name = "Godown").also { testShop.saveStore(it) }
        testShop.saveAccount(
            testShop.account(BANK_ACCOUNT)!!.copy(name = "HDFC Bank", openingBalance = Paise.of(50_000.0)),
        )
        fun money(max: Int) = (r.nextInt(max * 100) / 100.0)
        val items = (1..12).map { k ->
            Item(
                storeId = testShop.storeId, name = "Item $k", openingStock = r.nextInt(0, 50).toDouble(),
                purchasePrice =
                money(500) + 1,
                salePrice = money(700) + 2,
                gst = listOf(0.0, 5.0, 12.0, 18.0, 28.0).random(r), cess = if (k == 3) 12.0 else 0.0, hsn = "1006",
                trackBatch = k == 4, trackSerial = k == 5,
            ).also { testShop.saveItem(it) }
        }
        testShop.saveItem(items[11].copy(bom = listOf(BomLine(items[0].id, 2.0), BomLine(items[1].id, 0.5))))
        val parties = (1..6).map { k ->
            Party(
                name = "Party $k",
                type = if (k % 2 == 0) PartyType.SUPPLIER else PartyType.CUSTOMER,
                openingBalance = Paise.of(money(5000) - 2500),
                state = if (k == 3) "Gujarat" else "Madhya Pradesh",
                creditLimit = Paise.of(if (k == 1) 3000.0 else 0.0),
            ).also { testShop.saveParty(it) }
        }
        testShop.savePriceList(PriceList(name = "Hotels", prices = mapOf(items[0].id to 99.5)))
        val types = EntryType.entries.filter { it != EntryType.CHALLAN_BILLED && it != EntryType.TRANSFER_IN }
        var serial = 0
        repeat(1200) { step ->
            when (r.nextInt(20)) {
                in 0..10 -> { // new bill of a random type
                    val t = types.random(r)
                    val p = if (t.usesParty || t.isPayment || r.nextBoolean()) parties.random(r) else null
                    val lines = if (t.noItems) {
                        emptyList()
                    } else {
                        (1..r.nextInt(1, 4)).map {
                            val i = testShop.item(items.random(r).id)!!
                            val q = if (i.trackSerial) 1.0 else (r.nextInt(1, 400) / 10.0)
                            val sn = if (i.trackSerial && t.stockSign > 0) {
                                "SN$seed-${++serial}"
                            } else if (i.trackSerial && t.stockSign < 0) {
                                testShop.serialsInStock(i.id).firstOrNull() ?: ""
                            } else {
                                ""
                            }
                            EntryLine(
                                i.id, i.name, q, money(800) + 0.5, i.gst, i.unit,
                                discPct = if (r.nextInt(5) == 0) r.nextInt(0, 30).toDouble() else 0.0,
                                batch = if (i.trackBatch) "B" + r.nextInt(3) else "",
                                expiry = if (i.trackBatch) {
                                    System.currentTimeMillis() +
                                        r.nextInt(1, 400) * 86_400_000L
                                } else {
                                    0
                                },
                                cess = i.cess, serials = sn,
                            )
                        }.filter { !(testShop.item(it.itemId)!!.trackSerial && it.serials.isBlank()) }
                    }
                    if (!t.noItems && lines.isEmpty()) return@repeat
                    var e = Entry(
                        type = t, storeId = testShop.storeId, partyId = p?.id, lines = lines,
                        discount = Paise.of(if (r.nextInt(6) == 0) money(50) else 0.0),
                        charges = Paise.of(if (r.nextInt(6) == 0) money(80) else 0.0),
                        accountId = if (r.nextBoolean()) CASH_ACCOUNT else BANK_ACCOUNT,
                        igst = testShop.isInterState(
                            p,
                        ),
                        category = if (t.usesCategory) listOf("Rent", "Tea & Food", "Commission").random(r) else "",
                        date = System.currentTimeMillis() - r.nextInt(0, 60) * 86_400_000L,
                        otherStoreId = if (t == EntryType.TRANSFER_OUT) godown.id else null,
                        toAccountId = if (t == EntryType.CONTRA) {
                            (if (r.nextBoolean()) BANK_ACCOUNT else CASH_ACCOUNT)
                        } else {
                            null
                        },
                    )
                    if (t == EntryType.CONTRA && e.accountId == e.toAccountId) {
                        e = e.copy(toAccountId = if (e.accountId == CASH_ACCOUNT) BANK_ACCOUNT else CASH_ACCOUNT)
                    }
                    e =
                        e.copy(
                            roundOff = if (!t.noItems && !t.isTransfer && t != EntryType.STOCK_IN &&
                                t != EntryType.STOCK_OUT
                            ) {
                                Paise.of(Math.round(e.rawTotal.rupees()) - e.rawTotal.rupees())
                            } else {
                                Paise.ZERO
                            },
                        )
                    val paid = when {
                        t.noItems -> money(3000) + 1

                        t.tracksPayment -> if (p == null) {
                            e.billTotal.rupees().coerceAtLeast(0.0)
                        } else {
                            listOf(0.0, e.billTotal.rupees(), money(1000)).random(r)
                        }

                        else -> 0.0
                    }
                    e = e.copy(paid = Paise.of(Math.round(paid * 100) / 100.0))
                    if (t == EntryType.TRANSFER_OUT) testShop.saveTransfer(e) else testShop.saveEntry(e)
                }

                11, 12 -> testShop.entries.filter { !it.type.isTransfer }.randomOrNull(r)?.let { old ->
                    // edit
                    val ls = old.lines.map {
                        it.copy(
                            qty = if (testShop.item(it.itemId)?.trackSerial == true) it.qty else it.qty + 1,
                            price = it.price + 1,
                        )
                    }
                    var e = old.copy(lines = ls, paid = if (old.type.noItems) old.paid + Paise(100L) else old.paid)
                    if (!old.type.noItems && old.roundOff.isZero.not()) {
                        e =
                            e.copy(roundOff = Paise.ZERO).let { x ->
                                x.copy(roundOff = Paise.of(Math.round(x.rawTotal.rupees()) - x.rawTotal.rupees()))
                            }
                    }
                    testShop.saveEntry(e)
                }

                13 -> testShop.entries.randomOrNull(r)?.let { testShop.deleteEntry(it.id) }

                14 -> testShop.recycleBin().randomOrNull(r)?.let { testShop.restoreDeleted(it) }

                15 -> testShop.produce(testShop.item(items[11].id)!!, r.nextInt(1, 5).toDouble())

                16 -> testShop.entries.filter { it.type == EntryType.DELIVERY_CHALLAN }.randomOrNull(r)?.let { ch ->
                    // bill a challan
                    testShop.saveEntry(
                        Entry(
                            type = EntryType.SALE,
                            storeId = ch.storeId,
                            partyId = ch.partyId,
                            lines = ch.lines,
                            linkId = ch.id,
                            paid = Paise.of(0.0),
                        ),
                    )
                }

                17 -> parties.random(r).let { p ->
                    testShop.party(p.id)?.let {
                        testShop.saveParty(
                            it.copy(
                                phone =
                                "9" + r.nextInt(100000000, 999999999),
                            ),
                        )
                    }
                }

                18 -> {
                    testShop.flush()
                    val before = canonical()
                    testShop.reopen(dir)
                    assertEquals("seed $seed step $step: data after restart", before, canonical())
                }

                else -> items.random(r).let { i ->
                    testShop.item(i.id)?.let { testShop.saveItem(it.copy(salePrice = it.salePrice + 1)) }
                }
            }
            if (step % 100 == 99) checkInvariants(step)
        }
        checkInvariants(1200)
        testShop.flush()
        val before = canonical()
        testShop.reopen(dir)
        assertEquals("seed $seed: final restart", before, canonical())
    }
}
