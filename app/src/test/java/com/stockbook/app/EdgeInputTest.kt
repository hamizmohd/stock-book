package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.util.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import javax.xml.parsers.DocumentBuilderFactory

/** Nasty inputs a real shop will produce: odd numbers, pasted text, formulas, reversed dates, broken files. */
class EdgeInputTest {
    @Before fun reset() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings {
            Settings(state = "Madhya Pradesh", businessName = "Edge Shop", currentStoreId = testShop.storeId)
        }
    }

    @Test fun typedNumbers() {
        assertEquals(100000.0, num("1,00,000"), 0.0)
        assertEquals(12.5, num(" 12.5 "), 0.0)
        assertEquals(0.0, num("abc"), 0.0)
        assertEquals(0.0, num("NaN"), 0.0)
        assertEquals(0.0, num("Infinity"), 0.0)
        assertEquals(0.0, num("-Infinity"), 0.0)
        assertEquals(0.0, num("1e400"), 0.0)
        assertEquals(1e12, num("99999999999999"), 0.0) // capped at 1 lakh crore
        assertEquals(99.0, num("९९"), 0.0) // Devanagari digits
        assertEquals(42.5, num("૪૨.૫"), 0.0) // Gujarati
        assertEquals(7.0, num("௭"), 0.0) // Tamil
        assertEquals(0.0, num(""), 0.0)
        assertEquals(0.0, num("."), 0.0)
        assertEquals(-5.0, num("-5"), 0.0)
    }

    @Test fun moneyRoundsToPaiseAndGroupsIndian() {
        assertEquals(2.68, paise(2.675), 0.0)
        assertEquals(-2.68, paise(-2.675), 0.0)
        assertEquals(0.0, paise(Double.NaN), 0.0)
        assertEquals("₹1,23,45,678.90", money(12345678.9))
        assertEquals("-₹1,00,000.00", money(-100000.0))
        assertEquals("₹999.00", money(999.0))
        assertEquals("₹0.00", money(-0.001))
        testShop.updateSettings { it.copy(currency = "$") }
        assertEquals("$12,345,678.90", money(12345678.9))
    }

    @Test fun billLinesAddUpToTheTotal() {
        val i = Item(storeId = testShop.storeId, name = "Loose dal", gst = 5.0).also { testShop.saveItem(it) }
        val e =
            Entry(
                type = EntryType.SALE,
                lines = (1..7).map {
                    EntryLine(i.id, i.name, 3.333, 12.345, 5.0, "KG", discPct = 7.5)
                },
            )
        // What the customer sees: each line rounded to paise, and the total equals the sum of the printed numbers.
        assertEquals(
            (
                e.lines.sumOfPaise {
                    it.amount
                } + e.lines.sumOfPaise { it.tax }
                ).rupees(),
            e.billTotal.rupees(),
            1e-9,
        )
        e.lines.forEach { l -> assertEquals(l.amount.rupees(), Math.round(l.amount.rupees() * 100) / 100.0, 1e-12) }
    }

    @Test fun tallyXmlSurvivesPastedControlCharacters() {
        val p = Party(name = "Ravi\u0001 & Sons <Ltd>\u0007 \"Q\"").also { testShop.saveParty(it) }
        val i = Item(storeId = testShop.storeId, name = "Rice\u000B 'Gold'").also { testShop.saveItem(it) }
        testShop.saveEntry(
            Entry(
                type = EntryType.SALE,
                storeId = testShop.storeId,
                partyId = p.id,
                lines = listOf(EntryLine(i.id, i.name, 1.0, 10.0, 0.0, "PCS")),
                remark = "line1\nline2\u0000",
            ),
        )
        val vs = TallyExport.vouchers(testShop.queries, testShop.entries.toList())
        val f = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        f.parse(TallyExport.vouchersXml(vs).byteInputStream(Charsets.UTF_8))
        f.parse(TallyExport.mastersXml(TallyExport.ledgers(testShop.queries, vs)).byteInputStream(Charsets.UTF_8))
    }

    @Test fun csvKeepsTextCommasAndBlocksFormulas() {
        assertEquals("\"Sharma, Traders\"", csvCell("Sharma, Traders"))
        assertEquals("107241.00", csvCell("1,07,241.00"))
        assertEquals("-150.00", csvCell("-150.00"))
        assertEquals("'=HYPERLINK(\"\"http://x\"\")".let { "\"$it\"" }, csvCell("=HYPERLINK(\"http://x\")"))
        assertEquals("'+91 98765", csvCell("+91 98765"))
        assertEquals("'@SUM(A1)", csvCell("@SUM(A1)"))
        assertEquals("'-cmd", csvCell("-cmd"))
        // ECC review: Excel read HSN 0402 as the number 402; a first zero keeps it text.
        assertEquals("=\"0402\"", csvCell("0402"))
        assertEquals("0.50", csvCell("0.50"))
        assertEquals("0", csvCell("0"))
        assertEquals("1001", csvCell("1001"))
    }

    @Test fun reversedCustomDatesStillWork() {
        val a = System.currentTimeMillis() - 10 * 86_400_000L
        val b = System.currentTimeMillis()
        val r = Period.CUSTOM.range(b, a)
        assertTrue(r.first <= r.last)
        assertTrue(a in r && b in r)
    }

    @Test fun brokenBackupsAreRefusedAndDataStays() {
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Keep me"))
        listOf(
            "",
            "not json",
            "{}",
            "{\"items\":5}",
            "[1,2,3]",
            "{\"stores\":[],\"items\":[{\"id\":\"x\",\"qty\":\"lots\"}]}".take(10),
        ).forEach { bad ->
            try {
                testShop.restore(bad)
                if (bad.startsWith("{\"stores\"")) Unit
            } catch (_: Exception) { }
            assertTrue("data lost after restoring '$bad'", testShop.items.any { it.name == "Keep me" })
        }
    }

    @Test fun deletingThingsInUseKeepsBooksConsistent() {
        val i = Item(storeId = testShop.storeId, name = "Rice", openingStock = 10.0).also { testShop.saveItem(it) }
        val j = Item(storeId = testShop.storeId, name = "Dal", openingStock = 10.0).also { testShop.saveItem(it) }
        val p = Party(name = "Ravi").also { testShop.saveParty(it) }
        testShop.saveEntry(
            Entry(
                type = EntryType.SALE,
                storeId = testShop.storeId,
                partyId = p.id,
                lines = listOf(
                    EntryLine(i.id, "Rice", 1.0, 10.0, 0.0, "PCS"),
                    EntryLine(j.id, "Dal", 1.0, 5.0, 0.0, "PCS"),
                ),
            ),
        )
        // Saved bills stay as they were (docs/AUDIT.md finding 1): an item on a bill can't be deleted.
        assertFalse(testShop.deleteItem(i.id).ok)
        assertEquals(15.0, testShop.partyBalance(testShop.party(p.id)!!), 1e-9) // the bill keeps Rice and Dal
        testShop.deleteParty(p.id)
        assertTrue(testShop.entries.none { it.partyId == p.id })
        assertTrue(testShop.recycleBin().isNotEmpty()) // the bill is in the recycle bin
        assertFalse(testShop.restoreDeleted(testShop.recycleBin().first())) // …but can't come back without its party
        assertEquals(0.0, Books.trialBalance(testShop.queries).sumOf { it.amount }, 0.01)
    }
}
