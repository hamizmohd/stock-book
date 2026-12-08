package com.stockbook.app

import com.stockbook.app.data.Account
import com.stockbook.app.data.AccountType
import com.stockbook.app.data.BANK_ACCOUNT
import com.stockbook.app.data.CASH_ACCOUNT
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.Settings
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.TaxAtSource
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.sync.StaffLinkRules
import com.stockbook.app.util.Books
import com.stockbook.app.util.Period
import com.stockbook.app.util.REPORT_KINDS
import com.stockbook.app.util.TallyExport
import com.stockbook.app.util.buildReport
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** F6: TDS and TCS on sales and purchases: the bill, what the party owes, the books, the register and staff phones. */
class TaxAtSourceTest {
    private val shop = ShopState()
    private var rev = 0
    private val w = shop.writer().apply {
        stores += Store(id = "s1", name = "Main")
        settings = settings.copy(currentStoreId = "s1", taxAtSource = true)
        accounts += Account(id = CASH_ACCOUNT, name = "Cash in Hand", type = AccountType.CASH)
        accounts += Account(id = BANK_ACCOUNT, name = "Bank Account", type = AccountType.BANK)
        items += Item(id = "a", storeId = "s1", name = "Atta", unit = "KG", purchasePrice = 38.0, gst = 5.0)
        parties += Party(id = "sup", name = "Big Mills", type = PartyType.SUPPLIER, pan = "AAACB1234C")
        parties += Party(id = "nopan", name = "Small Mills", type = PartyType.SUPPLIER)
        parties += Party(id = "mart", name = "Mega Mart")
    }
    private val queries = ShopQueries(shop, revision = { rev })

    private fun date(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance().apply { set(year, month - 1, day, 12, 0, 0) }.timeInMillis

    /** A bill for [base] rupees of atta (5% GST), so its amount before GST is exactly [base]. */
    private fun bill(
        id: String,
        type: EntryType,
        party: String,
        base: Double,
        date: Long,
        tds: Double = 0.0,
        tcs: Double = 0.0,
    ) = Entry(
        id = id, type = type, storeId = "s1", partyId = party, date = date,
        lines = listOf(EntryLine("a", "Atta", base / 40.0, 40.0, 5.0, "KG")),
        tds = Paise.of(tds), tcs = Paise.of(tcs),
    )

    private fun add(vararg e: Entry) {
        w.entries += e.toList()
        rev++
    }

    @Test fun tcsIsPartOfTheBillAndTdsIsWhatThePartyNeedNotPay() {
        val sale = bill("s", EntryType.SALE, "mart", 10_000.0, date(2026, 5, 1), tds = 10.0, tcs = 210.0)
        assertEquals("10,000 + 500 GST + 210 TCS", Paise.of(10_710.0), sale.billTotal)
        assertEquals("the customer kept 10 back", Paise.of(10_700.0), sale.due)
        assertEquals(Paise.of(10_700.0), sale.partyDelta)

        val purchase = bill("p", EntryType.PURCHASE, "sup", 10_000.0, date(2026, 5, 1), tds = 10.0)
        assertEquals(Paise.of(10_500.0), purchase.billTotal)
        assertEquals("the shop keeps 10 back from the supplier", Paise.of(-10_490.0), purchase.partyDelta)

        // Only sales and purchases carry them, whatever a file says.
        val sr = bill("r", EntryType.SALES_RETURN, "mart", 100.0, date(2026, 5, 2), tds = 5.0, tcs = 5.0)
        assertEquals(Paise.of(105.0), sr.billTotal)
        assertEquals(Paise.ZERO, sr.tdsAmount)
    }

    @Test fun savedAndReadBackOnlyWhenSet() {
        val plain = bill("x", EntryType.SALE, "mart", 100.0, date(2026, 5, 1))
        assertFalse("older files stay as they were", plain.toJson().has("tds") || plain.toJson().has("tcs"))
        val taxed = bill("y", EntryType.PURCHASE, "sup", 100.0, date(2026, 5, 1), tds = 0.1, tcs = 2.1)
        val back = Entry.from(JSONObject(taxed.toJson().toString()))
        assertEquals(Paise.of(0.1), back.tds)
        assertEquals(Paise.of(2.1), back.tcs)
        assertEquals(Paise.ZERO, Entry.from(JSONObject(taxed.toJson().put("tds", -5).toString())).tds)
        val s = Settings.from(Settings(taxAtSource = true).toJson())
        assertTrue(s.taxAtSource)
        assertFalse(Settings().toJson().has("taxAtSource"))
    }

    private fun tdsOn(bill: Entry, supplier: String?) =
        TaxAtSource.purchaseTds(bill, supplier?.let { queries.party(it) }, queries.entries)

    @Test fun purchaseTdsOnlyOnTheYearsPurchasesBeyondFiftyLakh() {
        // Last tax year's purchases don't count; this year's do.
        add(
            bill("old", EntryType.PURCHASE, "sup", 4_000_000.0, date(2026, 3, 20)),
            bill("p1", EntryType.PURCHASE, "sup", 4_990_000.0, date(2026, 4, 10)),
        )
        val small = bill("p2", EntryType.PURCHASE, "sup", 5_000.0, date(2026, 6, 1))
        assertEquals("still under ₹50 lakh", Paise.ZERO, tdsOn(small, "sup"))
        val crossing = bill("p3", EntryType.PURCHASE, "sup", 200_000.0, date(2026, 6, 1))
        assertEquals("0.1% of the 1.9 lakh beyond", Paise.of(190.0), tdsOn(crossing, "sup"))
        add(crossing)
        val after = bill("p4", EntryType.PURCHASE, "sup", 30_000.0, date(2026, 7, 1))
        assertEquals("all of it once beyond", Paise.of(30.0), tdsOn(after, "sup"))
        val noPan = bill("n1", EntryType.PURCHASE, "nopan", 5_100_000.0, date(2026, 6, 1))
        assertEquals("5% without PAN", Paise.of(5_000.0), tdsOn(noPan, "nopan"))
        assertEquals(Paise.ZERO, tdsOn(after, null))
    }

    @Test fun theBooksBalanceAndShowWhatIsOwedToAndByTheGovernment() {
        add(
            bill("s1", EntryType.SALE, "mart", 10_000.0, date(2026, 5, 1), tds = 10.0, tcs = 210.0),
            bill("p1", EntryType.PURCHASE, "sup", 20_000.0, date(2026, 5, 2), tds = 20.0, tcs = 420.0),
        )
        val tb = Books.trialBalance(queries)
        assertEquals("the books balance", 0.0, tb.sumOf { it.amount }, 0.005)
        fun bal(ledger: String) = tb.single { it.ledger == ledger }
        assertEquals(10.0, bal(TallyExport.TDS_RECEIVABLE).amount, 0.005)
        assertEquals(-20.0, bal(TallyExport.TDS_PAYABLE).amount, 0.005)
        assertEquals(-210.0, bal(TallyExport.TCS_PAYABLE).amount, 0.005)
        assertEquals(420.0, bal(TallyExport.TCS_RECEIVABLE).amount, 0.005)
        TallyExport.AT_SOURCE_LEDGERS.forEach { assertEquals("Duties & Taxes", bal(it).group) }
        assertEquals("customer owes the bill less the TDS", 10_700.0, bal("Mega Mart").amount, 0.005)
        assertEquals("the shop owes the supplier the bill less the TDS", -21_400.0, bal("Big Mills").amount, 0.005)
        assertEquals(10_700.0, queries.partyBalance(queries.party("mart")!!), 0.005)
        assertEquals(-21_400.0, queries.partyBalance(queries.party("sup")!!), 0.005)
        assertTrue(
            TallyExport.ledgers(queries, TallyExport.vouchers(queries, queries.entries))
                .filter { it.name in TallyExport.AT_SOURCE_LEDGERS }.all { it.parent == "Duties & Taxes" },
        )
    }

    @Test fun theRegisterListsEachTaxWithThePanAndTheTotals() {
        add(
            bill("s1", EntryType.SALE, "mart", 10_000.0, date(2026, 5, 1), tds = 10.0, tcs = 210.0),
            bill("p1", EntryType.PURCHASE, "sup", 20_000.0, date(2026, 5, 2), tds = 20.0),
            bill("p2", EntryType.PURCHASE, "sup", 500.0, date(2026, 5, 3)),
        )
        val r = buildReport(queries, "tdstcs", Period.ALL.range(), "")
        val kinds = r.rows.dropLast(2).map { it[4] to it.last() }
        assertEquals(
            listOf("TDS by customer" to "10.00", "TCS collected" to "210.00", "TDS kept back" to "20.00"),
            kinds,
        )
        assertEquals("AAACB1234C", r.rows[2][3])
        assertEquals("TDS is on the amount before GST", "20,000.00", r.rows[2][5])
        assertEquals(listOf("230.00", "10.00"), r.rows.takeLast(2).map { it.last() })

        val kind = REPORT_KINDS.single { it.key == "tdstcs" }
        assertTrue(kind.shownFor(queries))
        w.settings = w.settings.copy(taxAtSource = false)
        rev++
        assertTrue("still shown while bills have them", kind.shownFor(queries))
        w.entries.clear()
        rev++
        assertFalse("hidden from shops that don't use it", kind.shownFor(queries))
    }

    @Test fun staffPhonesFollowTheOwnersSwitch() {
        val sent = StaffLinkRules.shopSettings(Settings(taxAtSource = true))
        assertTrue(StaffLinkRules.withShopSettings(Settings(), sent).taxAtSource)
    }
}
