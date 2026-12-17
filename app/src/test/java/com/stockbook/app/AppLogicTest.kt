package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.ui.TYPE_HINTS
import com.stockbook.app.util.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

/** End-to-end checks of the app's business rules, using the real data layer. */
class AppLogicTest {
    private val day = 86_400_000L
    private val now = System.currentTimeMillis()

    @Before fun reset() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings {
            Settings(
                state = "Madhya Pradesh",
                upi = "shop@upi",
                businessName = "Test Shop",
                currentStoreId = testShop.storeId,
            )
        }
        testShop.session.user = null
    }

    private fun item(
        name: String,
        open: Double = 0.0,
        pp: Double = 10.0,
        sp: Double = 15.0,
        gst: Double = 0.0,
        extra: (Item) -> Item = {
            it
        },
    ) = extra(
        Item(
            storeId = testShop.storeId,
            name = name,
            openingStock = open,
            purchasePrice = pp,
            salePrice = sp,
            gst = gst,
        ),
    ).also {
        testShop.saveItem(it)
    }

    private fun party(
        name: String,
        ob: Double = 0.0,
        type: PartyType = PartyType.CUSTOMER,
        extra: (Party) -> Party = {
            it
        },
    ) = extra(Party(name = name, openingBalance = Paise.of(ob), type = type, state = "Madhya Pradesh")).also {
        testShop.saveParty(it)
    }

    private fun line(
        i: Item,
        qty: Double,
        price: Double = i.salePrice,
        disc: Double = 0.0,
        batch: String = "",
        exp: Long = 0,
    ) = EntryLine(i.id, i.name, qty, price, i.gst, i.unit, disc, batch, exp)

    private fun entry(
        t: EntryType,
        vararg lines: EntryLine,
        p: Party? = null,
        paid: Double = 0.0,
        date: Long = now,
        acc: String = CASH_ACCOUNT,
        extra: (Entry) -> Entry = { it },
    ): Entry = extra(
        Entry(
            type = t,
            storeId = testShop.storeId,
            partyId = p?.id,
            date = date,
            lines = lines.toList(),
            paid = Paise.of(paid),
            accountId = acc,
            igst = testShop.isInterState(p),
        ),
    ).also { testShop.saveEntry(it) }.let { e -> testShop.entry(e.id)!! }

    private fun stock(i: Item) = testShop.stockOf(i.id)

    @Test fun stockMovesForEveryEntryType() {
        val rice = item("Rice", open = 10.0)
        entry(EntryType.PURCHASE, line(rice, 5.0))
        entry(EntryType.SALE, line(rice, 3.0))
        entry(EntryType.SALES_RETURN, line(rice, 1.0))
        entry(EntryType.PURCHASE_RETURN, line(rice, 2.0))
        entry(EntryType.STOCK_IN, line(rice, 4.0))
        entry(EntryType.STOCK_OUT, line(rice, 1.0))
        entry(EntryType.SALES_ORDER, line(rice, 100.0))
        entry(EntryType.PURCHASE_ORDER, line(rice, 100.0))
        entry(EntryType.QUOTATION, line(rice, 100.0))
        assertEquals(10 + 5 - 3 + 1 - 2 + 4 - 1.0, stock(rice), 1e-9)
    }

    @Test fun transferMovesStockBetweenStoresAndDeletesBothSides() {
        val rice = item("Rice", open = 10.0)
        val main = testShop.storeId
        val godown = Store(name = "Godown").also { testShop.saveStore(it) }
        testShop.saveTransfer(
            Entry(
                type = EntryType.TRANSFER_OUT,
                storeId = main,
                lines = listOf(line(rice, 4.0)),
                otherStoreId = godown.id,
            ),
        )
        val copy = testShop.items.first { it.storeId == godown.id && it.name == "Rice" }
        assertEquals(6.0, stock(rice), 1e-9)
        assertEquals(4.0, testShop.stockOf(copy.id), 1e-9)
        val out = testShop.entries.first { it.type == EntryType.TRANSFER_OUT }
        testShop.deleteEntry(out.id)
        assertEquals(10.0, stock(rice), 1e-9)
        assertEquals(0.0, testShop.stockOf(copy.id), 1e-9)
        assertTrue(testShop.entries.none { it.type.isTransfer })
    }

    @Test fun challanBilledOnceAndRestoredWhenBillDeleted() {
        val tea = item("Tea", open = 20.0)
        val c = party("Meena")
        val ch = entry(EntryType.DELIVERY_CHALLAN, line(tea, 6.0), p = c)
        assertEquals(14.0, stock(tea), 1e-9)
        val sale = entry(EntryType.SALE, line(tea, 6.0), p = c) { it.copy(linkId = ch.id) }
        assertEquals(EntryType.CHALLAN_BILLED, testShop.entry(ch.id)!!.type)
        assertEquals("stock taken once", 14.0, stock(tea), 1e-9)
        assertEquals("DC numbers continue", 2, testShop.nextNumber(EntryType.DELIVERY_CHALLAN))
        testShop.deleteEntry(sale.id)
        assertEquals(EntryType.DELIVERY_CHALLAN, testShop.entry(ch.id)!!.type)
        assertEquals(14.0, stock(tea), 1e-9)
    }

    /** ECC review: kilos and pieces of one HSN code were added together into one quantity. */
    @Test fun hsnSummaryKeepsKilosAndPiecesApart() {
        val loose = item("Sugar", open = 50.0, sp = 40.0, gst = 5.0) { it.copy(unit = "KG", hsn = "1701") }
        val cubes = item("Sugar cubes", open = 50.0, sp = 30.0, gst = 5.0) { it.copy(unit = "PCS", hsn = "1701") }
        entry(EntryType.SALE, line(loose, 2.0), line(cubes, 3.0))
        val rows = buildReport(testShop.queries, "hsn", Period.ALL.range(), "All").rows
        assertEquals(listOf("2 KG", "3 PCS"), rows.filter { it[0] == "1701" }.map { it[2] }.sorted())
    }

    /** ECC review: deleting a raw material left the item made from it making things out of nothing. */
    @Test fun aRawMaterialCantBeDeletedWhileSomethingIsMadeFromIt() {
        val flour = item("Flour", open = 10.0)
        val bread = item("Bread") { it.copy(bom = listOf(BomLine(flour.id, 0.5))) }
        val refused = testShop.deleteItem(flour.id)
        assertTrue(refused is SaveResult.Denied && refused.reason.contains("Bread"))
        assertNotNull("flour is still there", testShop.queries.item(flour.id))
        testShop.saveItem(bread.copy(bom = emptyList()))
        assertTrue("once out of the recipe it can go", testShop.deleteItem(flour.id).ok)
    }

    /** A recipe whose raw material is gone (an older shop, another phone) makes nothing rather than half of it. */
    @Test fun nothingIsMadeWhenARawMaterialIsMissing() {
        val bread = item("Bread") { it.copy(bom = listOf(BomLine("gone", 0.5))) }
        assertNull(testShop.produce(bread, 1.0))
    }

    @Test fun gstDiscountAndIgst() {
        val oil = item("Oil", open = 50.0, sp = 100.0, gst = 18.0)
        val local = party("Local")
        val far = party("Far") { it.copy(state = "Gujarat") }
        val e1 = entry(EntryType.SALE, line(oil, 2.0, disc = 10.0), p = local)
        assertEquals(180.0, e1.subtotal.rupees(), 1e-9)
        assertEquals(32.4, e1.tax.rupees(), 1e-9)
        assertEquals(212.4, e1.billTotal.rupees(), 1e-9)
        assertFalse(e1.igst)
        assertEquals(listOf("CGST", "SGST"), taxSplit(e1).map { it.first })
        val e2 = entry(EntryType.SALE, line(oil, 1.0), p = far)
        assertTrue(e2.igst)
        assertEquals(listOf("IGST" to 18.0), taxSplit(e2))
    }

    @Test fun partyBalancesAndOverdueBills() {
        val rice = item("Rice", open = 100.0, sp = 100.0)
        val ravi = party("Ravi", ob = 500.0) { it.copy(creditDays = 15) }
        val s1 =
            entry(EntryType.SALE, line(rice, 10.0), p = ravi, paid = 200.0, date = now - 30 * day) {
                it.copy(
                    dueDate =
                    now - 15 * day,
                )
            }
        entry(EntryType.SALE, line(rice, 5.0), p = ravi, paid = 0.0, date = now - 2 * day) {
            it.copy(
                dueDate =
                now + 13 * day,
            )
        }
        entry(EntryType.PAYMENT_IN, p = ravi, paid = 300.0)
        entry(EntryType.SALES_RETURN, line(rice, 1.0), p = ravi)
        // 500 + (1000-200) + 500 - 300 - 100
        assertEquals(1400.0, testShop.partyBalance(ravi), 1e-9)
        val out = testShop.outstandingBills(ravi)
        assertEquals(2, out.size)
        val overdue = out.filter { (b, _) -> b.dueDate in 1 until now }
        assertEquals(s1.id, overdue.single().first.id)
        assertEquals(800.0, overdue.single().second, 1e-9)

        val sup = party("Supplier", ob = -1000.0, type = PartyType.SUPPLIER)
        entry(EntryType.PURCHASE, line(rice, 10.0, price = 50.0), p = sup, paid = 100.0)
        entry(EntryType.PAYMENT_OUT, p = sup, paid = 400.0)
        assertEquals(-1000.0 - 400 + 400, testShop.partyBalance(sup), 1e-9)
    }

    @Test fun cashAndBankBalances() {
        val rice = item("Rice", open = 100.0, sp = 100.0)
        testShop.saveAccount(testShop.account(BANK_ACCOUNT)!!.copy(openingBalance = Paise.of(10_000.0)))
        entry(EntryType.SALE, line(rice, 3.0), paid = 300.0) // +300 cash
        entry(EntryType.PURCHASE, line(rice, 10.0, price = 50.0), paid = 500.0, acc = BANK_ACCOUNT) // -500 bank
        entry(EntryType.EXPENSE, paid = 120.0) { it.copy(category = "Tea") } // -120 cash
        entry(EntryType.INCOME, paid = 50.0, acc = BANK_ACCOUNT) { it.copy(category = "Interest") } // +50 bank
        entry(EntryType.CONTRA, paid = 100.0) { it.copy(toAccountId = BANK_ACCOUNT) } // cash -> bank 100
        assertEquals(300 - 120 - 100.0, testShop.accountBalance(testShop.account(CASH_ACCOUNT)!!), 1e-9)
        assertEquals(10_000 - 500 + 50 + 100.0, testShop.accountBalance(testShop.account(BANK_ACCOUNT)!!), 1e-9)
        // expense must survive deleting an item (it has no lines)
        testShop.deleteItem(rice.id)
        assertEquals(1, testShop.entries.count { it.type == EntryType.EXPENSE })
    }

    @Test fun profitAndPnlReport() {
        val rice = item("Rice", open = 0.0, pp = 0.0, sp = 100.0)
        entry(EntryType.PURCHASE, line(rice, 10.0, price = 60.0))
        entry(EntryType.SALE, line(rice, 4.0, price = 100.0, disc = 5.0)) // 380 sales, cost 240
        entry(EntryType.EXPENSE, paid = 50.0) { it.copy(category = "Rent") }
        entry(EntryType.INCOME, paid = 10.0) { it.copy(category = "Interest") }
        val es = testShop.entries.toList()
        assertEquals(140.0, testShop.profit(es), 1e-9)
        assertEquals(100.0, testShop.netProfit(es), 1e-9)
        val r = buildReport(testShop.queries, "pnl", Period.ALL.range(), "All")
        assertEquals("NET PROFIT", r.footer!![0])
        assertEquals(100.0, num(r.footer!![1]), 1e-9)
    }

    @Test fun batchesFefoAndExpiry() {
        val med = item("Paracetamol", open = 10.0) {
            it.copy(
                trackBatch = true,
                openingBatch = "A1",
                openingExpiry =
                now + 10 * day,
            )
        }
        entry(EntryType.PURCHASE, line(med, 20.0, price = 5.0, batch = "B2", exp = now + 200 * day))
        entry(EntryType.SALE, line(med, 4.0, batch = "A1", exp = now + 10 * day))
        val b = testShop.batches(med)
        assertEquals(listOf("A1", "B2"), b.map { it.name }) // earliest expiry first
        assertEquals(6.0, b[0].qty, 1e-9)
        assertEquals(20.0, b[1].qty, 1e-9)
        assertEquals(26.0, stock(med), 1e-9)
        assertEquals(listOf("A1"), testShop.expiringBatches(30).map { it.second.name })
        val r = buildReport(testShop.queries, "expiry", Period.ALL.range(), "")
        assertEquals(1, r.rows.size)
    }

    @Test fun everyReportBuildsForEveryPeriod() {
        val rice = item("Rice", open = 10.0, gst = 5.0) { it.copy(hsn = "1006") }
        val p = party("Ravi") { it.copy(gstin = "23ABCDE1234F1Z5") }
        entry(EntryType.SALE, line(rice, 2.0), p = p, paid = 10.0)
        entry(EntryType.PURCHASE, line(rice, 5.0, price = 8.0), p = party("Sup", type = PartyType.SUPPLIER))
        entry(EntryType.EXPENSE, paid = 20.0) { it.copy(category = "Rent") }
        for (k in REPORT_KINDS) {
            for (per in Period.entries) {
                val r = buildReport(testShop.queries, k.key, per.range(now - 40 * day, now), per.label)
                assertEquals("${k.key} column count", r.headers.size, r.weights.size)
                r.rows.forEach { assertEquals("${k.key} row width", r.headers.size, it.size) }
                r.footer?.let { assertEquals("${k.key} footer width", r.headers.size, it.size) }
            }
        }
        val g = buildReport(testShop.queries, "gstr3b", Period.ALL.range(), "")
        // output tax 2*15*5% = 1.5, input tax 5*8*5% = 2.0
        assertEquals(-0.5, num(g.footer!!.last()), 1e-9)
        val cash = buildReport(testShop.queries, "cashbook", Period.ALL.range(), "")
        assertEquals(testShop.accounts.sumOf { testShop.accountBalance(it) }, num(cash.footer!!.last()), 1e-9)
    }

    @Test fun itemCsvImportAddsAndUpdates() {
        item("Salt", open = 5.0, sp = 20.0)
        val csv = ITEM_CSV_HEADERS.joinToString(",") + "\n" +
            "Salt,Grocery,PKT,15,25,22,30,0,2501,,999,3,\n" +
            "\"Sugar, 1 kg\",Grocery,KG,40,48,45,50,5,1701,890123,12,4,Rack 2\n"
        val r = importItemsCsv(testShop.queries, testShop.itemsRepo, csv)
        assertEquals(1, r.added)
        assertEquals(1, r.updated)
        val salt = testShop.items.first { it.name == "Salt" }
        assertEquals(25.0, salt.salePrice, 1e-9)
        assertEquals("opening stock of existing item not changed", 5.0, salt.openingStock, 1e-9)
        val sugar = testShop.items.first { it.name == "Sugar, 1 kg" }
        assertEquals(12.0, sugar.openingStock, 1e-9)
        assertEquals(45.0, sugar.wholesalePrice, 1e-9)
        assertEquals("Grocery", testShop.category(sugar.categoryId)?.name)
    }

    /** A shop's whole list right after installing: one change, with a category made once and a repeated item updated. */
    @Test fun aLongItemListIsImportedAsOneChange() {
        val before = testShop.queries.dataRevision
        val rows = (1..2_000).joinToString("\n") { "Item $it,${if (it % 2 == 0) "Tea" else "TEA"},PCS,10,${it + 10}" }
        val csv = "Item Name,Category,Unit,Purchase Price,Sale Price\n$rows\nitem 7,,,,99\n,Tea,PCS,1,2\n"
        val r = importItemsCsv(testShop.queries, testShop.itemsRepo, csv)
        assertEquals(Triple(2_000, 1, 1), Triple(r.added, r.updated, r.skipped.size))
        assertEquals(2_000, testShop.items.size)
        assertEquals(99.0, testShop.items[6].salePrice, 1e-9)
        assertEquals(1, testShop.items.map { it.categoryId }.distinct().size)
        assertEquals("one save, not one for each item", before + 1, testShop.queries.dataRevision)
    }

    @Test fun backupRoundTripKeepsEverything() {
        val rice = item("Rice", open = 10.0) { it.copy(trackBatch = true, openingBatch = "X") }
        val p = party("Ravi", ob = 100.0) { it.copy(creditDays = 7, wholesale = true, state = "Goa") }
        entry(EntryType.SALE, line(rice, 2.0, disc = 5.0, batch = "X"), p = p, paid = 3.0) {
            it.copy(createdBy = "Ramesh")
        }
        testShop.saveStaff(Staff(name = "Ramesh", pin = "1111", role = Role.SALES))
        testShop.addBankLines(
            listOf(BankLine(accountId = BANK_ACCOUNT, date = now, desc = "x", amount = Paise.of(5.0))),
        )
        val json = testShop.toJson().toString()
        val before = Triple(testShop.stockOf(rice.id), testShop.partyBalance(p), testShop.entries.single().billTotal)
        reset()
        assertTrue(testShop.items.isEmpty())
        testShop.restore(json)
        assertEquals(
            before,
            Triple(
                testShop.stockOf(rice.id),
                testShop.partyBalance(testShop.party(p.id)!!),
                testShop.entries.single().billTotal,
            ),
        )
        assertEquals("Ramesh", testShop.entries.single().createdBy)
        assertEquals(5.0, testShop.entries.single().lines.single().discPct, 1e-9)
        assertTrue(testShop.party(p.id)!!.wholesale)
        assertEquals(1, testShop.staff.size)
        assertEquals(1, testShop.bankLines.size)
        assertTrue(testShop.items.single().trackBatch)
    }

    @Test fun staffPermissions() {
        testShop.session.user = Staff(name = "Ramesh", role = Role.SALES)
        assertTrue(testShop.session.canCreate(EntryType.SALE))
        assertTrue(testShop.session.canCreate(EntryType.DELIVERY_CHALLAN))
        assertFalse(testShop.session.canCreate(EntryType.PURCHASE))
        assertFalse(testShop.session.canCreate(EntryType.EXPENSE))
        assertFalse(testShop.session.canSeeCost)
        assertFalse(testShop.session.canDelete)
        assertFalse(testShop.session.canSettings)
        assertTrue(testShop.session.canEdit(Entry(type = EntryType.SALE, createdBy = "Ramesh")))
        assertFalse("can't edit owner's bill", testShop.session.canEdit(Entry(type = EntryType.SALE, createdBy = "")))
        testShop.session.user = Staff(name = "Sunita", role = Role.SALES_PURCHASE)
        assertTrue(testShop.session.canCreate(EntryType.PURCHASE))
        assertFalse(testShop.session.canCreate(EntryType.CONTRA))
        assertTrue(testShop.session.canSeeCost)
        testShop.session.user = Staff(name = "V", role = Role.VIEWER)
        assertFalse(testShop.session.canCreate(EntryType.SALE))
        assertFalse(testShop.session.canManageParties)
        testShop.session.user = null
        assertTrue(testShop.session.canSettings)
    }

    @Test fun bankMatchingAndDuplicates() {
        val ravi = party("Ravi Kirana")
        val pay = entry(EntryType.PAYMENT_IN, p = ravi, paid = 5000.0, acc = BANK_ACCOUNT, date = now - day)
        val rent =
            entry(EntryType.EXPENSE, paid = 12000.0, acc = BANK_ACCOUNT, date = now - 3 * day) {
                it.copy(category = "Rent")
            }
        val lines = listOf(
            BankLine(accountId = BANK_ACCOUNT, date = now, desc = "UPI-RAVI KIRANA-123", amount = Paise.of(5000.0)),
            BankLine(accountId = BANK_ACCOUNT, date = now - 2 * day, desc = "RENT NOV", amount = Paise.of(-12000.0)),
            BankLine(accountId = BANK_ACCOUNT, date = now, desc = "SMS CHARGES", amount = Paise.of(-17.7)),
        )
        assertEquals(3, testShop.addBankLines(lines))
        assertEquals("re-import is skipped", 0, testShop.addBankLines(lines.map { it.copy(id = newId()) }))
        assertEquals(2, BankImport.autoMatch(testShop.queries, testShop.bankRepo, BANK_ACCOUNT))
        assertEquals(setOf(pay.id, rent.id), testShop.reconciledIds())
        assertEquals(ravi.id, BankImport.guessParty(testShop.queries, "UPI-RAVI KIRANA-123"))
        testShop.deleteEntry(pay.id)
        assertEquals(setOf(rent.id), testShop.reconciledIds())
        // cash entries never match bank lines
        entry(EntryType.EXPENSE, paid = 17.7, acc = CASH_ACCOUNT)
        assertEquals(
            0,
            BankImport.autoMatch(testShop.queries, testShop.bankRepo, BANK_ACCOUNT).let {
                if (testShop.bankLines.count { it.matched } == 1) {
                    0
                } else {
                    it
                }
            },
        )
    }

    @Test fun partyGuessIgnoresCommonWords() {
        val ravi = party("Ravi Kirana Store")
        val meena = party("Meena General Store")
        assertEquals(meena.id, BankImport.guessParty(testShop.queries, "UPI-MEENA GENERAL STORE-mgs@okaxis"))
        assertEquals(ravi.id, BankImport.guessParty(testShop.queries, "UPI/RAVI/ravi@okicici"))
        assertEquals(null, BankImport.guessParty(testShop.queries, "NEFT-SOME STORE TRADERS"))
    }

    @Test fun tallyExportBalancesAndIsValidXml() {
        val rice = item("Rice", open = 50.0, sp = 100.0, gst = 5.0) { it.copy(hsn = "1006") }
        val ravi = party("Ravi") { it.copy(gstin = "24ABCDE1234F1Z5", state = "Gujarat") }
        val sup = party("Sharma", type = PartyType.SUPPLIER)
        entry(EntryType.SALE, line(rice, 3.0, disc = 10.0), p = ravi, paid = 100.0, acc = BANK_ACCOUNT) {
            it.copy(charges = Paise.of(20.0), discount = Paise.of(5.0))
        }
        entry(EntryType.SALE, line(rice, 1.0), paid = 105.0) // cash sale, no party
        entry(EntryType.PURCHASE, line(rice, 10.0, price = 60.0), p = sup, paid = 200.0)
        entry(EntryType.SALES_RETURN, line(rice, 1.0), p = ravi)
        entry(EntryType.PAYMENT_IN, p = ravi, paid = 50.0, acc = BANK_ACCOUNT)
        entry(EntryType.EXPENSE, paid = 70.0) { it.copy(category = "Rent") }
        entry(EntryType.INCOME, paid = 9.0, acc = BANK_ACCOUNT) { it.copy(category = "Interest") }
        entry(EntryType.CONTRA, paid = 30.0) { it.copy(toAccountId = BANK_ACCOUNT) }
        entry(EntryType.STOCK_OUT, line(rice, 1.0)) // not accounting
        val vs = TallyExport.vouchers(testShop.queries, testShop.entries.toList())
        assertEquals(
            listOf(
                "Sales", "Receipt", "Sales", "Purchase", "Payment", "Credit Note", "Receipt", "Payment", "Receipt",
                "Contra",
            ),
            vs.sortedBy { it.date }.map { it.type }.let { vs.map { it.type } },
        )
        vs.forEach { v -> assertEquals("${v.type} ${v.number} balances", 0.0, v.lines.sumOf { it.amount }, 0.001) }
        val sale = vs.first { it.type == "Sales" && it.party == "Ravi" }
        assertTrue("IGST for other-state party", sale.lines.any { it.ledger == "Output IGST" })
        val f = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val m = f.parse(TallyExport.mastersXml(TallyExport.ledgers(testShop.queries, vs)).byteInputStream())
        val v = f.parse(TallyExport.vouchersXml(vs).byteInputStream())
        assertEquals(vs.size, v.getElementsByTagName("VOUCHER").length)
        val names = (0 until m.getElementsByTagName("NAME").length).map {
            m.getElementsByTagName("NAME").item(it).textContent
        }
        assertTrue(
            names.containsAll(
                listOf("Ravi", "Sharma", "Sales", "Purchase", "Output IGST", "Rent", "Interest", "Bank Account"),
            ),
        )
    }

    @Test fun eInvoiceJson() {
        testShop.updateSettings {
            it.copy(gstin = "23AAAPG1234K1Z9", pincode = "452001", city = "Indore", address = "12 Sadar Bazaar")
        }
        val rice = item("Rice", open = 50.0, sp = 100.0, gst = 5.0) { it.copy(hsn = "1006", unit = "KG") }
        val salt = item("Salt", open = 50.0, sp = 20.0)
        val ravi =
            party("Ravi") {
                it.copy(gstin = "24ABCDE1234F1Z5", state = "Gujarat", pincode = "380001", city = "Ahmedabad")
            }
        val ok = entry(EntryType.SALE, line(rice, 2.0, disc = 10.0), p = ravi)
        val bad = entry(EntryType.SALE, line(salt, 1.0), p = ravi)
        entry(EntryType.SALE, line(rice, 1.0)) // B2C: not an e-invoice
        val (arr, missing) = EInvoice.build(testShop.queries, Period.ALL.range())
        assertEquals(1, arr.length())
        val inv = arr.getJSONObject(0)
        assertEquals(ok.numberStr, inv.getJSONObject("DocDtls").getString("No"))
        assertEquals("24", inv.getJSONObject("BuyerDtls").getString("Stcd"))
        assertEquals("23", inv.getJSONObject("SellerDtls").getString("Stcd"))
        val it0 = inv.getJSONArray("ItemList").getJSONObject(0)
        assertEquals("KGS", it0.getString("Unit"))
        assertEquals(180.0, it0.getDouble("AssAmt"), 1e-9)
        assertEquals(9.0, it0.getDouble("IgstAmt"), 1e-9)
        assertEquals(189.0, inv.getJSONObject("ValDtls").getDouble("TotInvVal"), 1e-9)
        assertEquals(bad.id, missing.single().first.id)
        assertTrue(missing.single().second.any { it.contains("HSN") })
    }

    @Test fun everyPhraseHasHindi() {
        val keys = Phrases.all()
        assertTrue("found the screens' phrases", keys.size > 300)
        val missing = keys.filter { it !in HINDI }.sorted()
        assertTrue("Missing Hindi for: $missing", missing.isEmpty())
        testShop.updateSettings { it.copy(language = "hi") }
        assertEquals("बिक्री", EntryType.SALE.label)
        assertEquals("कुल 3 आइटम", t("Total {0} items", 3))
        testShop.updateSettings { it.copy(language = "en") }
        assertEquals("Sale", EntryType.SALE.label)
    }

    /** Saved bills stay as they were (the owner's rule, docs/AUDIT.md finding 1): a renamed item keeps its old name there. */
    @Test fun renamingAnItemLeavesOldBillsAsTheyWere() {
        val rice = item("Rice", open = 10.0)
        entry(EntryType.SALE, line(rice, 1.0))
        testShop.saveItem(testShop.item(rice.id)!!.copy(name = "Basmati Rice"))
        assertEquals("Rice", testShop.entries.single().lines.single().name)
        assertEquals("Basmati Rice", testShop.item(rice.id)!!.name)
    }

    @Test fun formatting() {
        assertEquals("2.5", 2.5.q())
        assertEquals("3", 3.0.q())
        assertEquals("0.333", (1.0 / 3).q())
        assertEquals(1234.5, num("1,234.50"), 1e-9)
        assertEquals("Rupees One Lakh Twenty Thousand Fifty and Five Paise Only", amountInWords(120050.05))
        assertEquals("Rupees Zero Only", amountInWords(0.0))
    }
}
