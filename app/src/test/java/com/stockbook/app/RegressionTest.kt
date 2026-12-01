package com.stockbook.app

import android.os.Looper
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import com.stockbook.app.util.SyncService
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.atomic.AtomicReference

/**
 * One test per bug found in the code review: each fails on the old code and passes on the fix.
 * Bank lines left ticked against deleted bills, half-restored transfers, challans deducted twice after a restore,
 * "Deposit" read as a debit, a receipt that crashed on long names, amount-in-words for a negative total,
 * and bills lost when saved while two phones were syncing.
 */
@RunWith(RobolectricTestRunner::class)
class RegressionTest {
    /** Sync for the shared test shop, as the app container makes it. */
    private val sync = SyncService(testShop)

    @Before fun reset() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings { Settings(businessName = "Test Shop", currentStoreId = testShop.storeId) }
        testShop.session.user = null
    }

    @After fun stop() = sync.stopServer()

    private fun item(name: String, open: Double = 100.0, store: String = testShop.storeId) =
        Item(storeId = store, name = name, openingStock = open, purchasePrice = 10.0, salePrice = 15.0).also {
            testShop.saveItem(it)
        }

    private fun line(i: Item, q: Double) = EntryLine(i.id, i.name, q, i.salePrice, 0.0, i.unit)

    private fun save(e: Entry): Entry {
        testShop.saveEntry(e)
        return testShop.entry(e.id)!!
    }

    // ---------- bank reconciliation ----------

    @Test fun deletingAPartyUnticksItsBankLines() {
        val ravi = Party(name = "Ravi").also { testShop.saveParty(it) }
        val pay =
            save(
                Entry(
                    type = EntryType.PAYMENT_IN,
                    storeId = testShop.storeId,
                    partyId = ravi.id,
                    paid = Paise.of(500.0),
                    accountId = BANK_ACCOUNT,
                ),
            )
        testShop.addBankLines(
            listOf(BankLine(accountId = BANK_ACCOUNT, date = pay.date, desc = "UPI RAVI", amount = Paise.of(500.0))),
        )
        val bl = testShop.bankLines.single()
        testShop.matchBankLine(bl.id, pay.id)
        assertTrue(testShop.bankLines.single().matched)

        testShop.deleteParty(ravi.id)

        assertNull("the payment went with the party", testShop.entry(pay.id))
        assertFalse(
            "a statement line must not stay matched to a bill that is gone",
            testShop.bankLines.single().matched,
        )
        assertTrue(testShop.reconciledIds().isEmpty())
    }

    @Test fun deletingABillOrStoreUnticksBankLines() {
        val other = Store(name = "Godown").also { testShop.saveStore(it) }
        val rice = item("Rice")
        val sugar = item("Sugar", store = other.id)
        val s1 =
            save(
                Entry(
                    type = EntryType.SALE,
                    storeId = testShop.storeId,
                    lines = listOf(line(rice, 2.0)),
                    paid = Paise.of(30.0),
                    accountId = BANK_ACCOUNT,
                ),
            )
        val s2 =
            save(
                Entry(
                    type = EntryType.SALE,
                    storeId = other.id,
                    lines = listOf(line(sugar, 2.0)),
                    paid = Paise.of(30.0),
                    accountId = BANK_ACCOUNT,
                ),
            )
        testShop.addBankLines(
            listOf(
                BankLine(accountId = BANK_ACCOUNT, date = s1.date, desc = "one", amount = Paise.of(30.0), ref = "1"),
                BankLine(accountId = BANK_ACCOUNT, date = s2.date, desc = "two", amount = Paise.of(30.0), ref = "2"),
            ),
        )
        testShop.matchBankLine(testShop.bankLines[0].id, s1.id)
        testShop.matchBankLine(testShop.bankLines[1].id, s2.id)

        assertFalse("an item on a bill stays (saved bills don't change)", testShop.deleteItem(rice.id).ok)
        testShop.deleteEntry(s1.id) // its bill is deleted
        testShop.deleteStore(other.id) // its bills go with it

        assertTrue(testShop.bankLines.none { it.matched })
    }

    @Test fun depositInATypeColumnIsMoneyIn() {
        assertEquals(1, BankImport.drCr("Deposit"))
        assertEquals(1, BankImport.drCr("CR"))
        assertEquals(1, BankImport.drCr("Credit"))
        assertEquals(-1, BankImport.drCr("Withdrawal"))
        assertEquals(-1, BankImport.drCr("DR"))
        assertEquals(-1, BankImport.drCr("Debit"))
        assertEquals(0, BankImport.drCr(""))
        val csv = """
            Date,Description,Amount,Type,Balance
            03/11/2026,CASH DEPOSIT BRANCH,5000.00,Deposit,30000.00
            05/11/2026,ATM CASH,2000.00,Withdrawal,28000.00
        """.trimIndent()
        val p = BankImport.parse(csv)!!
        val (lines, skipped) = BankImport.toLines(p, BankImport.guess(p.headers), BANK_ACCOUNT)
        assertEquals(0, skipped)
        assertEquals(listOf(5000.0, -2000.0), lines.map { it.amount.rupees() })
    }

    @Test fun amountWithTrailingMinus() {
        assertEquals(-300.0, BankImport.parseAmount("300.00-")!!, 1e-9)
        assertEquals(-300.0, BankImport.parseAmount("-300")!!, 1e-9)
        assertEquals(1250.5, BankImport.parseAmount("Rs. 1,250.50")!!, 1e-9)
        assertEquals(1250.0, BankImport.parseAmount("Rs. 1250")!!, 1e-9)
        assertEquals(-1250.0, BankImport.parseAmount("INR 1,250.00 Dr")!!, 1e-9)
        assertEquals(0.5, BankImport.parseAmount(".50")!!, 1e-9)
        assertNull(BankImport.parseAmount("N.A."))
        assertEquals(-500.0, BankImport.parseAmount("(500.00)")!!, 1e-9)
        assertNull(BankImport.parseAmount("-"))
    }

    // ---------- recycle bin ----------

    @Test fun restoringATransferBringsBackBothStores() {
        val godown = Store(name = "Godown").also { testShop.saveStore(it) }
        val rice = item("Rice")
        testShop.saveTransfer(
            Entry(
                type = EntryType.TRANSFER_OUT,
                storeId = testShop.storeId,
                otherStoreId = godown.id,
                lines = listOf(line(rice, 10.0)),
            ),
        )
        val out = testShop.entries.single { it.type == EntryType.TRANSFER_OUT }
        val riceThere = testShop.items.single { it.storeId == godown.id }
        assertEquals(90.0, testShop.stockOf(rice.id), 1e-9)
        assertEquals(10.0, testShop.stockOf(riceThere.id), 1e-9)

        testShop.deleteEntry(out.id)
        assertEquals(100.0, testShop.stockOf(rice.id), 1e-9)
        assertEquals(0.0, testShop.stockOf(riceThere.id), 1e-9)
        assertEquals(2, testShop.recycleBin().size)

        assertTrue(testShop.restoreDeleted(testShop.recycleBin().first()))

        assertEquals("goods left this store", 90.0, testShop.stockOf(rice.id), 1e-9)
        assertEquals("…and arrived in the other one", 10.0, testShop.stockOf(riceThere.id), 1e-9)
        assertTrue("both halves are back, nothing is left in the bin", testShop.recycleBin().isEmpty())
        val a = testShop.entries.single { it.type == EntryType.TRANSFER_OUT }
        val b = testShop.entries.single {
            it.type ==
                EntryType.TRANSFER_IN
        }
        assertEquals(b.id, a.linkId)
        assertEquals(a.id, b.linkId)
    }

    @Test fun restoringASaleMadeFromAChallanDoesNotDeductStockTwice() {
        val rice = item("Rice")
        val ravi = Party(name = "Ravi").also { testShop.saveParty(it) }
        val challan =
            save(
                Entry(
                    type = EntryType.DELIVERY_CHALLAN,
                    storeId = testShop.storeId,
                    partyId = ravi.id,
                    lines = listOf(line(rice, 5.0)),
                ),
            )
        val bill =
            save(
                Entry(
                    type = EntryType.SALE,
                    storeId = testShop.storeId,
                    partyId = ravi.id,
                    lines = listOf(line(rice, 5.0)),
                    linkId = challan.id,
                ),
            )
        assertEquals(EntryType.CHALLAN_BILLED, testShop.entry(challan.id)!!.type)
        assertEquals(95.0, testShop.stockOf(rice.id), 1e-9)

        testShop.deleteEntry(bill.id)
        assertEquals(EntryType.DELIVERY_CHALLAN, testShop.entry(challan.id)!!.type)
        assertEquals(95.0, testShop.stockOf(rice.id), 1e-9)

        assertTrue(testShop.restoreDeleted(testShop.recycleBin().single()))

        assertEquals(EntryType.CHALLAN_BILLED, testShop.entry(challan.id)!!.type)
        assertEquals("5 went out once, not twice", 95.0, testShop.stockOf(rice.id), 1e-9)
    }

    @Test fun restoredBillOfADeletedBankAccountGoesToCash() {
        val hdfc = Account(name = "HDFC", type = AccountType.BANK).also { testShop.saveAccount(it) }
        val exp =
            save(
                Entry(
                    type = EntryType.EXPENSE,
                    storeId = testShop.storeId,
                    paid = Paise.of(200.0),
                    category = "Rent",
                    accountId = hdfc.id,
                ),
            )
        testShop.deleteEntry(exp.id)
        testShop.deleteAccount(hdfc.id)
        val cashBefore = testShop.accountBalance(testShop.account(CASH_ACCOUNT)!!)

        assertTrue(testShop.restoreDeleted(testShop.recycleBin().single()))

        assertEquals(CASH_ACCOUNT, testShop.entry(exp.id)!!.accountId)
        assertEquals(
            "the money is counted somewhere",
            cashBefore - 200.0,
            testShop.accountBalance(testShop.account(CASH_ACCOUNT)!!),
            1e-9,
        )
    }

    @Test fun transferToAMissingStoreOrOfAMissingItemIsRefusedCleanly() {
        val godown = Store(name = "Godown").also { testShop.saveStore(it) }
        val rice = item("Rice")
        val ghost = EntryLine("no-such-item", "Ghost", 1.0, 1.0, 0.0, "PCS")
        testShop.saveTransfer(
            Entry(
                type = EntryType.TRANSFER_OUT,
                storeId = testShop.storeId,
                otherStoreId = "no-such-store",
                lines = listOf(line(rice, 1.0)),
            ),
        )
        testShop.saveTransfer(
            Entry(
                type = EntryType.TRANSFER_OUT,
                storeId = testShop.storeId,
                otherStoreId = godown.id,
                lines = listOf(ghost),
            ),
        )
        assertTrue(testShop.entries.isEmpty())
        testShop.saveTransfer(
            Entry(
                type = EntryType.TRANSFER_OUT,
                storeId = testShop.storeId,
                otherStoreId = godown.id,
                lines = listOf(line(rice, 3.0), ghost),
            ),
        )
        assertEquals(listOf(1, 1), testShop.entries.map { it.lines.size })
        assertEquals(97.0, testShop.stockOf(rice.id), 1e-9)
    }

    // ---------- printing / PDF ----------

    @Test fun receiptWithVeryLongNamesPrints() {
        val long = "State Bank of India Current Account Sadar Bazaar Branch Indore"
        val acc = Account(name = long, type = AccountType.BANK).also { testShop.saveAccount(it) }
        val exp =
            save(
                Entry(
                    type = EntryType.EXPENSE,
                    storeId = testShop.storeId,
                    paid = Paise.of(1234.5),
                    category = "$long $long",
                    accountId = acc.id,
                ),
            )
        val contra =
            save(
                Entry(
                    type = EntryType.CONTRA,
                    storeId = testShop.storeId,
                    paid = Paise.of(99.0),
                    accountId = acc.id,
                    toAccountId = CASH_ACCOUNT,
                ),
            )
        for (chars in listOf(24, 32, 48)) {
            testShop.updateSettings { it.copy(printerChars = chars) }
            listOf(exp, contra).forEach { e ->
                val text = String(ThermalPrinter.receipt(testShop.queries, e), Charsets.US_ASCII)
                assertTrue(text.contains("1234.50") || text.contains("99.00"))
                // The two-column lines (label left, value right) fit the paper however long the names are.
                val rows = text.split('\n').filter { it.contains("State Bank") }
                assertTrue(rows.isNotEmpty())
                rows.forEach { l -> assertTrue("too wide for $chars: $l", l.count { it.code in 32..126 } <= chars + 4) }
            }
        }
        assertTrue(ThermalPrinter.test(testShop.queries).isNotEmpty())
    }

    @Test fun amountInWordsNeverCrashes() {
        assertEquals("Rupees One Lakh Twenty Thousand and Fifty Paise Only", amountInWords(120000.50))
        assertEquals("Rupees Zero Only", amountInWords(0.0))
        assertEquals("Minus Rupees Five Only", amountInWords(-5.0))
        assertEquals("Rupees Zero Only", amountInWords(Double.NaN))
    }

    // ---------- reports ----------

    @Test fun itemProfitReportAgreesWithDashboardProfitWhenReturnsHaveDiscounts() {
        val rice = item("Rice")
        save(
            Entry(
                type = EntryType.SALE,
                storeId = testShop.storeId,
                lines = listOf(line(rice, 10.0)),
                discount = Paise.of(20.0),
                paid = Paise.of(130.0),
            ),
        )
        save(
            Entry(
                type = EntryType.SALES_RETURN,
                storeId = testShop.storeId,
                lines = listOf(line(rice, 4.0)),
                discount = Paise.of(8.0),
                paid = Paise.of(52.0),
            ),
        )
        val r = buildReport(testShop.queries, "profit", Period.ALL.range(), "")
        val reportProfit = num(r.footer!!.last())
        assertEquals(testShop.profit(testShop.entries), reportProfit, 0.005)
    }

    // ---------- sync ----------

    private fun <T> background(f: () -> T): Result<T> {
        val r = AtomicReference<Result<T>>()
        val th = Thread { r.set(runCatching(f)) }.apply { start() }
        val until = System.currentTimeMillis() + 30_000
        while (th.isAlive && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        return r.get() ?: error("timed out")
    }

    @Test fun aBillSavedWhileSyncingIsSentInTheNextRound() {
        // What Sync.syncWith does, step by step, with a bill saved in the middle (the user keeps working while it runs).
        // Change stamps are only kept once the data file is open, as on a phone.
        testShop.reopen(java.nio.file.Files.createTempDirectory("sb-sync").toFile())
        val rice = item("Rice")
        testShop.updateSettings { it.copy(lastSync = testShop.clock()) }
        val packed = testShop.changesSince(testShop.settings.lastSync) // 1. pack what changed
        val myNow = packed.getLong("now")
        val during =
            // 2. user saves a bill
            save(
                Entry(
                    type = EntryType.SALE,
                    storeId = testShop.storeId,
                    lines = listOf(line(rice, 1.0)),
                    paid = Paise.of(15.0),
                ),
            )
        testShop.applyChanges(testShop.noChanges()) // 3. the reply is merged
        testShop.updateSettings { it.copy(lastSync = myNow) } // 4. the mark must be "what was packed", not "now"
        val next = testShop.changesSince(testShop.settings.lastSync).getJSONArray("puts")
        val ids = (0 until next.length()).map { next.getJSONObject(it).getJSONObject("v").optString("id") }
        assertTrue("the bill saved during the sync goes out next time", during.id in ids)
    }

    // ---------- duplicate bill numbers ----------

    private fun puts(vararg e: Entry) = JSONObject().put("now", testShop.clock())
        .put(
            "puts",
            JSONArray().apply {
                e.forEach { put(JSONObject().put("t", "entries").put("at", testShop.clock()).put("v", it.toJson())) }
            },
        )
        .put("dels", JSONArray())

    @Test fun twoPhonesUsingTheSameBillNumberEndUpWithDifferentNumbers() {
        testShop.reopen(java.nio.file.Files.createTempDirectory("sb-dup").toFile())
        val rice = item("Rice")
        val t0 = System.currentTimeMillis()
        val mine =
            save(
                Entry(
                    type = EntryType.SALE,
                    storeId = testShop.storeId,
                    lines = listOf(line(rice, 1.0)),
                    paid = Paise.of(15.0),
                    createdAt = t0,
                ),
            )
        save(Entry(type = EntryType.EXPENSE, storeId = testShop.storeId, paid = Paise.of(10.0), category = "Tea"))
        assertEquals("S-1", mine.numberStr)
        // The other phone, not yet synced, made its own S-1 a minute later and then an S-2.
        val theirs =
            Entry(
                type = EntryType.SALE,
                number = 1,
                storeId = testShop.storeId,
                lines = listOf(line(rice, 2.0)),
                paid = Paise.of(30.0),
                createdAt =
                t0 + 60_000,
            )
        val theirs2 =
            Entry(
                type = EntryType.SALE,
                number = 2,
                storeId = testShop.storeId,
                lines = listOf(line(rice, 3.0)),
                paid = Paise.of(45.0),
                createdAt =
                t0 + 120_000,
            )

        testShop.applyChanges(puts(theirs, theirs2))

        val sales = testShop.entries.filter { it.type == EntryType.SALE }
        assertEquals("every bill number is used once", sales.size, sales.map { it.number }.toSet().size)
        assertEquals("the bill made first keeps its number", 1, testShop.entry(mine.id)!!.number)
        assertEquals(2, testShop.entry(theirs2.id)!!.number)
        assertEquals("the later bill takes the next free number", 3, testShop.entry(theirs.id)!!.number)
        assertEquals("EXP-1", testShop.entries.single { it.type == EntryType.EXPENSE }.numberStr)
        assertTrue(testShop.audits.any { it.summary.contains("S-1 is now S-3") })
        assertEquals("stock counts all three bills", 94.0, testShop.stockOf(rice.id), 1e-9)

        // The renumbered bill goes to the other phone as an edit, and merging the same data again changes nothing.
        val out = testShop.changesSince(1).getJSONArray("puts")
        assertTrue(
            (0 until out.length()).any {
                out.getJSONObject(it).getJSONObject("v").let { v ->
                    v.optString("id") ==
                        theirs.id &&
                        v.optInt("number") == 3
                }
            },
        )
        testShop.applyChanges(puts(theirs2))
        assertEquals(3, testShop.entry(theirs.id)!!.number)
    }

    @Test fun whicheverPhoneMergesPicksTheSameBillToRenumber() {
        val rice = item("Rice")
        val early =
            Entry(
                type = EntryType.SALE,
                number = 5,
                storeId = testShop.storeId,
                lines = listOf(line(rice, 1.0)),
                createdAt = 1_000,
            )
        val late =
            Entry(
                type = EntryType.SALE,
                number = 5,
                storeId = testShop.storeId,
                lines = listOf(line(rice, 1.0)),
                createdAt = 2_000,
            )
        for (order in listOf(listOf(early, late), listOf(late, early))) {
            reset()
            testShop.saveItem(rice)
            testShop.applyChanges(puts(order[0]))
            testShop.applyChanges(puts(order[1]))
            assertEquals(5, testShop.entry(early.id)!!.number)
            assertEquals(6, testShop.entry(late.id)!!.number)
        }
    }

    // ---------- storage full ----------

    @Test fun aFailedSaveIsReportedAndNothingIsLostOnceStorageWorksAgain() {
        val d = java.nio.file.Files.createTempDirectory("sb-full").toFile()
        testShop.reopen(d)
        val rice = item("Rice")
        testShop.flush()
        assertNull(testShop.saveError)

        // Storage stops accepting writes: the journal can't be appended to (a folder stands where the file should be).
        val log = java.io.File(d, "stockbook.log")
        testShop.flush()
        log.delete()
        assertTrue(log.mkdir())
        val lost =
            save(
                Entry(
                    type = EntryType.SALE,
                    storeId = testShop.storeId,
                    lines = listOf(line(rice, 4.0)),
                    paid = Paise.of(60.0),
                ),
            )
        testShop.flush()
        assertNotNull("the owner must be told that saving failed", testShop.saveError)
        val failures = testShop.saveFailures
        assertTrue(failures > 0)
        testShop.retrySave()
        testShop.flush()
        assertNotNull("still failing while storage is broken", testShop.saveError)
        assertTrue(testShop.saveFailures > failures)

        // Space is freed: the next save writes everything, including the bill made while saving was failing.
        assertTrue(log.delete())
        testShop.retrySave()
        testShop.flush()
        assertNull(testShop.saveError)
        testShop.reopen(d)
        assertNotNull("the bill made during the failure is on disk", testShop.entry(lost.id))
        assertEquals(96.0, testShop.stockOf(testShop.items.single().id), 1e-9)
    }

    // ---------- encrypted sync ----------

    @Test fun nothingReadableTravelsOverTheWifi() {
        val secret = "Zebra Crossing Traders"
        Party(name = secret, phone = "9876543210").also { testShop.saveParty(it) }
        item("Saffron Special")
        testShop.updateSettings { it.copy(syncCode = "WXYZA35792", syncPeer = "", lastSync = 1, peerClock = 0) }
        sync.startServer()
        val until = System.currentTimeMillis() + 5_000
        while (!sync.serverRunning && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue("server started", sync.serverRunning)

        // A listener in the middle that passes every byte on and keeps a copy, like someone sniffing the shop Wi-Fi.
        val seen = java.io.ByteArrayOutputStream()
        val tap = java.net.ServerSocket(0)
        val relay = Thread {
            runCatching {
                tap.accept().use { a ->
                    java.net.Socket("127.0.0.1", Sync.PORT).use { b ->
                        fun pump(from: java.io.InputStream, to: java.io.OutputStream) = Thread {
                            runCatching {
                                val buf = ByteArray(8192)
                                while (true) {
                                    val n = from.read(buf)
                                    if (n < 0) {
                                        break
                                    }
                                    synchronized(seen) { seen.write(buf, 0, n) }
                                    to.write(buf, 0, n)
                                    to.flush()
                                }
                            }
                            runCatching { to.close() }
                        }.apply { start() }
                        val t1 = pump(a.getInputStream(), b.getOutputStream())
                        val t2 = pump(b.getInputStream(), a.getOutputStream())
                        t1.join(20_000)
                        t2.join(20_000)
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val r = background { runBlocking { sync.syncVia("127.0.0.1", tap.localPort, "WXYZA35792") } }
        assertTrue("sync through the listener failed: ${r.exceptionOrNull()}", r.isSuccess)
        relay.join(5_000)
        tap.close()

        val wire = synchronized(seen) { seen.toByteArray() }
        assertTrue("data did travel", wire.size > 300)
        val asText = String(wire, Charsets.ISO_8859_1)
        for (s in listOf(secret, "Saffron", "9876543210", "WXYZA35792", "\"puts\"", "openingStock")) {
            assertFalse("'$s' was readable on the Wi-Fi", asText.contains(s))
        }
        // Not merely gzip-packed either: no gzip stream starts anywhere in what was sent.
        assertFalse(
            (0 until wire.size - 2).any {
                wire[it] == 0x1f.toByte() && wire[it + 1] == 0x8b.toByte() &&
                    wire[it + 2] == 8.toByte()
            } &&
                runCatching { java.util.zip.GZIPInputStream(wire.inputStream()).readBytes() }.isSuccess,
        )
    }

    @Test fun aChangedMessageIsRejected() {
        item("Rice")
        testShop.updateSettings { it.copy(syncCode = "KLMNP22334", syncPeer = "", lastSync = 1, peerClock = 0) }
        sync.startServer()
        val until = System.currentTimeMillis() + 5_000
        while (!sync.serverRunning && System.currentTimeMillis() < until) Thread.sleep(20)
        // Someone in the middle flips one bit of everything after the two hello messages.
        val tap = java.net.ServerSocket(0)
        Thread {
            runCatching {
                tap.accept().use { a ->
                    java.net.Socket("127.0.0.1", Sync.PORT).use { b ->
                        fun pump(from: java.io.InputStream, to: java.io.OutputStream, corruptAfter: Int) = Thread {
                            runCatching {
                                var total = 0
                                val buf = ByteArray(8192)
                                while (true) {
                                    val n = from.read(buf)
                                    if (n < 0) {
                                        break
                                    }
                                    for (i in 0 until n) {
                                        if (total + i == corruptAfter) {
                                            buf[i] = (buf[i].toInt() xor 1).toByte()
                                        }
                                    }
                                    total += n
                                    to.write(buf, 0, n)
                                    to.flush()
                                }
                            }
                            runCatching { to.close() }
                        }.apply { start() }
                        val t1 = pump(a.getInputStream(), b.getOutputStream(), 400)
                        val t2 = pump(b.getInputStream(), a.getOutputStream(), Int.MAX_VALUE)
                        t1.join(20_000)
                        t2.join(20_000)
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        val before = testShop.entries.size
        val r = background { runBlocking { sync.syncVia("127.0.0.1", tap.localPort, "KLMNP22334") } }
        tap.close()
        assertTrue("a tampered sync must fail, not be merged", r.isFailure)
        assertEquals(before, testShop.entries.size)
    }

    @Test fun syncMarksOnlyWhatItSent() {
        item("Rice")
        testShop.updateSettings { it.copy(syncCode = "RSTUV24682", syncPeer = "", lastSync = 1, peerClock = 0) }
        sync.startServer()
        val until = System.currentTimeMillis() + 5_000
        while (!sync.serverRunning && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue("server started", sync.serverRunning)
        val r = background { runBlocking { sync.syncWith("127.0.0.1", "RSTUV24682") } }
        assertTrue("sync failed: ${r.exceptionOrNull()}", r.isSuccess)
        // Both ends share one clock in this test. The main phone answered after the changes were packed, so a mark
        // later than its answer would skip anything saved in between.
        assertTrue(
            "lastSync ${testShop.settings.lastSync} must not be later than the reply ${testShop.settings.peerClock}",
            testShop.settings.lastSync < testShop.settings.peerClock,
        )
    }
}
