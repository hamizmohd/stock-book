package com.stockbook.app

import com.stockbook.app.data.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/**
 * F8: an item whose main unit was set wrongly is corrected with its stock and every saved bill's amounts unchanged.
 */
class UnitFixTest {
    /** Set up wrongly, as in the plan: "1 PCS = 12 BOX", stock and prices typed per box but called pieces. */
    private val soap = Item(
        id = "soap", name = "Soap carton", unit = "PCS", secUnit = "BOX", conversion = 12.0,
        purchasePrice = 30.0, salePrice = 40.0, mrp = 45.0, wholesalePrice = 38.0, gst = 18.0,
        openingStock = 120.0, lowStock = 24.0,
    )
    private val kit = Item(id = "kit", name = "Gift kit", bom = listOf(BomLine("soap", 6.0), BomLine("other", 1.0)))

    private fun line(qty: Double, price: Double, gst: Double = 18.0, disc: Double = 0.0, free: Double = 0.0) =
        EntryLine("soap", "Soap carton", qty, price, gst, "PCS", disc, free = free)

    private val bills = listOf(
        Entry(id = "b1", type = EntryType.PURCHASE, lines = listOf(line(240.0, 30.0))),
        Entry(id = "b2", type = EntryType.SALE, lines = listOf(line(36.0, 40.0, disc = 5.0), line(5.0, 41.0))),
        Entry(id = "b3", type = EntryType.SALE, lines = listOf(EntryLine("rice", "Rice", 2.0, 50.0, 5.0, "KG"))),
        Entry(id = "b4", type = EntryType.SALES_RETURN, lines = listOf(line(12.0, 40.0, free = 1.0))),
    )

    /** Stock as the app counts it: opening stock, plus purchases and returns, less sales. */
    private fun stock(i: Item, entries: List<Entry>) = i.openingStock + entries.sumOf { e ->
        val sign = when (e.type) {
            EntryType.PURCHASE, EntryType.SALES_RETURN -> 1.0
            EntryType.SALE -> -1.0
            else -> 0.0
        }
        sign * e.lines.filter { it.itemId == i.id }.sumOf { it.moved }
    }

    private fun fix(unit: String = "BOX", factor: Double = 12.0): UnitFix.Plan {
        val lists = listOf(PriceList(prices = mapOf("soap" to 39.0)))
        val r = UnitFix.plan(soap, unit, factor, listOf(soap, kit), bills, lists)
        return (r as? UnitFix.Result.Ok)?.plan ?: error("refused: $r")
    }

    @Test fun onePcsEquals12BoxBecomesOneBoxOf12PiecesWithStockAndTotalsUnchanged() {
        val p = fix()
        assertEquals("BOX", p.item.unit)
        assertEquals("the old unit is now the second: 1 BOX = 12 PCS", "PCS", p.item.secUnit)
        assertEquals(12.0, p.item.conversion, 0.0)
        val after = bills.map { b -> p.entries.firstOrNull { it.id == b.id } ?: b }
        assertEquals("stock is the same goods", stock(soap, bills) / 12, stock(p.item, after), 1e-9)
        assertEquals(10.0, p.item.openingStock, 1e-12)
        assertEquals(2.0, p.item.lowStock, 1e-12)
        assertEquals(480.0, p.item.salePrice, 1e-9)
        assertEquals(360.0, p.item.purchasePrice, 1e-9)
        bills.forEach { b ->
            val a = after.single { it.id == b.id }
            assertEquals("${b.id} total", b.billTotal, a.billTotal)
            assertEquals("${b.id} GST", b.tax, a.tax)
            assertEquals("${b.id} taxable", b.subtotal, a.subtotal)
        }
        assertEquals("only bills with the item change", setOf("b1", "b2", "b4"), p.entries.map { it.id }.toSet())
        assertEquals(4, p.lines)
        val sold = p.entries.single { it.id == "b2" }.lines.first()
        assertEquals(3.0, sold.qty, 1e-12)
        assertEquals("BOX", sold.unit)
        assertEquals(1.0 / 12, p.entries.single { it.id == "b4" }.lines.single().free, 1e-12)
        assertEquals("a recipe uses half a box now", 0.5, p.recipes.single().bom.first().qty, 1e-12)
        assertEquals("other recipe lines stay", 1.0, p.recipes.single().bom[1].qty, 0.0)
        assertEquals(39.0 * 12, p.priceLists.single().prices.getValue("soap"), 1e-9)
    }

    @Test fun aWrongNameOnlyKeepsTheNumbers() {
        val p = fix("NOS", 1.0)
        assertEquals("NOS", p.item.unit)
        assertEquals("BOX", p.item.secUnit)
        assertEquals(120.0, p.item.openingStock, 0.0)
        assertEquals(240.0, p.entries.single { it.id == "b1" }.lines.single().qty, 0.0)
        assertEquals("NOS", p.entries.single { it.id == "b1" }.lines.single().unit)
        assertEquals("the second unit can become the main one by name", "", fix("box", 1.0).item.secUnit)
    }

    @Test fun aSmallerMainUnitKeepsOnlyASmallerSecondUnit() {
        val box =
            Item(id = "soap", unit = "BOX", secUnit = "PCS", conversion = 12.0, openingStock = 10.0, salePrice = 480.0)
        fun to(unit: String, f: Double, item: Item = box) =
            (UnitFix.plan(item, unit, f, listOf(item), emptyList(), emptyList()) as UnitFix.Result.Ok).plan.item
        val pcs = to("PCS", 1.0 / 12)
        assertEquals(120.0, pcs.openingStock, 1e-9)
        assertEquals(40.0, pcs.salePrice, 1e-9)
        assertEquals("the old second unit is now the main one", "", pcs.secUnit)
        val strip = to("STRIP", 1.0 / 3, box.copy(secUnit = "TAB", conversion = 30.0))
        assertEquals("1 STRIP = 10 TAB", "TAB", strip.secUnit)
        assertEquals(10.0, strip.conversion, 1e-9)
        assertEquals("never 1 PCS = 0.5 of a smaller unit", "", to("PCS", 1.0 / 24).secUnit)
    }

    @Test fun refusesWhatCantBeRight() {
        fun refused(unit: String, f: Double, item: Item = soap) =
            UnitFix.plan(item, unit, f, listOf(item), bills, emptyList()) is UnitFix.Result.Refused
        assertTrue(refused("", 12.0))
        assertTrue(refused("BOX", 0.0))
        assertTrue(refused("BOX", -2.0))
        assertTrue(refused("BOX", Double.NaN))
        assertTrue(refused("BOX", 1e9))
        assertTrue("nothing to change", refused("pcs", 1.0))
        assertTrue("same name, different size", refused("PCS", 12.0))
        assertTrue("serial numbers are one piece each", refused("BOX", 10.0, soap.copy(trackSerial = true)))
        assertFalse(refused("NOS", 1.0, soap.copy(trackSerial = true)))
    }

    @Test fun everyBillKeepsItsAmountsToThePaisa() {
        val rnd = Random(8)
        val rates = listOf(0.0, 5.0, 12.0, 18.0, 28.0)
        val factors = listOf(2.0, 3.0, 6.0, 10.0, 12.0, 24.0, 25.0, 50.0, 0.5, 0.001, 1000.0, 7.0)
        repeat(4_000) { n ->
            val gst = rates[rnd.nextInt(rates.size)]
            val qty = if (rnd.nextBoolean()) (1 + rnd.nextInt(500)).toDouble() else (1 + rnd.nextInt(9999)) / 1000.0
            val price = (1 + rnd.nextInt(999_999)) / 100.0
            val disc = if (rnd.nextInt(3) == 0) rnd.nextInt(40).toDouble() else 0.0
            val l = if (rnd.nextInt(4) == 0 && gst > 0) {
                EntryLine("soap", "S", qty, price / (1 + gst / 100), gst, "PCS", disc, incl = price)
            } else {
                EntryLine("soap", "S", qty, price, gst, "PCS", disc, cess = if (n % 9 == 0) 12.0 else 0.0)
            }
            val bill = Entry(id = "e$n", type = EntryType.SALE, lines = listOf(l))
            val f = factors[rnd.nextInt(factors.size)]
            val r = UnitFix.plan(soap, "CTN", f, listOf(soap), listOf(bill), emptyList())
            val ok = r as? UnitFix.Result.Ok ?: error("$qty × $price at $gst%, ÷$f refused")
            val after = ok.plan.entries.single()
            assertEquals("$qty × $price at $gst%, $disc% off, ÷$f", bill.billTotal, after.billTotal)
            assertEquals(bill.tax, after.tax)
            assertEquals(bill.cess, after.cess)
        }
    }

    @Test fun aLineFromAPhoneThatDidntKnowYetIsCaughtUp() {
        val p = fix()
        val rice = line(1.0, 1.0).copy(itemId = "rice", unit = "KG")
        val stale = Entry(id = "late", type = EntryType.SALE, lines = listOf(line(24.0, 40.0), rice))
        val caught = UnitFix.catchUp(stale, mapOf("soap" to p.item))!!
        assertEquals(2.0, caught.lines[0].qty, 1e-12)
        assertEquals("BOX", caught.lines[0].unit)
        assertEquals(stale.billTotal, caught.billTotal)
        assertSame("another item's line stays", stale.lines[1], caught.lines[1])
        assertNull("a line already in the main unit", UnitFix.catchUp(caught, mapOf("soap" to p.item)))
        val kg = stale.copy(lines = listOf(line(2.0, 1.0).copy(unit = "KG")))
        assertNull("a unit it can't place", UnitFix.catchUp(kg, mapOf("soap" to p.item)))
        val single = p.item.copy(secUnit = "", conversion = 0.0)
        assertNull("an item without a second unit", UnitFix.catchUp(stale, mapOf("soap" to single)))
    }
}
