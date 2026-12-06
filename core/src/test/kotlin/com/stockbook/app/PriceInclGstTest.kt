package com.stockbook.app

import com.stockbook.app.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.random.Random

/**
 * F5: an item's sale price may include GST (MRP-style). A bill line priced that way charges exactly quantity × that
 * price (less its discount), to the paisa, as a calculator would; the taxable value and GST are worked back from it.
 */
class PriceInclGstTest {
    /** A line priced including GST, as the bill form makes it: the rate before tax and the price typed. */
    private fun incl(qty: Double, mrp: Double, gst: Double, cess: Double = 0.0, disc: Double = 0.0) =
        EntryLine("i", "Item", qty, mrp / (1 + (gst + cess) / 100), gst, "PCS", disc, cess = cess, incl = mrp)

    /** What a calculator says: quantity × price, less the discount, in exact decimals, rounded to the paisa once. */
    private fun calculator(qty: Double, mrp: Double, disc: Double = 0.0): Paise {
        val off = BigDecimal.ONE - BigDecimal.valueOf(disc).movePointLeft(2)
        val exact = BigDecimal.valueOf(qty) * BigDecimal.valueOf(mrp) * off
        return Paise(exact.setScale(2, RoundingMode.HALF_UP).movePointRight(2).toLong())
    }

    private fun EntryLine.total() = amount + tax + cessAmt

    @Test fun threeAt99With18PercentIs297Exactly() {
        val l = incl(3.0, 99.0, 18.0)
        assertEquals(Paise.of(297.0), l.total())
        assertEquals("taxable worked back", Paise.of(251.69), l.amount)
        assertEquals("the GST in it", Paise.of(45.31), l.tax)
        // The same line priced before tax, as before F5, came to ₹296.99.
        val before = EntryLine("i", "Item", 3.0, 99.0 / 1.18, 18.0, "PCS")
        assertEquals(Paise.of(296.99), before.amount + before.tax)
    }

    @Test fun mrpBillsMatchACalculatorToThePaisa() {
        val rnd = Random(5)
        val rates = listOf(0.0, 0.25, 3.0, 5.0, 12.0, 18.0, 28.0)
        repeat(20_000) {
            val qty = if (rnd.nextBoolean()) (1 + rnd.nextInt(50)).toDouble() else (1 + rnd.nextInt(5000)) / 1000.0
            val mrp = (1 + rnd.nextInt(99_999)) / 100.0
            val gst = rates[rnd.nextInt(rates.size)]
            val cess = if (rnd.nextInt(10) == 0) 12.0 else 0.0
            val disc = if (rnd.nextInt(4) == 0) rnd.nextInt(30).toDouble() else 0.0
            val l = incl(qty, mrp, gst, cess, disc)
            assertEquals("$qty × ₹$mrp at $gst% + $cess% cess, $disc% off", calculator(qty, mrp, disc), l.total())
            if (gst + cess > 0) {
                // The GST shown is the taxable value's GST, give or take the paisa that makes the line exact.
                val byRate = Paise.of(l.amount.rupees() * gst / 100)
                assertTrue("$qty × ₹$mrp at $gst%: ${l.tax} vs $byRate", kotlin.math.abs(l.tax.v - byRate.v) <= 1)
                assertTrue(l.amount > Paise.ZERO || mrp * qty < 0.02)
            }
        }
    }

    @Test fun aWholeBillIsTheSumOfItsMrps() {
        val lines = listOf(incl(2.0, 45.0, 5.0), incl(1.0, 99.0, 18.0), incl(3.0, 10.0, 12.0), incl(1.5, 64.0, 5.0))
        val bill = Entry(type = EntryType.SALE, lines = lines)
        assertEquals(Paise.of(2 * 45.0 + 99.0 + 3 * 10.0 + 1.5 * 64.0), bill.billTotal)
        assertEquals("taxable + GST = total", bill.billTotal, bill.subtotal + bill.tax + bill.cess)
    }

    @Test fun keptInTheDataFileAndOldLinesUnchanged() {
        val l = incl(3.0, 99.0, 18.0)
        val back = EntryLine.from(JSONObject(l.toJson().toString()))
        assertEquals(l, back)
        assertEquals(Paise.of(297.0), back.total())
        val old = EntryLine("i", "Item", 2.0, 50.0, 18.0, "PCS")
        assertFalse("lines priced before tax write nothing new", old.toJson().has("incl"))
        assertEquals(Paise.of(118.0), EntryLine.from(JSONObject(old.toJson().toString())).total())
    }

    @Test fun theItemRemembersItsPricesIncludeGst() {
        val i = Item(name = "Soap", salePrice = 40.0, gst = 18.0, priceInclGst = true)
        assertTrue(Item.from(JSONObject(i.toJson().toString())).priceInclGst)
        val plain = Item(name = "Rice", salePrice = 50.0)
        assertFalse(plain.toJson().has("priceInclGst"))
        assertFalse(Item.from(JSONObject(plain.toJson().toString())).priceInclGst)
    }

    @Test fun noGstMeansThePriceAsTyped() {
        val l = EntryLine("i", "Item", 3.0, 99.0, 0.0, "PCS", incl = 99.0)
        assertEquals(Paise.of(297.0), l.total())
        assertEquals(Paise.ZERO, l.tax)
    }
}
