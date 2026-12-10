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
        testShop.session.user = null
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings { Settings(businessName = "Test Shop", currentStoreId = testShop.storeId) }
        rice =
            Item(
                storeId = testShop.storeId,
                name = "Rice",
                openingStock = 10.0,
                purchasePrice = 10.0,
                salePrice = 15.0,
            ).also {
                testShop.saveItem(it)
            }
        ravi = Party(name = "Ravi", creditLimit = Paise.of(100.0)).also { testShop.saveParty(it) }
    }

    @After fun owner() {
        testShop.session.user = null
    }

    private fun line(i: Item, q: Double, price: Double = i.salePrice, serials: String = "", batch: String = "") =
        EntryLine(i.id, i.name, q, price, 0.0, i.unit, serials = serials, batch = batch)

    private fun sale(q: Double = 1.0, party: Party? = null, paid: Double = q * 15.0) = Entry(
        type = EntryType.SALE,
        storeId = testShop.storeId,
        partyId = party?.id,
        lines = listOf(line(rice, q)),
        paid = Paise.of(paid),
        createdBy = testShop.session.name,
        createdById = testShop.session.user?.id.orEmpty(),
    )

    private fun login(role: Role, name: String = "Staff") {
        testShop.session.user = Staff(name = name, role = role)
    }

    // ---------- roles are enforced where the data changes ----------

    @Test fun salesOperatorCanSellButNotDeleteOrBuy() {
        val ownerBill = sale().also { testShop.saveEntry(it) }
        login(Role.SALES, "Ramesh")

        val mine = sale().also { testShop.saveEntry(it) }
        assertNotNull("a sales operator can make a sale", testShop.entry(mine.id))

        testShop.saveEntry(
            Entry(
                type = EntryType.PURCHASE,
                storeId = testShop.storeId,
                lines = listOf(line(rice, 5.0, 10.0)),
                paid = Paise.of(50.0),
            ),
        )
        assertTrue("…but not a purchase", testShop.entries.none { it.type == EntryType.PURCHASE })

        testShop.deleteEntry(mine.id)
        testShop.deleteParty(ravi.id)
        testShop.deleteItem(rice.id)
        assertNotNull(testShop.entry(mine.id))
        assertNotNull(testShop.party(ravi.id))
        assertNotNull(testShop.item(rice.id))

        testShop.saveEntry(testShop.entry(ownerBill.id)!!.copy(paid = Paise.of(0.0)))
        assertEquals("someone else's bill can't be changed", 15.0, testShop.entry(ownerBill.id)!!.paid.rupees(), 1e-9)
        testShop.saveEntry(testShop.entry(mine.id)!!.copy(remark = "corrected"))
        assertEquals("their own bill can", "corrected", testShop.entry(mine.id)!!.remark)

        testShop.saveItem(rice.copy(salePrice = 1.0))
        testShop.saveStaff(Staff(name = "Friend", role = Role.ADMIN))
        testShop.saveAccount(Account(name = "Mine"))
        assertEquals(15.0, testShop.item(rice.id)!!.salePrice, 1e-9)
        assertTrue(testShop.staff.isEmpty())
        assertTrue(testShop.accounts.none { it.name == "Mine" })
    }

    @Test fun viewerCanChangeNothing() {
        val bill = sale().also { testShop.saveEntry(it) }
        val before = testShop.toJson().toString()
        login(Role.VIEWER)

        testShop.saveEntry(sale())
        testShop.saveEntry(bill.copy(paid = Paise.of(1.0)))
        testShop.deleteEntry(bill.id)
        testShop.saveItem(rice.copy(name = "X"))
        testShop.deleteItem(rice.id)
        testShop.saveParty(ravi.copy(name = "X"))
        testShop.deleteParty(ravi.id)
        testShop.saveCategory(Category(name = "X"))
        testShop.saveStore(Store(name = "X"))
        testShop.deleteStore(testShop.storeId)
        testShop.savePriceList(PriceList(name = "X"))
        testShop.addBankLines(listOf(BankLine(accountId = BANK_ACCOUNT, date = 1, amount = Paise.of(5.0))))
        assertNull(testShop.produce(rice.copy(bom = listOf(BomLine(rice.id, 1.0))), 1.0))
        assertEquals(0, testShop.copyItems(listOf(rice.id), "elsewhere"))

        testShop.session.user = null
        assertEquals("nothing changed", before, testShop.toJson().toString())
    }

    @Test fun adminCanDeleteAndRestoreButNotManageStaff() {
        val bill = sale().also { testShop.saveEntry(it) }
        login(Role.ADMIN)
        testShop.deleteEntry(bill.id)
        assertNull(testShop.entry(bill.id))
        assertTrue(testShop.restoreDeleted(testShop.recycleBin().single()))
        assertNotNull(testShop.entry(bill.id))
        testShop.saveStaff(Staff(name = "Friend", role = Role.ADMIN))
        assertTrue(testShop.staff.isEmpty())
    }

    @Test fun aRefusalSaysWhyAndIsKeptForTheScreen() {
        val bill = sale().also { assertSame(SaveResult.Ok, testShop.saveEntry(it)) }
        assertSame(SaveResult.Ok, testShop.saveItem(rice.copy(salePrice = 16.0)))
        assertSame(SaveResult.Ok, testShop.saveParty(ravi.copy(phone = "1")))

        login(Role.SALES, "Ramesh")
        val before = testShop.lastRefusal?.seq ?: 0
        val refused = testShop.deleteEntry(bill.id)
        assertTrue(refused is SaveResult.Denied)
        val reason = (refused as SaveResult.Denied).reason
        assertTrue("the reason names the role: $reason", reason.contains(Role.SALES.label))
        assertEquals(reason, testShop.lastRefusal!!.reason)
        assertEquals("each refusal is a new event for the screen", before + 1, testShop.lastRefusal!!.seq)
        assertFalse(testShop.deleteParty(ravi.id).ok)
        assertFalse(testShop.deleteItem(rice.id).ok)
        assertFalse(testShop.saveStaff(Staff(name = "x")).ok)
        assertFalse(
            testShop.saveEntry(
                Entry(type = EntryType.PURCHASE, storeId = testShop.storeId, lines = listOf(line(rice, 1.0))),
            ).ok,
        )
        assertTrue("what the role may do still works", testShop.saveEntry(sale()).ok)
        assertEquals(before + 5, testShop.lastRefusal!!.seq)
        // Functions that return a count or a flag record the refusal too.
        assertEquals(0, testShop.copyItems(listOf(rice.id), "elsewhere"))
        assertEquals(before + 6, testShop.lastRefusal!!.seq)

        testShop.session.user = null
        // Refusals that are not about roles also say why.
        assertTrue((testShop.deleteStore(testShop.storeId) as SaveResult.Denied).reason.contains("last store"))
        assertTrue((testShop.deleteAccount(CASH_ACCOUNT) as SaveResult.Denied).reason.contains("Cash"))
        assertTrue((testShop.deleteEntry("no-such-bill") as SaveResult.Denied).reason.contains("no longer exists"))
        assertFalse(
            testShop.saveTransfer(
                Entry(
                    type = EntryType.TRANSFER_OUT,
                    storeId = testShop.storeId,
                    otherStoreId = "gone",
                    lines = listOf(line(rice, 1.0)),
                ),
            ).ok,
        )
        assertSame(SaveResult.Ok, testShop.deleteEntry(bill.id))
    }

    // ---------- bill rules ----------

    private fun stop(r: BillRules.Result): String =
        (r as? BillRules.Result.Stop)?.message ?: fail("expected a refusal, got $r").let { "" }

    @Test fun billRulesForMoneyEntries() {
        val pay = Entry(type = EntryType.PAYMENT_IN, storeId = testShop.storeId, paid = Paise.of(50.0))
        assertTrue(stop(BillRules.check(testShop.queries, testShop.settings, pay, null, null)).contains("party"))
        assertTrue(
            stop(
                BillRules.check(
                    testShop.queries,
                    testShop.settings,
                    pay.copy(partyId = ravi.id, paid = Paise.of(0.0)),
                    null,
                    null,
                ),
            ).contains("amount"),
        )
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(testShop.queries, testShop.settings, pay.copy(partyId = ravi.id), null, null),
        )
        val contra =
            Entry(
                type = EntryType.CONTRA,
                storeId = testShop.storeId,
                paid = Paise.of(10.0),
                accountId = CASH_ACCOUNT,
                toAccountId = CASH_ACCOUNT,
            )
        assertTrue(stop(BillRules.check(testShop.queries, testShop.settings, contra, null, null)).contains("different"))
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(testShop.queries, testShop.settings, contra.copy(toAccountId = BANK_ACCOUNT), null, null),
        )
    }

    @Test fun billRulesForAmounts() {
        assertSame(BillRules.Result.Ok, BillRules.check(testShop.queries, testShop.settings, sale(), null, null))
        assertTrue(
            stop(
                BillRules.check(testShop.queries, testShop.settings, sale().copy(lines = emptyList()), null, null),
            ).contains("quantity"),
        )
        assertTrue(
            stop(
                BillRules.check(testShop.queries, testShop.settings, sale().copy(paid = Paise.of(-1.0)), null, null),
            ).contains("negative"),
        )
        assertTrue(
            stop(
                BillRules.check(
                    testShop.queries,
                    testShop.settings,
                    sale(),
                    null,
                    null,
                    BillRules.Asked(typedDiscount = -5.0),
                ),
            ).contains("negative"),
        )
        assertTrue(
            stop(
                BillRules.check(
                    testShop.queries,
                    testShop.settings,
                    sale(paid = 0.0).copy(discount = Paise.of(100.0)),
                    null,
                    null,
                ),
            ).contains("Discount"),
        )
        // A cash sale with money still due, or overpaid, has nobody to hold the difference.
        assertTrue(
            stop(BillRules.check(testShop.queries, testShop.settings, sale(paid = 10.0), null, null)).contains("party"),
        )
        assertTrue(
            stop(
                BillRules.check(testShop.queries, testShop.settings, sale(paid = 99.0), null, null),
            ).contains("Paid more"),
        )
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(testShop.queries, testShop.settings, sale(party = ravi, paid = 10.0), null, null),
        )
    }

    @Test fun billRulesForCreditLimit() {
        val big = sale(q = 8.0, party = ravi, paid = 0.0) // 120 due, limit 100
        val ask = BillRules.check(testShop.queries, testShop.settings, big, null, null)
        assertEquals(20.0, (ask as BillRules.Result.AskCredit).over, 1e-9)
        assertSame(
            "once the owner agrees it may be saved",
            BillRules.Result.Ok,
            BillRules.check(testShop.queries, testShop.settings, big, null, null, BillRules.Asked(creditAgreed = true)),
        )
        login(Role.SALES)
        assertTrue(
            "staff can't wave a credit limit through",
            stop(
                BillRules.check(
                    testShop.queries,
                    testShop.settings,
                    big,
                    null,
                    null,
                    BillRules.Asked(isOwner = testShop.session.isOwner),
                ),
            ).contains("owner"),
        )
        testShop.session.user = null
        // Editing a bill only counts the extra it adds, not what it already added.
        testShop.saveEntry(sale(q = 6.0, party = ravi, paid = 0.0)) // 90 due
        val saved = testShop.entries.single()
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(testShop.queries, testShop.settings, saved.copy(remark = "same amount"), saved, null),
        )
    }

    @Test fun billRulesForStock() {
        val tooMany = sale(q = 12.0) // 10 in stock
        val ask = BillRules.check(testShop.queries, testShop.settings, tooMany, null, null)
        assertTrue((ask as BillRules.Result.AskStock).short.single().contains("available 10"))
        testShop.updateSettings { it.copy(blockNegativeStock = true) }
        assertTrue(stop(BillRules.check(testShop.queries, testShop.settings, tooMany, null, null)).contains("stock"))
        // Editing a saved bill: what it already took out counts as available again.
        testShop.saveEntry(sale(q = 9.0))
        val saved = testShop.entries.single()
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(
                testShop.queries,
                testShop.settings,
                saved.copy(lines = listOf(line(rice, 10.0)), paid = Paise.of(150.0)),
                saved,
                null,
            ),
        )
        // Billing a challan: its goods have already left.
        val challan = Entry(
            type = EntryType.DELIVERY_CHALLAN,
            storeId = testShop.storeId,
            partyId = ravi.id,
            lines = listOf(line(rice, 1.0)),
        ).also {
            testShop.saveEntry(it)
        }
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(testShop.queries, testShop.settings, sale(q = 1.0), null, testShop.entry(challan.id)),
        )
        assertTrue(
            BillRules.check(testShop.queries, testShop.settings, sale(q = 1.0), null, null) is BillRules.Result.Stop,
        )
    }

    @Test fun billRulesForSerialsAndBatches() {
        val phone = Item(storeId = testShop.storeId, name = "Phone", trackSerial = true, salePrice = 9000.0).also {
            testShop.saveItem(it)
        }
        val buy =
            Entry(
                type = EntryType.PURCHASE,
                storeId = testShop.storeId,
                lines = listOf(line(phone, 2.0, 8000.0, serials = "A1, A2")),
                paid = Paise.of(16000.0),
            )
        assertSame(BillRules.Result.Ok, BillRules.check(testShop.queries, testShop.settings, buy, null, null))
        assertTrue(
            stop(
                BillRules.check(
                    testShop.queries,
                    testShop.settings,
                    buy.copy(lines = listOf(line(phone, 2.0, 8000.0, serials = "A1"))),
                    null,
                    null,
                ),
            ).contains("serial"),
        )
        assertTrue(
            stop(
                BillRules.check(
                    testShop.queries,
                    testShop.settings,
                    buy.copy(lines = listOf(line(phone, 2.0, 8000.0, serials = "A1, A1"))),
                    null,
                    null,
                ),
            ).contains("twice"),
        )
        testShop.saveEntry(buy)
        assertTrue(
            stop(
                BillRules.check(testShop.queries, testShop.settings, buy.copy(id = newId()), null, null),
            ).contains("already in stock"),
        )
        fun sell(sn: String) = Entry(
            type = EntryType.SALE,
            storeId = testShop.storeId,
            lines = listOf(line(phone, 1.0, serials = sn)),
            paid = Paise.of(9000.0),
        )
        assertSame(BillRules.Result.Ok, BillRules.check(testShop.queries, testShop.settings, sell("A1"), null, null))
        assertTrue(
            stop(BillRules.check(testShop.queries, testShop.settings, sell("Z9"), null, null)).contains("not in stock"),
        )

        val med = Item(
            storeId = testShop.storeId,
            name = "Med",
            trackBatch = true,
            openingStock = 5.0,
            openingBatch = "B1",
            salePrice = 3.0,
        ).also {
            testShop.saveItem(it)
        }
        val in1 =
            Entry(
                type = EntryType.PURCHASE,
                storeId = testShop.storeId,
                lines = listOf(line(med, 1.0, 2.0)),
                paid = Paise.of(2.0),
            )
        assertTrue(stop(BillRules.check(testShop.queries, testShop.settings, in1, null, null)).contains("batch"))
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(
                testShop.queries,
                testShop.settings,
                in1.copy(lines = listOf(line(med, 1.0, 2.0, batch = "B2"))),
                null,
                null,
            ),
        )
        val out1 =
            Entry(
                type = EntryType.SALE,
                storeId = testShop.storeId,
                lines = listOf(line(med, 1.0)),
                paid = Paise.of(3.0),
            )
        assertTrue(stop(BillRules.check(testShop.queries, testShop.settings, out1, null, null)).contains("batch"))
        assertSame(
            BillRules.Result.Ok,
            BillRules.check(
                testShop.queries,
                testShop.settings,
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
        assertEquals("84.75", com.stockbook.app.util.rate(100 / 1.18))
        assertEquals("8.33", com.stockbook.app.util.rate(100.0 / 12))
        assertEquals("43.81", com.stockbook.app.util.rate(46 / 1.05))
    }

    @Test fun cgstAndSgstAlwaysAddUpToTheTax() {
        assertEquals(5.36 to 5.35, gstHalves(10.71))
        assertEquals(5.0 to 5.0, gstHalves(10.0))
        assertEquals(0.01 to 0.0, gstHalves(0.01))
        val gstItem = Item(
            storeId = testShop.storeId,
            name = "Soap",
            openingStock = 5.0,
            salePrice = 89.29,
            gst = 12.0,
        ).also {
            testShop.saveItem(it)
        }
        val bill = Entry(
            type = EntryType.SALE,
            storeId = testShop.storeId,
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
        val voucher = com.stockbook.app.util.TallyExport.vouchers(testShop.queries, listOf(bill)).first()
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
                storeId = testShop.storeId,
                partyId = ravi.id,
                paid = Paise.of(0.10),
            )
        }
        testShop.applyChanges(
            JSONObject().put("now", 1).put("dels", JSONArray())
                .put(
                    "puts",
                    JSONArray().apply {
                        list.forEach { put(JSONObject().put("t", "entries").put("at", 1).put("v", it.toJson())) }
                    },
                ),
            force = true,
        )
        assertEquals(
            "cash went up by exactly 1,000",
            1000.0,
            testShop.accountBalance(testShop.account(CASH_ACCOUNT)!!),
            0.0,
        )
        assertEquals(
            "party balance went down by exactly 1,000",
            -1000.0,
            testShop.partyBalance(testShop.party(ravi.id)!!),
            0.0,
        )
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
                0, 1 -> Item(storeId = testShop.storeId, name = "Item $n").also {
                    testShop.saveItem(it)
                    ids += it.id
                }

                2 -> ids.randomOrNull(kotlin.random.Random(n))?.let {
                    testShop.saveItem(testShop.item(it)?.copy(salePrice = n.toDouble()) ?: return@let)
                }

                else -> ids.randomOrNull(kotlin.random.Random(n))?.let { testShop.deleteItem(it) }
            }
            ids.forEach { id -> assertSame(testShop.items.firstOrNull { it.id == id }, testShop.item(id)) }
        }
        assertNull(testShop.item(null))
        assertNull(testShop.item(""))
        assertNull(testShop.item("no-such-id"))
        assertSame(testShop.parties.single(), testShop.party(ravi.id))
        testShop.deleteParty(ravi.id)
        assertNull(testShop.party(ravi.id))
    }

    @Test fun lookupsStayFastWithManyBills() {
        val n = 20_000
        val list = (1..n).map {
            Entry(
                id = "e$it",
                type = EntryType.EXPENSE,
                number = it,
                storeId = testShop.storeId,
                paid = Paise.of(1.0),
                category = "Tea",
            )
        }
        testShop.applyChanges(
            JSONObject().put("now", testShop.clock()).put("dels", JSONArray())
                .put(
                    "puts",
                    JSONArray().apply {
                        list.forEach { put(JSONObject().put("t", "entries").put("at", 1).put("v", it.toJson())) }
                    },
                ),
            force = true,
        )
        assertEquals(n, testShop.entries.size)
        testShop.entry("e1") // builds the index once
        val t0 = System.nanoTime()
        var found = 0
        repeat(5) { for (i in 1..n) if (testShop.entry("e$i") != null) found++ }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(5 * n, found)
        // 100,000 lookups: walking the list for each one took many seconds; by index it is a few milliseconds.
        assertTrue("100,000 lookups took $ms ms", ms < 2_000)
    }
}
