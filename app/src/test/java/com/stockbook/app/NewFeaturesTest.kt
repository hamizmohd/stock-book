package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.util.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs

/** Round-off, cess, composition, e-way bill, books, audit/recycle bin, price lists, credit limit, loyalty, serials, production, reorder, sync. */
class NewFeaturesTest {
    @Before fun reset() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings {
            Settings(
                state = "Madhya Pradesh",
                businessName = "Test Shop",
                gstin = "23AAAPG1234K1Z9",
                pincode = "452001",
                city = "Indore",
                address = "12 Sadar Bazaar",
                currentStoreId = testShop.storeId,
            )
        }
        testShop.session.user = null
    }

    private fun item(
        name: String,
        open: Double = 100.0,
        pp: Double = 10.0,
        sp: Double = 15.0,
        gst: Double = 0.0,
        f: (Item) -> Item = {
            it
        },
    ) = f(
        Item(
            storeId = testShop.storeId,
            name = name,
            openingStock = open,
            purchasePrice = pp,
            salePrice = sp,
            gst = gst,
            hsn = "1006",
        ),
    ).also {
        testShop.saveItem(it)
    }

    private fun party(name: String, f: (Party) -> Party = { it }) =
        f(Party(name = name, state = "Madhya Pradesh", pincode = "452010", city = "Indore")).also {
            testShop.saveParty(it)
        }

    private fun sale(vararg l: EntryLine, p: Party? = null, paid: Double = 0.0, f: (Entry) -> Entry = { it }): Entry =
        f(
            Entry(
                type = EntryType.SALE,
                storeId = testShop.storeId,
                partyId = p?.id,
                lines = l.toList(),
                paid = Paise.of(paid),
                igst = testShop.isInterState(p),
            ),
        )
            .also { testShop.saveEntry(it) }.let { testShop.entry(it.id)!! }

    private fun line(i: Item, q: Double, price: Double = i.salePrice, cess: Double = 0.0, serials: String = "") =
        EntryLine(i.id, i.name, q, price, i.gst, i.unit, cess = cess, serials = serials)

    @Test fun roundOffAndCessInTotalsTallyAndEInvoice() {
        val cola = item("Cola", gst = 28.0, sp = 33.33) { it.copy(cess = 12.0) }
        val ravi = party("Ravi") { it.copy(gstin = "23AAKPR5678M1Z3") }
        val raw = Entry(type = EntryType.SALE, lines = listOf(line(cola, 3.0, cess = 12.0))).rawTotal
        val e =
            sale(line(cola, 3.0, cess = 12.0), p = ravi) {
                it.copy(roundOff = Paise.of(Math.round(raw.rupees()) - raw.rupees()))
            }
        assertEquals(28.00, e.tax.rupees(), 1e-9) // 99.99 × 28% = 27.9972 → rounded to paise on the bill
        assertEquals(12.00, e.cess.rupees(), 1e-9) // 99.99 × 12% = 11.9988 → 12.00
        assertEquals(Math.round(raw.rupees()).toDouble(), e.billTotal.rupees(), 1e-9)
        assertTrue(taxSplit(e).any { it.first == "Cess" })
        val vs = TallyExport.vouchers(testShop.queries, listOf(e))
        vs.forEach { v -> assertEquals(0.0, v.lines.sumOf { it.amount }, 0.001) }
        assertTrue(vs.first().lines.any { it.ledger == "Output Cess" })
        val inv = EInvoice.invoice(testShop.queries, e)
        assertEquals(r(e.cess.rupees()), inv.getJSONObject("ValDtls").getDouble("CesVal"), 0.001)
        assertEquals(r(e.roundOff.rupees()), inv.getJSONObject("ValDtls").getDouble("RndOffAmt"), 0.001)
        assertEquals(r(e.billTotal.rupees()), inv.getJSONObject("ValDtls").getDouble("TotInvVal"), 0.001)
    }

    private fun r(v: Double) = Math.round(v * 100) / 100.0

    @Test fun eWayBillAndComposition() {
        val tv = item("LED TV", gst = 18.0, sp = 30_000.0, pp = 25_000.0)
        val p =
            party("Far Away Traders") {
                it.copy(gstin = "27ABCDE1234F1Z5", state = "Maharashtra", pincode = "400001", city = "Mumbai")
            }
        val big = sale(line(tv, 2.0), p = p)
        var (obj, bad) = EWayBill.build(testShop.queries, 0..Long.MAX_VALUE)
        assertEquals(0, obj.getJSONArray("billLists").length())
        assertTrue(bad.single().second.containsAll(listOf("Distance in km", "Vehicle no.")))
        testShop.saveEntry(big.copy(vehicleNo = "MP09 AB 1234", distanceKm = 590))
        EWayBill.build(testShop.queries, 0..Long.MAX_VALUE).let {
            obj = it.first
            bad = it.second
        }
        assertTrue(bad.isEmpty())
        val b = obj.getJSONArray("billLists").getJSONObject(0)
        assertEquals("MP09AB1234", b.getString("vehicleNo"))
        assertEquals(23, b.getInt("fromStateCode"))
        assertEquals(27, b.getInt("toStateCode"))
        assertEquals(r(big.tax.rupees()), b.getDouble("igstValue"), 0.001)
        assertEquals(1006, b.getJSONArray("itemList").getJSONObject(0).getLong("hsnCode"))

        testShop.updateSettings { it.copy(composition = true, compositionRate = 1.0) }
        assertEquals("BILL OF SUPPLY", billTitle(testShop.queries, big))
        val c = Composition.summary(testShop.queries, 0..Long.MAX_VALUE)
        assertEquals(60_000.0, c.turnover, 1e-6)
        assertEquals(600.0, c.tax, 1e-6)
    }

    @Test fun booksBalanceAndBalanceSheetTallies() {
        val rice = item("Rice", open = 10.0, pp = 100.0, sp = 150.0, gst = 5.0)
        val ravi = party("Ravi") { it.copy(openingBalance = Paise.of(500.0)) }
        val sup = party("Supplier") { it.copy(type = PartyType.SUPPLIER, openingBalance = Paise.of(-2000.0)) }
        testShop.saveAccount(testShop.account(CASH_ACCOUNT)!!.copy(openingBalance = Paise.of(1000.0)))
        testShop.saveEntry(
            Entry(
                type = EntryType.PURCHASE,
                storeId = testShop.storeId,
                partyId = sup.id,
                lines = listOf(line(rice, 20.0, 110.0)),
                paid = Paise.of(1000.0),
            ),
        )
        sale(line(rice, 5.0), p = ravi, paid = 300.0)
        sale(line(rice, 2.0), paid = 315.0)
        testShop.saveEntry(
            Entry(type = EntryType.EXPENSE, storeId = testShop.storeId, paid = Paise.of(200.0), category = "Rent"),
        )
        testShop.saveEntry(
            Entry(type = EntryType.INCOME, storeId = testShop.storeId, paid = Paise.of(50.0), category = "Commission"),
        )
        val tb = Books.trialBalance(testShop.queries)
        assertEquals(0.0, tb.sumOf { it.amount }, 0.01)
        assertEquals(testShop.partyBalance(testShop.party(ravi.id)!!), tb.first { it.ledger == "Ravi" }.amount, 0.01)
        assertEquals(
            testShop.accountBalance(testShop.account(CASH_ACCOUNT)!!),
            tb.first {
                it.ledger == "Cash"
            }.amount,
            0.01,
        )
        val bs = Books.balanceSheet(testShop.queries)
        assertEquals(bs.totalAssets, bs.totalLiabilities, 0.01)
        val pnl = Books.profitAndLoss(testShop.queries)
        assertTrue(pnl.netProfit != 0.0)
        val (_, rows) = Books.ledger(testShop.queries, "Ravi")
        assertEquals(testShop.partyBalance(testShop.party(ravi.id)!!), rows.last().second, 0.01)
    }

    @Test fun activityLogAndRecycleBin() {
        val rice = item("Rice")
        val e = sale(line(rice, 2.0), paid = 30.0)
        testShop.saveEntry(e.copy(lines = listOf(line(rice, 3.0)), paid = Paise.of(45.0)))
        assertTrue(testShop.audits.first().summary.contains("Rice 2 → 3"))
        testShop.deleteEntry(e.id)
        assertEquals(97.0 + 3.0, testShop.stockOf(rice.id), 1e-9)
        val bin = testShop.recycleBin()
        assertEquals(1, bin.size)
        assertTrue(testShop.restoreDeleted(bin.first()))
        assertEquals(97.0, testShop.stockOf(rice.id), 1e-9)
        assertTrue(testShop.recycleBin().isEmpty())
        assertEquals(listOf("restore", "delete", "edit", "add"), testShop.audits.take(4).map { it.action })
    }

    @Test fun priceListCreditLimitAndLoyalty() {
        val rice = item("Rice", sp = 50.0) { it.copy(wholesalePrice = 45.0) }
        val pl = PriceList(name = "Hotels", prices = mapOf(rice.id to 42.0)).also { testShop.savePriceList(it) }
        val hotel = party("Hotel") { it.copy(priceListId = pl.id, creditLimit = Paise.of(1000.0)) }
        assertEquals(42.0, testShop.salePriceFor(rice, testShop.party(hotel.id)), 1e-9)
        assertEquals(50.0, testShop.salePriceFor(rice, null), 1e-9)
        sale(line(rice, 20.0, 42.0), p = hotel)
        assertEquals(0.0, testShop.overCreditLimit(testShop.party(hotel.id), 100.0), 1e-9)
        assertEquals(260.0, testShop.overCreditLimit(testShop.party(hotel.id), 420.0), 1e-9)
        testShop.deletePriceList(pl.id)
        assertNull(testShop.party(hotel.id)!!.priceListId)

        testShop.updateSettings { it.copy(loyalty = true, pointsPer100 = 2.0, pointValue = 1.0) }
        val c = party("Loyal")
        sale(line(rice, 50.0, 50.0), p = c, paid = 2500.0)
        assertEquals(50.0, testShop.points(testShop.party(c.id)), 1e-9)
        val used =
            sale(line(rice, 2.0, 50.0), p = c, paid = 80.0) { it.copy(pointsUsed = 20.0, discount = Paise.of(20.0)) }
        assertEquals(50.0 - 20.0 + 1.6, testShop.points(testShop.party(c.id)) + 0.6, 1e-9) // 31.6 → 31 whole points
        assertEquals(50.0, testShop.points(testShop.party(c.id), except = used), 1e-9)
    }

    @Test fun serialNumbersProductionAndReorder() {
        val phone = item("Phone", open = 0.0) { it.copy(trackSerial = true) }
        testShop.saveEntry(
            Entry(
                type = EntryType.PURCHASE,
                storeId = testShop.storeId,
                lines = listOf(line(phone, 3.0, 9000.0, serials = "IMEI1, IMEI2, IMEI3")),
            ),
        )
        assertEquals(setOf("IMEI1", "IMEI2", "IMEI3"), testShop.serialsInStock(phone.id))
        sale(line(phone, 1.0, 12000.0, serials = "IMEI2"), paid = 12000.0)
        assertEquals(setOf("IMEI1", "IMEI3"), testShop.serialsInStock(phone.id))
        assertEquals(listOf(EntryType.SALE, EntryType.PURCHASE), testShop.findSerial("imei2").map { it.type })

        val flour = item("Flour", open = 50.0, pp = 30.0)
        val sugar = item("Sugar", open = 20.0, pp = 40.0)
        val cake = item("Cake", open = 0.0) { it.copy(bom = listOf(BomLine(flour.id, 0.5), BomLine(sugar.id, 0.25))) }
        val made = testShop.produce(testShop.item(cake.id)!!, 10.0)!!
        assertEquals(10.0, testShop.stockOf(cake.id), 1e-9)
        assertEquals(45.0, testShop.stockOf(flour.id), 1e-9)
        assertEquals(17.5, testShop.stockOf(sugar.id), 1e-9)
        assertEquals((0.5 * 30 + 0.25 * 40), made.lines.single().price, 1e-9)

        val fast = item("Fast seller", open = 40.0)
        repeat(10) { sale(line(fast, 3.0), paid = 45.0) } // 30 sold in the last 30 days → 1 a day, 10 left
        val ro = testShop.reorderList().first { it.item.id == fast.id }
        assertEquals(10.0, ro.daysLeft, 1e-6)
        assertEquals(20.0, ro.suggest, 1e-6)
    }

    @Test fun twoPhonesSyncMergeAndDeletes() {
        val a = Files.createTempDirectory("phoneA").toFile()
        val b = Files.createTempDirectory("phoneB").toFile()
        // Phone A (main) has the shop's data.
        testShop.reopen(a)
        val rice = Item(storeId = testShop.storeId, name = "Rice", openingStock = 50.0, salePrice = 60.0).also {
            testShop.saveItem(it)
        }
        val ravi = Party(name = "Ravi").also { testShop.saveParty(it) }
        testShop.saveAccount(
            testShop.account(BANK_ACCOUNT)!!.copy(name = "HDFC Bank", openingBalance = Paise.of(5000.0)),
        )
        testShop.saveEntry(
            Entry(
                type = EntryType.SALE,
                storeId = testShop.storeId,
                partyId = ravi.id,
                lines = listOf(EntryLine(rice.id, "Rice", 5.0, 60.0, 0.0, "PCS")),
            ),
        )
        val fromA = testShop.changesSince(0)
        testShop.flush()

        // Phone B joins empty: takes A's data as it is (A's bank name wins over B's blank default).
        testShop.reopen(b)
        assertTrue(testShop.isEmptyShop())
        testShop.applyChanges(fromA, force = true)
        testShop.dropEmptyLocalStores()
        assertEquals(1, testShop.stores.size)
        assertEquals(45.0, testShop.stockOf(rice.id), 1e-9)
        assertEquals("HDFC Bank", testShop.account(BANK_ACCOUNT)!!.name)
        val bSince = testShop.clock()
        Thread.sleep(5)
        testShop.saveEntry(
            Entry(
                type = EntryType.SALE,
                storeId = testShop.storeId,
                lines = listOf(EntryLine(rice.id, "Rice", 2.0, 60.0, 0.0, "PCS")),
                paid = Paise.of(120.0),
            ),
        )
        testShop.saveParty(testShop.party(ravi.id)!!.copy(phone = "98765"))
        val fromB = testShop.changesSince(bSince)
        assertEquals(3, fromB.getJSONArray("puts").length()) // sale + its activity-log row, party
        testShop.flush()

        // Back on A (after a restart): B's sale and edit arrive; a delete on A then reaches B.
        testShop.reopen(a)
        val aSince = testShop.clock()
        Thread.sleep(5)
        testShop.applyChanges(fromB)
        assertEquals(43.0, testShop.stockOf(rice.id), 1e-9)
        assertEquals("98765", testShop.party(ravi.id)!!.phone)
        val firstSale = testShop.entries.first { it.partyId == ravi.id }
        testShop.deleteEntry(firstSale.id)
        val back = testShop.changesSince(aSince)
        testShop.flush()
        testShop.reopen(b)
        // An older edit coming back must not overwrite B's newer phone number.
        testShop.applyChanges(fromA)
        assertEquals("98765", testShop.party(ravi.id)!!.phone)
        testShop.applyChanges(back)
        assertNull(testShop.entry(firstSale.id))
        assertEquals(48.0, testShop.stockOf(rice.id), 1e-9)
    }

    @Test fun regionalLanguagesMatchRealPhrasesAndKeepPlaceholders() {
        val ph = Regex("\\{\\d}")
        listOf(
            "mr" to MARATHI,
            "gu" to GUJARATI,
            "ta" to TAMIL,
            "te" to TELUGU,
            "kn" to KANNADA,
            "ml" to MALAYALAM,
        ).forEach { (code, map) ->
            assertTrue(code, map.size >= 290)
            map.forEach { (en, tr) ->
                assertTrue("$code: '$en' is not a phrase the app shows", en in HINDI)
                assertEquals(
                    "$code: placeholders in '$en'",
                    ph.findAll(en).map {
                        it.value
                    }.sorted().toList(),
                    ph.findAll(tr).map { it.value }.sorted().toList(),
                )
            }
            testShop.updateSettings { it.copy(language = code) }
            assertEquals(map["Stock In"], t("Stock In"))
            assertTrue("$code is in the language list", LANGUAGES.any { it.first == code })
            assertEquals(
                "Reconcile HDFC".let { _ ->
                    t("Reconcile {0}", "HDFC")
                },
                map["Reconcile {0}"]!!.replace("{0}", "HDFC"),
            )
        }
        testShop.updateSettings { it.copy(language = "en") }
    }

    @Test fun tallyXmlStillWellFormedWithNewLedgers() {
        val cola = item("Cola", gst = 28.0) { it.copy(cess = 12.0) }
        sale(line(cola, 2.0, cess = 12.0), paid = 10.0) { it.copy(roundOff = Paise.of(0.3)) }
        val vs = TallyExport.vouchers(testShop.queries, testShop.entries.toList())
        val f = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        f.parse(TallyExport.vouchersXml(vs).byteInputStream())
        f.parse(TallyExport.mastersXml(TallyExport.ledgers(testShop.queries, vs)).byteInputStream())
        assertTrue(vs.all { v -> abs(v.lines.sumOf { it.amount }) < 0.001 })
    }
}
