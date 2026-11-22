package com.stockbook.app

import com.stockbook.app.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * The parts that used to live only in screens: what each staff role may change (now enforced where the data is
 * changed, not just by hiding buttons), the rules a bill must pass before saving, and lookups by id.
 * Plain JVM tests: no phone or simulator needed.
 */
class RulesAndRolesTest {
    private lateinit var rice: Item
    private lateinit var ravi: Party

    @Before fun reset() {
        Session.user = null
        Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        Db.updateSettings { Settings(businessName = "Test Shop", currentStoreId = Db.storeId) }
        rice =
            Item(
                storeId = Db.storeId,
                name = "Rice",
                openingStock = 10.0,
                purchasePrice = 10.0,
                salePrice = 15.0,
            ).also {
                Db.saveItem(it)
            }
        ravi = Party(name = "Ravi", creditLimit = Paise.of(100.0)).also { Db.saveParty(it) }
    }

    @After fun owner() {
        Session.user = null
    }

    private fun line(i: Item, q: Double, price: Double = i.salePrice, serials: String = "", batch: String = "") =
        EntryLine(i.id, i.name, q, price, 0.0, i.unit, serials = serials, batch = batch)

    private fun sale(q: Double = 1.0, party: Party? = null, paid: Double = q * 15.0) = Entry(
        type = EntryType.SALE,
        storeId = Db.storeId,
        partyId = party?.id,
        lines = listOf(line(rice, q)),
        paid = Paise.of(paid),
        createdBy = Session.name,
    )

    private fun login(role: Role, name: String = "Staff") {
        Session.user = Staff(name = name, role = role)
    }

    // ---------- roles are enforced where the data changes ----------

    @Test fun salesOperatorCanSellButNotDeleteOrBuy() {
        val ownerBill = sale().also { Db.saveEntry(it) }
        login(Role.SALES, "Ramesh")

        val mine = sale().also { Db.saveEntry(it) }
        assertNotNull("a sales operator can make a sale", Db.entry(mine.id))

        Db.saveEntry(
            Entry(
                type = EntryType.PURCHASE,
                storeId = Db.storeId,
                lines = listOf(line(rice, 5.0, 10.0)),
                paid = Paise.of(50.0),
            ),
        )
        assertTrue("…but not a purchase", Db.entries.none { it.type == EntryType.PURCHASE })

        Db.deleteEntry(mine.id)
        Db.deleteParty(ravi.id)
        Db.deleteItem(rice.id)
        assertNotNull(Db.entry(mine.id))
        assertNotNull(Db.party(ravi.id))
        assertNotNull(Db.item(rice.id))

        Db.saveEntry(Db.entry(ownerBill.id)!!.copy(paid = Paise.of(0.0)))
        assertEquals("someone else's bill can't be changed", 15.0, Db.entry(ownerBill.id)!!.paid.rupees(), 1e-9)
        Db.saveEntry(Db.entry(mine.id)!!.copy(remark = "corrected"))
        assertEquals("their own bill can", "corrected", Db.entry(mine.id)!!.remark)

        Db.saveItem(rice.copy(salePrice = 1.0))
        Db.saveStaff(Staff(name = "Friend", role = Role.ADMIN))
        Db.saveAccount(Account(name = "Mine"))
        assertEquals(15.0, Db.item(rice.id)!!.salePrice, 1e-9)
        assertTrue(Db.staff.isEmpty())
        assertTrue(Db.accounts.none { it.name == "Mine" })
    }

    @Test fun viewerCanChangeNothing() {
        val bill = sale().also { Db.saveEntry(it) }
        val before = Db.toJson().toString()
        login(Role.VIEWER)

        Db.saveEntry(sale())
        Db.saveEntry(bill.copy(paid = Paise.of(1.0)))
        Db.deleteEntry(bill.id)
        Db.saveItem(rice.copy(name = "X"))
        Db.deleteItem(rice.id)
        Db.saveParty(ravi.copy(name = "X"))
        Db.deleteParty(ravi.id)
        Db.saveCategory(Category(name = "X"))
        Db.saveStore(Store(name = "X"))
        Db.deleteStore(Db.storeId)
        Db.savePriceList(PriceList(name = "X"))
        Db.addBankLines(listOf(BankLine(accountId = BANK_ACCOUNT, date = 1, amount = Paise.of(5.0))))
        assertNull(Db.produce(rice.copy(bom = listOf(BomLine(rice.id, 1.0))), 1.0))
        assertEquals(0, Db.copyItems(listOf(rice.id), "elsewhere"))

        Session.user = null
        assertEquals("nothing changed", before, Db.toJson().toString())
    }

    @Test fun adminCanDeleteAndRestoreButNotManageStaff() {
        val bill = sale().also { Db.saveEntry(it) }
        login(Role.ADMIN)
        Db.deleteEntry(bill.id)
        assertNull(Db.entry(bill.id))
        assertTrue(Db.restoreDeleted(Db.recycleBin().single()))
        assertNotNull(Db.entry(bill.id))
        Db.saveStaff(Staff(name = "Friend", role = Role.ADMIN))
        assertTrue(Db.staff.isEmpty())
    }

    @Test fun aRefusalSaysWhyAndIsKeptForTheScreen() {
        val bill = sale().also { assertSame(SaveResult.Ok, Db.saveEntry(it)) }
        assertSame(SaveResult.Ok, Db.saveItem(rice.copy(salePrice = 16.0)))
        assertSame(SaveResult.Ok, Db.saveParty(ravi.copy(phone = "1")))

        login(Role.SALES, "Ramesh")
        val before = Db.lastRefusal?.seq ?: 0
        val refused = Db.deleteEntry(bill.id)
        assertTrue(refused is SaveResult.Denied)
        val reason = (refused as SaveResult.Denied).reason
        assertTrue("the reason names the role: $reason", reason.contains(Role.SALES.label))
        assertEquals(reason, Db.lastRefusal!!.reason)
        assertEquals("each refusal is a new event for the screen", before + 1, Db.lastRefusal!!.seq)
        assertFalse(Db.deleteParty(ravi.id).ok)
        assertFalse(Db.deleteItem(rice.id).ok)
        assertFalse(Db.saveStaff(Staff(name = "x")).ok)
        assertFalse(
            Db.saveEntry(Entry(type = EntryType.PURCHASE, storeId = Db.storeId, lines = listOf(line(rice, 1.0)))).ok,
        )
        assertTrue("what the role may do still works", Db.saveEntry(sale()).ok)
        assertEquals(before + 5, Db.lastRefusal!!.seq)
        // Functions that return a count or a flag record the refusal too.
        assertEquals(0, Db.copyItems(listOf(rice.id), "elsewhere"))
        assertEquals(before + 6, Db.lastRefusal!!.seq)

        Session.user = null
        // Refusals that are not about roles also say why.
        assertTrue((Db.deleteStore(Db.storeId) as SaveResult.Denied).reason.contains("last store"))
        assertTrue((Db.deleteAccount(CASH_ACCOUNT) as SaveResult.Denied).reason.contains("Cash"))
        assertTrue((Db.deleteEntry("no-such-bill") as SaveResult.Denied).reason.contains("no longer exists"))
        assertFalse(
            Db.saveTransfer(
                Entry(
                    type = EntryType.TRANSFER_OUT,
                    storeId = Db.storeId,
                    otherStoreId = "gone",
                    lines = listOf(line(rice, 1.0)),
                ),
            ).ok,
        )
        assertSame(SaveResult.Ok, Db.deleteEntry(bill.id))
    }

    // ---------- bill rules ----------

    private fun stop(r: BillRules.Result): String =
        (r as? BillRules.Result.Stop)?.message ?: fail("expected a refusal, got $r").let { "" }

    @Test fun billRulesForMoneyEntries() {
        val pay = Entry(type = EntryType.PAYMENT_IN, storeId = Db.storeId, paid = Paise.of(50.0))
        assertTrue(stop(BillRules.check(Db.queries, Db.settings, pay, null, null)).contains("party"))
        assertTrue(
            stop(
                BillRules.check(Db.queries, Db.settings, pay.copy(partyId = ravi.id, paid = Paise.of(0.0)), null, null),
            ).contains("amount"),
        )
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(Db.queries, Db.settings, pay.copy(partyId = ravi.id), null, null),
        )
        val contra =
            Entry(
                type = EntryType.CONTRA,
                storeId = Db.storeId,
                paid = Paise.of(10.0),
                accountId = CASH_ACCOUNT,
                toAccountId = CASH_ACCOUNT,
            )
        assertTrue(stop(BillRules.check(Db.queries, Db.settings, contra, null, null)).contains("different"))
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(Db.queries, Db.settings, contra.copy(toAccountId = BANK_ACCOUNT), null, null),
        )
    }

    @Test fun billRulesForAmounts() {
        assertSame(BillRules.Result.Ok, BillRules.check(Db.queries, Db.settings, sale(), null, null))
        assertTrue(
            stop(
                BillRules.check(Db.queries, Db.settings, sale().copy(lines = emptyList()), null, null),
            ).contains("quantity"),
        )
        assertTrue(
            stop(
                BillRules.check(Db.queries, Db.settings, sale().copy(paid = Paise.of(-1.0)), null, null),
            ).contains("negative"),
        )
        assertTrue(
            stop(
                BillRules.check(Db.queries, Db.settings, sale(), null, null, typedDiscount = -5.0),
            ).contains("negative"),
        )
        assertTrue(
            stop(
                BillRules.check(Db.queries, Db.settings, sale(paid = 0.0).copy(discount = Paise.of(100.0)), null, null),
            ).contains("Discount"),
        )
        // A cash sale with money still due, or overpaid, has nobody to hold the difference.
        assertTrue(stop(BillRules.check(Db.queries, Db.settings, sale(paid = 10.0), null, null)).contains("party"))
        assertTrue(stop(BillRules.check(Db.queries, Db.settings, sale(paid = 99.0), null, null)).contains("Paid more"))
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(Db.queries, Db.settings, sale(party = ravi, paid = 10.0), null, null),
        )
    }

    @Test fun billRulesForCreditLimit() {
        val big = sale(q = 8.0, party = ravi, paid = 0.0) // 120 due, limit 100
        val ask = BillRules.check(Db.queries, Db.settings, big, null, null)
        assertEquals(20.0, (ask as BillRules.Result.AskCredit).over, 1e-9)
        assertSame(
            "once the owner agrees it may be saved",
            BillRules.Result.Ok,
            BillRules.check(Db.queries, Db.settings, big, null, null, creditAgreed = true),
        )
        login(Role.SALES)
        assertTrue(
            "staff can't wave a credit limit through",
            stop(BillRules.check(Db.queries, Db.settings, big, null, null)).contains("owner"),
        )
        Session.user = null
        // Editing a bill only counts the extra it adds, not what it already added.
        Db.saveEntry(sale(q = 6.0, party = ravi, paid = 0.0)) // 90 due
        val saved = Db.entries.single()
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(Db.queries, Db.settings, saved.copy(remark = "same amount"), saved, null),
        )
    }

    @Test fun billRulesForStock() {
        val tooMany = sale(q = 12.0) // 10 in stock
        val ask = BillRules.check(Db.queries, Db.settings, tooMany, null, null)
        assertTrue((ask as BillRules.Result.AskStock).short.single().contains("available 10"))
        Db.updateSettings { it.copy(blockNegativeStock = true) }
        assertTrue(stop(BillRules.check(Db.queries, Db.settings, tooMany, null, null)).contains("stock"))
        // Editing a saved bill: what it already took out counts as available again.
        Db.saveEntry(sale(q = 9.0))
        val saved = Db.entries.single()
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(
                Db.queries,
                Db.settings,
                saved.copy(lines = listOf(line(rice, 10.0)), paid = Paise.of(150.0)),
                saved,
                null,
            ),
        )
        // Billing a challan: its goods have already left.
        val challan = Entry(
            type = EntryType.DELIVERY_CHALLAN,
            storeId = Db.storeId,
            partyId = ravi.id,
            lines = listOf(line(rice, 1.0)),
        ).also {
            Db.saveEntry(it)
        }
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(Db.queries, Db.settings, sale(q = 1.0), null, Db.entry(challan.id)),
        )
        assertTrue(BillRules.check(Db.queries, Db.settings, sale(q = 1.0), null, null) is BillRules.Result.Stop)
    }

    @Test fun billRulesForSerialsAndBatches() {
        val phone = Item(storeId = Db.storeId, name = "Phone", trackSerial = true, salePrice = 9000.0).also {
            Db.saveItem(it)
        }
        val buy =
            Entry(
                type = EntryType.PURCHASE,
                storeId = Db.storeId,
                lines = listOf(line(phone, 2.0, 8000.0, serials = "A1, A2")),
                paid = Paise.of(16000.0),
            )
        assertSame(BillRules.Result.Ok, BillRules.check(Db.queries, Db.settings, buy, null, null))
        assertTrue(
            stop(
                BillRules.check(
                    Db.queries,
                    Db.settings,
                    buy.copy(lines = listOf(line(phone, 2.0, 8000.0, serials = "A1"))),
                    null,
                    null,
                ),
            ).contains("serial"),
        )
        assertTrue(
            stop(
                BillRules.check(
                    Db.queries,
                    Db.settings,
                    buy.copy(lines = listOf(line(phone, 2.0, 8000.0, serials = "A1, A1"))),
                    null,
                    null,
                ),
            ).contains("twice"),
        )
        Db.saveEntry(buy)
        assertTrue(
            stop(
                BillRules.check(Db.queries, Db.settings, buy.copy(id = newId()), null, null),
            ).contains("already in stock"),
        )
        fun sell(sn: String) = Entry(
            type = EntryType.SALE,
            storeId = Db.storeId,
            lines = listOf(line(phone, 1.0, serials = sn)),
            paid = Paise.of(9000.0),
        )
        assertSame(BillRules.Result.Ok, BillRules.check(Db.queries, Db.settings, sell("A1"), null, null))
        assertTrue(stop(BillRules.check(Db.queries, Db.settings, sell("Z9"), null, null)).contains("not in stock"))

        val med = Item(
            storeId = Db.storeId,
            name = "Med",
            trackBatch = true,
            openingStock = 5.0,
            openingBatch = "B1",
            salePrice = 3.0,
        ).also {
            Db.saveItem(it)
        }
        val in1 =
            Entry(
                type = EntryType.PURCHASE,
                storeId = Db.storeId,
                lines = listOf(line(med, 1.0, 2.0)),
                paid = Paise.of(2.0),
            )
        assertTrue(stop(BillRules.check(Db.queries, Db.settings, in1, null, null)).contains("batch"))
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(
                Db.queries,
                Db.settings,
                in1.copy(lines = listOf(line(med, 1.0, 2.0, batch = "B2"))),
                null,
                null,
            ),
        )
        val out1 =
            Entry(type = EntryType.SALE, storeId = Db.storeId, lines = listOf(line(med, 1.0)), paid = Paise.of(3.0))
        assertTrue(stop(BillRules.check(Db.queries, Db.settings, out1, null, null)).contains("batch"))
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(
                Db.queries,
                Db.settings,
                out1.copy(lines = listOf(line(med, 1.0, batch = "B1"))),
                null,
                null,
            ),
        )
    }

    @Test fun ratesOnBillsShowPaise() {
        assertEquals("525.50", com.stockbook.app.util.rate(525.5))
        assertEquals("15.00", com.stockbook.app.util.rate(15.0))
        assertEquals("0.00", com.stockbook.app.util.rate(0.0))
        assertEquals("84.7458", com.stockbook.app.util.rate(100 / 1.18))
        assertEquals("8.3333", com.stockbook.app.util.rate(100.0 / 12))
    }

    @Test fun cgstAndSgstAlwaysAddUpToTheTax() {
        assertEquals(5.36 to 5.35, gstHalves(10.71))
        assertEquals(5.0 to 5.0, gstHalves(10.0))
        assertEquals(0.01 to 0.0, gstHalves(0.01))
        val gstItem = Item(
            storeId = Db.storeId,
            name = "Soap",
            openingStock = 5.0,
            salePrice = 89.29,
            gst = 12.0,
        ).also {
            Db.saveItem(it)
        }
        val bill = Entry(
            type = EntryType.SALE,
            storeId = Db.storeId,
            lines = listOf(
                EntryLine(
                    gstItem.id,
                    "Soap",
                    1.0,
                    100 / 1.12,
                    12.0,
                    "PCS",
                ),
            ),
            paid = Paise.of(100.0),
        )
        assertEquals(10.71, bill.tax.rupees(), 1e-9)
        val split = com.stockbook.app.util.taxSplit(bill)
        assertEquals(listOf("CGST", "SGST"), split.map { it.first })
        assertEquals("the two lines on the bill add up to its tax", bill.tax.rupees(), split.sumOf { it.second }, 1e-9)
        // The accounting export needs no "Round Off" line for a paisa that was never there.
        val voucher = com.stockbook.app.util.TallyExport.vouchers(Db.queries, listOf(bill)).first()
        assertEquals(0.0, voucher.lines.sumOf { it.amount }, 1e-9)
        assertTrue(voucher.lines.none { it.ledger == com.stockbook.app.util.TallyExport.ROUND })
    }

    @Test fun balancesAddUpExactlyInPaise() {
        // 10,000 payments of 10 paise: as Double this summed to 1000.0000000001588.
        val list = (1..10_000).map {
            Entry(
                id = "r$it",
                type = EntryType.PAYMENT_IN,
                number = it,
                storeId = Db.storeId,
                partyId = ravi.id,
                paid = Paise.of(0.10),
            )
        }
        Db.applyChanges(
            JSONObject().put("now", 1).put("dels", JSONArray())
                .put(
                    "puts",
                    JSONArray().apply {
                        list.forEach { put(JSONObject().put("t", "entries").put("at", 1).put("v", it.toJson())) }
                    },
                ),
            force = true,
        )
        assertEquals("cash went up by exactly 1,000", 1000.0, Db.accountBalance(Db.account(CASH_ACCOUNT)!!), 0.0)
        assertEquals("party balance went down by exactly 1,000", -1000.0, Db.partyBalance(Db.party(ravi.id)!!), 0.0)
        assertEquals(1000L * 100, toPaise(1000.0))
        assertEquals(268L, toPaise(2.675))
        assertEquals(-268L, toPaise(-2.675))
    }

    // ---------- lookups ----------

    @Test fun lookupsAlwaysMatchTheLists() {
        val r = java.util.Random(7)
        val ids = ArrayList<String>()
        repeat(300) { n ->
            when (r.nextInt(4)) {
                0, 1 -> Item(storeId = Db.storeId, name = "Item $n").also {
                    Db.saveItem(it)
                    ids += it.id
                }

                2 -> ids.randomOrNull(kotlin.random.Random(n))?.let {
                    Db.saveItem(Db.item(it)?.copy(salePrice = n.toDouble()) ?: return@let)
                }

                else -> ids.randomOrNull(kotlin.random.Random(n))?.let { Db.deleteItem(it) }
            }
            ids.forEach { id -> assertSame(Db.items.firstOrNull { it.id == id }, Db.item(id)) }
        }
        assertNull(Db.item(null))
        assertNull(Db.item(""))
        assertNull(Db.item("no-such-id"))
        assertSame(Db.parties.single(), Db.party(ravi.id))
        Db.deleteParty(ravi.id)
        assertNull(Db.party(ravi.id))
    }

    @Test fun lookupsStayFastWithManyBills() {
        val n = 20_000
        val list = (1..n).map {
            Entry(
                id = "e$it",
                type = EntryType.EXPENSE,
                number = it,
                storeId = Db.storeId,
                paid = Paise.of(1.0),
                category = "Tea",
            )
        }
        Db.applyChanges(
            JSONObject().put("now", Db.clock()).put("dels", JSONArray())
                .put(
                    "puts",
                    JSONArray().apply {
                        list.forEach { put(JSONObject().put("t", "entries").put("at", 1).put("v", it.toJson())) }
                    },
                ),
            force = true,
        )
        assertEquals(n, Db.entries.size)
        Db.entry("e1") // builds the index once
        val t0 = System.nanoTime()
        var found = 0
        repeat(5) { for (i in 1..n) if (Db.entry("e$i") != null) found++ }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(5 * n, found)
        // 100,000 lookups: walking the list for each one took many seconds; by index it is a few milliseconds.
        assertTrue("100,000 lookups took $ms ms", ms < 2_000)
    }
}
