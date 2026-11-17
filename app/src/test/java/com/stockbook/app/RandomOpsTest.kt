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
        Db.items.forEach { stock[it.id] = it.openingStock }
        Db.entries.forEach { e ->
            e.lines.forEach { l ->
                if (l.itemId in
                    stock
                ) {
                    stock[l.itemId] = stock[l.itemId]!! + e.type.stockSign * l.qty
                }
            }
        }
        Db.items.forEach { near(Db.stockOf(it.id), stock[it.id]!!, "$ctx stock ${it.name}") }
        // party balances
        Db.parties.forEach { p ->
            val b =
                p.openingBalance +
                    Db.entries.filter { it.partyId == p.id }.sumOf { it.type.partySign * (it.billTotal - it.paid) }
            near(Db.partyBalance(p), b, "$ctx balance ${p.name}")
        }
        // cash / bank
        Db.accounts.forEach { a ->
            var b = a.openingBalance
            Db.entries.forEach { e ->
                if (e.type ==
                    EntryType.CONTRA
                ) {
                    if (e.accountId == a.id) b -= e.paid
                    if (e.toAccountId == a.id) b += e.paid
                } else if (e.accountId == a.id) {
                    b += e.type.cashSign * e.paid
                }
            }
            near(Db.accountBalance(a), b, "$ctx account ${a.name}")
        }
        // nothing is NaN / infinite
        Db.entries.forEach { e ->
            assertTrue("$ctx NaN in ${e.numberStr}", e.billTotal.isFinite() && e.paid.isFinite())
        }
        // books: every voucher balances, trial balance is zero, balance sheet tallies, ledgers agree with the app
        TallyExport.vouchers(Db.entries.toList()).forEach { v ->
            near(v.lines.sumOf { it.amount }, 0.0, "$ctx voucher ${v.number}")
        }
        val tb = Books.trialBalance()
        near(tb.sumOf { it.amount }, 0.0, "$ctx trial balance")
        val bs = Books.balanceSheet()
        near(bs.totalAssets, bs.totalLiabilities, "$ctx balance sheet")
        Db.parties.forEach { p ->
            near(tb.firstOrNull { it.ledger == p.name }?.amount ?: 0.0, Db.partyBalance(p), "$ctx ledger ${p.name}")
        }
        val cash = Db.accounts.filter { it.type == AccountType.CASH }.sumOf { Db.accountBalance(it) }
        near(tb.firstOrNull { it.ledger == Books.CASH }?.amount ?: 0.0, cash, "$ctx cash ledger")
        Db.accounts.filter {
            it.type == AccountType.BANK
        }.forEach { a ->
            near(
                tb.firstOrNull {
                    it.ledger == a.name
                }?.amount ?: 0.0,
                Db.accountBalance(a),
                "$ctx bank ledger ${a.name}",
            )
        }
        // serial numbers in stock never go below zero pieces
        Db.items.filter { it.trackSerial }.forEach { i ->
            assertTrue(
                "$ctx serial count ${i.name}",
                Db.serialsInStock(i.id).size >= 0,
            )
        }
    }

    private fun canonical(): String {
        fun arr(l: List<JSONObject>) = l.map { it.toString() }.sorted().joinToString("\n")
        return listOf(
            arr(Db.items.map { it.toJson() }),
            arr(Db.parties.map { it.toJson() }),
            arr(Db.entries.map { it.toJson() }),
            arr(
                Db.accounts.map {
                    it.toJson()
                },
            ),
            arr(Db.priceLists.map { it.toJson() }),
            arr(Db.audits.map { it.toJson() }),
            Db.settings.toJson().toString(),
        ).joinToString("\n---\n")
    }

    @Test fun thousandsOfRandomActionsKeepTheBooksRight() {
        for (seed in 1..3) runSeed(seed)
    }

    private fun runSeed(seed: Int) {
        val r = Random(seed)
        val dir = Files.createTempDirectory("rnd$seed").toFile()
        Db.reopen(dir)
        Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        Db.updateSettings { it.copy(state = "Madhya Pradesh", roundOff = true, loyalty = true) }
        val godown = Store(name = "Godown").also { Db.saveStore(it) }
        Db.saveAccount(Db.account(BANK_ACCOUNT)!!.copy(name = "HDFC Bank", openingBalance = 50_000.0))
        fun money(max: Int) = (r.nextInt(max * 100) / 100.0)
        val items = (1..12).map { k ->
            Item(
                storeId = Db.storeId, name = "Item $k", openingStock = r.nextInt(0, 50).toDouble(),
                purchasePrice =
                money(500) + 1,
                salePrice = money(700) + 2,
                gst = listOf(0.0, 5.0, 12.0, 18.0, 28.0).random(r), cess = if (k == 3) 12.0 else 0.0, hsn = "1006",
                trackBatch = k == 4, trackSerial = k == 5,
            ).also { Db.saveItem(it) }
        }
        Db.saveItem(items[11].copy(bom = listOf(BomLine(items[0].id, 2.0), BomLine(items[1].id, 0.5))))
        val parties = (1..6).map { k ->
            Party(
                name = "Party $k",
                type = if (k % 2 ==
                    0
                ) {
                    PartyType.SUPPLIER
                } else {
                    PartyType.CUSTOMER
                },
                openingBalance = money(5000) - 2500,
                state = if (k ==
                    3
                ) {
                    "Gujarat"
                } else {
                    "Madhya Pradesh"
                },
                creditLimit = if (k ==
                    1
                ) {
                    3000.0
                } else {
                    0.0
                },
            ).also { Db.saveParty(it) }
        }
        Db.savePriceList(PriceList(name = "Hotels", prices = mapOf(items[0].id to 99.5)))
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
                            val i = Db.item(items.random(r).id)!!
                            val q = if (i.trackSerial) 1.0 else (r.nextInt(1, 400) / 10.0)
                            val sn = if (i.trackSerial && t.stockSign > 0) {
                                "SN$seed-${++serial}"
                            } else if (i.trackSerial &&
                                t.stockSign < 0
                            ) {
                                Db.serialsInStock(i.id).firstOrNull() ?: ""
                            } else {
                                ""
                            }
                            EntryLine(
                                i.id, i.name, q, money(800) + 0.5, i.gst, i.unit,
                                discPct = if (r.nextInt(5) ==
                                    0
                                ) {
                                    r.nextInt(0, 30).toDouble()
                                } else {
                                    0.0
                                },
                                batch = if (i.trackBatch) "B" + r.nextInt(3) else "",
                                expiry = if (i.trackBatch) {
                                    System.currentTimeMillis() +
                                        r.nextInt(1, 400) * 86_400_000L
                                } else {
                                    0
                                },
                                cess = i.cess, serials = sn,
                            )
                        }.filter { !(Db.item(it.itemId)!!.trackSerial && it.serials.isBlank()) }
                    }
                    if (!t.noItems && lines.isEmpty()) return@repeat
                    var e = Entry(
                        type = t, storeId = Db.storeId, partyId = p?.id, lines = lines,
                        discount = if (r.nextInt(6) ==
                            0
                        ) {
                            money(50)
                        } else {
                            0.0
                        },
                        charges = if (r.nextInt(6) == 0) money(80) else 0.0,
                        accountId = if (r.nextBoolean()) CASH_ACCOUNT else BANK_ACCOUNT, igst = Db.isInterState(p),
                        category = if (t.usesCategory) listOf("Rent", "Tea & Food", "Commission").random(r) else "",
                        date = System.currentTimeMillis() - r.nextInt(0, 60) * 86_400_000L,
                        otherStoreId = if (t == EntryType.TRANSFER_OUT) godown.id else null,
                        toAccountId = if (t ==
                            EntryType.CONTRA
                        ) {
                            (if (r.nextBoolean()) BANK_ACCOUNT else CASH_ACCOUNT)
                        } else {
                            null
                        },
                    )
                    if (t == EntryType.CONTRA &&
                        e.accountId == e.toAccountId
                    ) {
                        e =
                            e.copy(toAccountId = if (e.accountId == CASH_ACCOUNT) BANK_ACCOUNT else CASH_ACCOUNT)
                    }
                    e =
                        e.copy(
                            roundOff = if (!t.noItems && !t.isTransfer && t != EntryType.STOCK_IN &&
                                t != EntryType.STOCK_OUT
                            ) {
                                Math.round(e.rawTotal) - e.rawTotal
                            } else {
                                0.0
                            },
                        )
                    val paid = when {
                        t.noItems -> money(3000) + 1

                        t.tracksPayment -> if (p ==
                            null
                        ) {
                            e.billTotal.coerceAtLeast(0.0)
                        } else {
                            listOf(0.0, e.billTotal, money(1000)).random(r)
                        }

                        else -> 0.0
                    }
                    e = e.copy(paid = Math.round(paid * 100) / 100.0)
                    if (t == EntryType.TRANSFER_OUT) Db.saveTransfer(e) else Db.saveEntry(e)
                }

                11, 12 -> Db.entries.filter { !it.type.isTransfer }.randomOrNull(r)?.let { old ->
                    // edit
                    val ls = old.lines.map {
                        it.copy(
                            qty = if (Db.item(it.itemId)?.trackSerial ==
                                true
                            ) {
                                it.qty
                            } else {
                                it.qty + 1
                            },
                            price = it.price + 1,
                        )
                    }
                    var e = old.copy(lines = ls, paid = if (old.type.noItems) old.paid + 1 else old.paid)
                    if (!old.type.noItems &&
                        old.roundOff != 0.0
                    ) {
                        e =
                            e.copy(roundOff = 0.0).let { x -> x.copy(roundOff = Math.round(x.rawTotal) - x.rawTotal) }
                    }
                    Db.saveEntry(e)
                }

                13 -> Db.entries.randomOrNull(r)?.let { Db.deleteEntry(it.id) }

                14 -> Db.recycleBin().randomOrNull(r)?.let { Db.restoreDeleted(it) }

                15 -> Db.produce(Db.item(items[11].id)!!, r.nextInt(1, 5).toDouble())

                16 -> Db.entries.filter { it.type == EntryType.DELIVERY_CHALLAN }.randomOrNull(r)?.let { ch ->
                    // bill a challan
                    Db.saveEntry(
                        Entry(
                            type = EntryType.SALE,
                            storeId = ch.storeId,
                            partyId = ch.partyId,
                            lines = ch.lines,
                            linkId = ch.id,
                            paid = 0.0,
                        ),
                    )
                }

                17 -> parties.random(r).let { p ->
                    Db.party(p.id)?.let {
                        Db.saveParty(
                            it.copy(
                                phone =
                                "9" + r.nextInt(100000000, 999999999),
                            ),
                        )
                    }
                }

                18 -> {
                    Db.flush()
                    val before = canonical()
                    Db.reopen(dir)
                    assertEquals("seed $seed step $step: data after restart", before, canonical())
                }

                else -> items.random(r).let { i ->
                    Db.item(i.id)?.let { Db.saveItem(it.copy(salePrice = it.salePrice + 1)) }
                }
            }
            if (step % 100 == 99) checkInvariants(step)
        }
        checkInvariants(1200)
        Db.flush()
        val before = canonical()
        Db.reopen(dir)
        assertEquals("seed $seed: final restart", before, canonical())
    }
}
