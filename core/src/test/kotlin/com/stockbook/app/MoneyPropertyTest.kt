package com.stockbook.app

import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.Paise
import com.stockbook.app.data.gstHalves
import com.stockbook.app.data.toPaise
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.random.Random

/**
 * T4 (Road to 10): property tests for money. Each property is checked on thousands of random cases against an
 * independent answer worked out in exact decimals (BigDecimal), not against the app's own Double arithmetic. A
 * failure names the case and the seed, so it can be run again exactly.
 *
 * Bills priced including GST are checked the same way in PriceInclGstTest.
 */
class MoneyPropertyTest {
    private val rates = listOf(0.0, 0.25, 1.5, 3.0, 5.0, 12.0, 18.0, 28.0)

    /** Exact decimals rounded to the paisa, half away from zero: the rule printed on every bill. */
    private fun BigDecimal.toPaise(): Paise = Paise(setScale(2, RoundingMode.HALF_UP).movePointRight(2).toLong())

    private fun dec(v: Double) = BigDecimal.valueOf(v)

    /** [cases] random cases from a fixed seed, so a failure can be repeated. */
    private fun forAll(cases: Int, seed: Int, check: (Random) -> Unit) {
        val rnd = Random(seed)
        repeat(cases) { check(rnd) }
    }

    /** A quantity as typed: whole pieces, or up to 3 decimals (kg, litres). */
    private fun qty(rnd: Random) =
        if (rnd.nextBoolean()) (1 + rnd.nextInt(500)).toDouble() else (1 + rnd.nextInt(100_000)) / 1000.0

    /** A price as typed, up to ₹1,00,000 with paise. */
    private fun price(rnd: Random) = (1 + rnd.nextInt(10_000_000)) / 100.0

    @Test fun aLinePricedBeforeTaxMatchesExactDecimalsToThePaisa() = forAll(20_000, seed = 41) { rnd ->
        val q = qty(rnd)
        val p = price(rnd)
        val disc = if (rnd.nextInt(3) == 0) rnd.nextInt(51).toDouble() else 0.0
        val gst = rates[rnd.nextInt(rates.size)]
        val cess = if (rnd.nextInt(8) == 0) rates[rnd.nextInt(rates.size)] else 0.0
        val line = EntryLine("i", "Item", q, p, gst, "PCS", disc, cess = cess)

        val taxable = (dec(q) * dec(p) * (BigDecimal.ONE - dec(disc).movePointLeft(2))).toPaise()
        val taxableRupees = BigDecimal.valueOf(taxable.v).movePointLeft(2)
        val case = "$q × ₹$p, $disc% off, GST $gst%, cess $cess%"
        assertEquals("taxable value of $case", taxable, line.amount)
        assertEquals("GST on $case", (taxableRupees * dec(gst).movePointLeft(2)).toPaise(), line.tax)
        assertEquals("cess on $case", (taxableRupees * dec(cess).movePointLeft(2)).toPaise(), line.cessAmt)
    }

    @Test fun cgstAndSgstAlwaysAddUpToTheTaxAndDifferByAtMostAPaisa() = forAll(50_000, seed = 42) { rnd ->
        val tax = Paise(rnd.nextLong(-100_000_000_000L, 100_000_000_000L))
        val (c, s) = tax.halves()
        assertEquals("halves of $tax", tax, c + s)
        assertTrue("halves of $tax: $c and $s", kotlin.math.abs(c.v - s.v) <= 1)
        // The Double form the printed invoices use agrees.
        val (cd, sd) = gstHalves(tax.rupees())
        assertEquals("printed halves of $tax", tax, Paise.of(cd) + Paise.of(sd))
    }

    /** Amounts are written to the data file as rupees and read back: every amount must come back to the paisa. */
    @Test fun everyAmountSurvivesBeingSavedAndReadBack() = forAll(100_000, seed = 43) { rnd ->
        // Up to ₹1,000 crore either way: far beyond any one shop.
        val v = rnd.nextLong(-1_000_000_000_000L, 1_000_000_000_000L)
        val saved = Paise(v).rupees()
        assertEquals("₹$saved", v, toPaise(saved))
        assertEquals("₹$saved as text", v, toPaise(saved.toString().toDouble()))
    }

    @Test fun addingUpManyAmountsNeverDrifts() = forAll(200, seed = 44) { rnd ->
        val amounts = List(5_000) { (rnd.nextInt(2_000_000) - 1_000_000) / 100.0 }
        val exact = amounts.fold(BigDecimal.ZERO) { sum, a -> sum + dec(a) }
        val total = amounts.fold(Paise.ZERO) { sum, a -> sum + Paise.of(a) }
        assertEquals(exact.toPaise(), total)
    }

    @Test fun roundingIsHalfAwayFromZeroLikeTheBills() = forAll(50_000, seed = 45) { rnd ->
        // Three decimals as typed, so about one case in ten sits exactly on a half paisa.
        val thousandths = rnd.nextLong(-10_000_000_000L, 10_000_000_000L)
        val exact = BigDecimal.valueOf(thousandths).movePointLeft(3)
        assertEquals("₹$exact", exact.toPaise(), Paise.of(exact.toDouble()))
    }
}
