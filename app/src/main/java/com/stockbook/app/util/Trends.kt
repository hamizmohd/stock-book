package com.stockbook.app.util

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.ledger.ShopQueries
import java.util.Calendar

/**
 * The figures behind the charts (backlog 14): sales, profit and money received per month or per day, for the
 * store that is open. Profit is counted exactly as in the Profit & Loss report ([PnlFigures]), so the chart and
 * the report always agree.
 */
object Trends {
    /** What a chart shows. */
    enum class Measure(val title: String) {
        SALES("Sales"),
        PROFIT("Profit"),
        RECEIVED("Money received"),
        PURCHASES("Purchases"),
    }

    /** One bar: its label (month or day), its value, and the period it covers. */
    data class Bar(val label: String, val value: Double, val range: LongRange)

    /** The last [count] calendar months up to [now], oldest first. */
    fun months(shop: ShopQueries, measure: Measure, count: Int = 6, now: Long = shop.now()): List<Bar> {
        val ranges = (count - 1 downTo 0).map { back ->
            val start = Calendar.getInstance().apply {
                timeInMillis = startOfDay(now)
                set(Calendar.DAY_OF_MONTH, 1)
                add(Calendar.MONTH, -back)
            }
            val end = (start.clone() as Calendar).apply { add(Calendar.MONTH, 1) }.timeInMillis - 1
            val range = start.timeInMillis..end
            monthLabel(start.timeInMillis) to range
        }
        return bars(shop, measure, ranges)
    }

    /** The last [count] days up to [now], oldest first. */
    fun days(shop: ShopQueries, measure: Measure, count: Int = 7, now: Long = shop.now()): List<Bar> {
        val ranges = (count - 1 downTo 0).map { back ->
            val start = Calendar.getInstance().apply {
                timeInMillis = startOfDay(now)
                add(Calendar.DAY_OF_MONTH, -back)
            }
            val end = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 1) }.timeInMillis - 1
            val range = start.timeInMillis..end
            dayLabel(start.timeInMillis) to range
        }
        return bars(shop, measure, ranges)
    }

    /** Partition the store's entries once, rather than filtering the complete history for every chart bar. */
    private fun bars(shop: ShopQueries, measure: Measure, ranges: List<Pair<String, LongRange>>): List<Bar> {
        val buckets = List(ranges.size) { ArrayList<Entry>() }
        shop.storeEntries().forEach { entry ->
            val index = ranges.binarySearch { (_, range) ->
                when {
                    entry.date < range.first -> 1
                    entry.date > range.last -> -1
                    else -> 0
                }
            }
            if (index >= 0) buckets[index].add(entry)
        }
        val avg = if (measure == Measure.PROFIT) shop.avgCostMap() else emptyMap()
        return ranges.mapIndexed { index, (label, range) -> Bar(label, value(buckets[index], measure, avg), range) }
    }

    /** [measure] over [entries]: sales and purchases less returns (without GST), net profit, money received. */
    fun value(entries: List<Entry>, measure: Measure, avg: Map<String, Double>): Double = when (measure) {
        Measure.SALES -> entries.sumOf {
            when (it.type) {
                EntryType.SALE -> (it.subtotal - it.discount + it.charges).rupees()
                EntryType.SALES_RETURN -> -(it.subtotal - it.discount + it.charges).rupees()
                else -> 0.0
            }
        }

        Measure.PROFIT -> PnlFigures.of(entries, avg).net

        Measure.RECEIVED -> entries.filter {
            it.type == EntryType.SALE || it.type == EntryType.PAYMENT_IN || it.type == EntryType.INCOME
        }.sumOf { it.paid.rupees() }

        Measure.PURCHASES -> {
            fun sum(t: EntryType) =
                entries.filter { it.type == t }.sumOf { (it.subtotal - it.discount + it.charges).rupees() }
            sum(EntryType.PURCHASE) - sum(EntryType.PURCHASE_RETURN)
        }
    }

    /** "Dec" (in the app's language). */
    fun monthLabel(t: Long): String = t.dateStr().split(" ").getOrElse(1) { "" }

    /** "01" for the 1st of the month. */
    fun dayLabel(t: Long): String = t.dateStr().substringBefore(" ")
}

/**
 * The Profit & Loss figures of a period: sales and returns without GST, the cost of the goods sold at average
 * purchase cost, other income and expenses (each by category). Used by the report and the profit chart.
 */
data class PnlFigures(
    val sales: Double,
    val salesReturns: Double,
    val costOfGoods: Double,
    val income: Map<String, Double>,
    val expenses: Map<String, Double>,
) {
    val gross: Double get() = sales - salesReturns - costOfGoods
    val net: Double get() = gross + income.values.sum() - expenses.values.sum()

    companion object {
        fun of(entries: List<Entry>, avg: Map<String, Double>): PnlFigures {
            fun sum(t: EntryType) =
                entries.filter { it.type == t }.sumOf { (it.subtotal - it.discount + it.charges).rupees() }
            val cogs = entries.sumOf { e ->
                val sign = when (e.type) {
                    EntryType.SALE -> 1.0
                    EntryType.SALES_RETURN -> -1.0
                    else -> 0.0
                }
                sign * e.lines.sumOf { (avg[it.itemId] ?: 0.0) * it.moved }
            }
            fun byCategory(t: EntryType) = entries.filter { it.type == t }
                .groupBy { it.category.ifBlank { "Other" } }
                .mapValues { (_, l) -> l.sumOf { it.paid.rupees() } }
            return PnlFigures(
                sum(EntryType.SALE),
                sum(EntryType.SALES_RETURN),
                cogs,
                byCategory(EntryType.INCOME),
                byCategory(EntryType.EXPENSE).toSortedMap(),
            )
        }
    }
}
