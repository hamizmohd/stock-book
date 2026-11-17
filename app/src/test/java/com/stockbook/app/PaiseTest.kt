package com.stockbook.app

import com.stockbook.app.data.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** The Paise type: exact sums, and the same rounding, to the paisa, as the Double amounts bills use today. */
class PaiseTest {
    @Test fun roundsHalfAwayFromZeroLikeBills() {
        assertEquals(268L, Paise.of(2.675).v)
        assertEquals(-268L, Paise.of(-2.675).v)
        assertEquals(1L, Paise.of(0.005).v)
        assertEquals(0L, Paise.of(0.004).v)
        assertEquals(0L, Paise.of(Double.NaN).v)
        assertEquals("2.68", Paise.of(2.675).toString())
    }

    @Test fun sumsAreExact() {
        val tenPaise = List(1_000_000) { Paise.of(0.1) }
        assertEquals(Paise.of(100_000.0), tenPaise.sumOfPaise { it })
        val doubles = List(1_000_000) { 0.1 }.sum()
        assertNotEquals("Double sums drift, which is why Paise exists", 100_000.0, doubles, 0.0)
    }

    @Test fun matchesTheDoubleRulesBillsUse() {
        val r = Random(7)
        repeat(100_000) {
            val price = r.nextInt(0, 10_000_000) / 100.0
            val qty = r.nextInt(1, 100_000) / 1000.0
            val rate = listOf(0.0, 0.25, 3.0, 5.0, 12.0, 18.0, 28.0).random(r)
            val p = Paise.of(price)
            assertEquals("$price x $qty", toPaise(paise(price * qty)), (p * qty).v)
            assertEquals("$rate% of $price", toPaise(paise(price * rate / 100.0)), p.percent(rate).v)
            val (c, s) = gstHalves(price)
            assertEquals(toPaise(c) to toPaise(s), p.halves().let { it.first.v to it.second.v })
        }
    }

    @Test fun halvesAlwaysAddUpToTheTax() {
        listOf(0.01, 0.03, 1.01, 99.99, -0.03, 12_345.67).forEach {
            val t = Paise.of(it)
            val (c, s) = t.halves()
            assertEquals(t, c + s)
        }
    }

    @Test fun arithmeticAndOrder() {
        val a = Paise.of(10.5)
        val b = Paise.of(0.75)
        assertEquals(Paise.of(11.25), a + b)
        assertEquals(Paise.of(9.75), a - b)
        assertEquals(Paise.of(-10.5), -a)
        assertTrue(b < a)
        assertTrue(Paise.ZERO.isZero)
        assertEquals(10.5, a.rupees(), 0.0)
    }
}
