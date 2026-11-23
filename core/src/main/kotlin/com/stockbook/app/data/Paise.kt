package com.stockbook.app.data

/**
 * An amount of money in whole paise, so adding up thousands of amounts never drifts the way Double sums do.
 *
 * There is one rounding rule, the one bills have always used: [paise], half away from zero (2.675 becomes 2.68 and
 * -2.675 becomes -2.68). Multiplying by a quantity and taking a percentage both round through it, so an amount
 * worked out here is the same, to the paisa, as the Double amount the app worked out before.
 *
 * Turn an amount into rupees ([rupees]) only to show it, or to write CSV, Tally XML or e-invoice JSON.
 */
@JvmInline
value class Paise(val v: Long) : Comparable<Paise> {
    operator fun plus(o: Paise) = Paise(v + o.v)

    operator fun minus(o: Paise) = Paise(v - o.v)

    operator fun unaryMinus() = Paise(-v)

    /** Times a whole number (a +1 / -1 direction, a count): exact, no rounding. */
    operator fun times(k: Int) = Paise(v * k)

    /** Price times quantity (1.5 kg, 12 pieces), rounded to the paisa. */
    operator fun times(qty: Double): Paise = of(rupees() * qty)

    /** [rate] percent of this amount (GST, cess, discount), rounded to the paisa. */
    fun percent(rate: Double): Paise = of(rupees() * rate / 100.0)

    /** CGST and SGST: half each, the odd paisa going to SGST, so the two always add up to the tax. */
    fun halves(): Pair<Paise, Paise> {
        val c = of(rupees() / 2)
        return c to this - c
    }

    fun rupees(): Double = v / 100.0

    val isZero: Boolean get() = v == 0L

    /** Money coming in (positive) rather than going out. */
    val isPositive: Boolean get() = v > 0

    fun abs() = Paise(kotlin.math.abs(v))

    override fun compareTo(other: Paise) = v.compareTo(other.v)

    override fun toString() = "%.2f".format(java.util.Locale.US, rupees())

    companion object {
        val ZERO = Paise(0)

        /** Rupees (from an old file, a typed field or an import) to paise, with the one rounding rule. */
        fun of(rupees: Double) = Paise(toPaise(rupees))
    }
}

/** Adds up amounts exactly. */
inline fun <T> Iterable<T>.sumOfPaise(f: (T) -> Paise): Paise {
    var total = 0L
    for (x in this) total += f(x).v
    return Paise(total)
}
