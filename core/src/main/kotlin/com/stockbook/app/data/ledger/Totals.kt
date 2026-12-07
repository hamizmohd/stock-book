package com.stockbook.app.data.ledger

import com.stockbook.app.data.Account
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.toPaise

/** Stock of one batch of an item (empty name: stock not in any batch). */
data class Batch(val name: String, val expiry: Long, val qty: Double)

/**
 * The shop's running totals worked out from plain lists: stock, batches, serial numbers, average cost, party and
 * account balances, loyalty points. No state and no Android: ShopData caches each result until the data changes.
 */
object Totals {
    /** Every bill line that moves stock, with the direction it moves it in (+1 in, -1 out). */
    private fun moves(entries: List<Entry>): Sequence<Pair<Int, EntryLine>> = entries.asSequence()
        .filter { it.type.stockSign != 0 }
        .flatMap { e -> e.lines.asSequence().map { e.type.stockSign to it } }

    /** Current stock for every item (primary units): opening stock plus every stock movement. */
    fun stock(items: List<Item>, entries: List<Entry>): Map<String, Double> {
        val m = HashMap<String, Double>(items.size * 2)
        items.forEach { m[it.id] = it.openingStock }
        moves(entries).forEach { (sign, l) -> m[l.itemId]?.let { m[l.itemId] = it + sign * l.moved } }
        return m
    }

    /** Batch-wise stock per item, earliest expiry first (FEFO). Batches without expiry come last. */
    fun batches(items: List<Item>, entries: List<Entry>): Map<String, List<Batch>> {
        val book = BatchBook()
        val tracked = items.filter { it.trackBatch || it.openingBatch.isNotBlank() }.mapTo(HashSet()) { it.id }
        items.filter { it.openingStock != 0.0 || it.openingBatch.isNotBlank() }.forEach(book::open)
        moves(entries).forEach { (sign, l) ->
            if (l.batch.isNotBlank() || l.itemId in tracked) {
                book.move(l.itemId, l.batch, sign * l.moved, l.expiry, incoming = sign > 0)
            } else {
                // An item that isn't tracked by batch: its stock sits in the unnamed batch.
                book.move(l.itemId, "", sign * l.moved, expiry = 0L, incoming = false)
            }
        }
        return book.sorted()
    }

    /** Stock and expiry per item and batch, as [batches] adds them up. */
    private class BatchBook {
        private val qty = HashMap<String, LinkedHashMap<String, Double>>()
        private val exp = HashMap<String, HashMap<String, Long>>()

        fun open(item: Item) {
            qty.getOrPut(item.id) { LinkedHashMap() }[item.openingBatch] = item.openingStock
            exp.getOrPut(item.id) { HashMap() }[item.openingBatch] = item.openingExpiry
        }

        /** Stock coming in sets the batch's expiry; going out only fills it in when none is known yet. */
        fun move(itemId: String, batch: String, moved: Double, expiry: Long, incoming: Boolean) {
            val q = qty.getOrPut(itemId) { LinkedHashMap() }
            q[batch] = (q[batch] ?: 0.0) + moved
            if (expiry <= 0) return
            val x = exp.getOrPut(itemId) { HashMap() }
            if (incoming || (x[batch] ?: 0L) == 0L) x[batch] = expiry
        }

        fun sorted(): Map<String, List<Batch>> = qty.mapValues { (id, q) ->
            q.map { Batch(it.key, exp[id]?.get(it.key) ?: 0L, it.value) }
                .sortedWith(compareBy<Batch>({ if (it.expiry == 0L) Long.MAX_VALUE else it.expiry }, { it.name }))
        }
    }

    /** Serial numbers / IMEIs in stock per item, going through the bills in date order. */
    fun serials(entries: List<Entry>): Map<String, Set<String>> {
        val m = HashMap<String, LinkedHashSet<String>>()
        moves(entries.sortedBy { it.date }).filter { it.second.serials.isNotBlank() }.forEach { (sign, l) ->
            val set = m.getOrPut(l.itemId) { LinkedHashSet() }
            l.serialList.forEach { if (sign > 0) set.add(it) else set.remove(it) }
        }
        return m
    }

    /** Weighted average purchase cost per primary unit (opening stock valued at purchase price). */
    fun averageCost(items: List<Item>, entries: List<Entry>): Map<String, Double> {
        val qty = HashMap<String, Double>()
        val value = HashMap<String, Double>()
        items.forEach {
            qty[it.id] = it.openingStock
            value[it.id] = it.openingStock * it.purchasePrice
        }
        entries.forEach { e ->
            if (e.type == EntryType.PURCHASE) {
                e.lines.forEach { l ->
                    qty[l.itemId] = (qty[l.itemId] ?: 0.0) + l.moved
                    value[l.itemId] = (value[l.itemId] ?: 0.0) + l.amount.rupees()
                }
            }
        }
        return items.associate { i ->
            val q = qty[i.id] ?: 0.0
            i.id to if (q > 0) (value[i.id] ?: 0.0) / q else i.purchasePrice
        }
    }

    // Balances are added up in whole paise (Long), not in Double: summing thousands of amounts like 0.10 as
    // floating point drifts (10,000 x 0.10 came to 1000.0000000001588). Every amount is first rounded to paise
    // with the same rule the bills use.

    /** What each party owes the shop (+) or the shop owes them (-). */
    fun partyBalances(parties: List<Party>, entries: List<Entry>): Map<String, Double> {
        val m = HashMap<String, Long>()
        val applied = entries.filter { it.type.isOldDue }.groupBy { it.partyId }
            .mapValues { (_, bills) -> bills.sumOf { it.openingApplied.v } }
        parties.forEach { p ->
            val sign = if (p.type == com.stockbook.app.data.PartyType.SUPPLIER) -1 else 1
            m[p.id] = p.openingBalance.v - sign * (applied[p.id] ?: 0L)
        }
        entries.forEach { e -> e.partyId?.let { pid -> m[pid]?.let { m[pid] = it + toPaise(e.partyDelta.rupees()) } } }
        return m.mapValues { it.value / 100.0 }
    }

    /**
     * What [p] owed (positive: owes the shop) just before [bill]: the opening balance and the party's bills dated
     * earlier, or the same day but made earlier. [partyEntries] are the party's bills.
     */
    fun balanceBefore(p: Party, bill: Entry, partyEntries: List<Entry>): Double {
        val sign = if (p.type == com.stockbook.app.data.PartyType.SUPPLIER) -1 else 1
        var v = p.openingBalance.v - sign * partyEntries.filter { it.type.isOldDue }.sumOf { it.openingApplied.v }
        partyEntries.forEach { e ->
            val earlier = e.date < bill.date || (e.date == bill.date && e.createdAt < bill.createdAt)
            if (e.id != bill.id && earlier) v += toPaise(e.partyDelta.rupees())
        }
        return v / 100.0
    }

    /** Money in each cash or bank account. */
    fun accountBalances(accounts: List<Account>, entries: List<Entry>): Map<String, Double> {
        val m = HashMap<String, Long>()
        accounts.forEach { m[it.id] = it.openingBalance.v }
        entries.forEach { e ->
            if (e.type == EntryType.CONTRA) {
                val moved = toPaise(e.paid.rupees())
                m.addTo(e.accountId, -moved)
                m.addTo(e.toAccountId, moved)
            } else {
                m.addTo(e.accountId, toPaise(e.cashDelta.rupees()))
            }
        }
        return m.mapValues { it.value / 100.0 }
    }

    /** Adds [paise] to an account that is on the list; money for an account that isn't is left out. */
    private fun HashMap<String, Long>.addTo(id: String?, paise: Long) {
        val now = this[id ?: return] ?: return
        this[id] = now + paise
    }

    /** Points earned on one bill: [pointsPer100] per ₹100 of sales, taken back on sales returns. */
    fun pointsEarned(e: Entry, pointsPer100: Double): Double = when (e.type) {
        EntryType.SALE -> e.billTotal.rupees()
        EntryType.SALES_RETURN -> -e.billTotal.rupees()
        else -> 0.0
    } * pointsPer100 / 100.0

    /** Loyalty points per party before rounding: earned minus used. */
    fun points(entries: List<Entry>, pointsPer100: Double): Map<String, Double> {
        val m = HashMap<String, Double>()
        entries.forEach { e ->
            val pid = e.partyId ?: return@forEach
            m[pid] = (m[pid] ?: 0.0) + pointsEarned(e, pointsPer100) - e.pointsUsed
        }
        return m
    }

    /**
     * A party's sale bills that are still unpaid. A payment taken against a bill (its [Entry.linkId], e.g. "Receive
     * payment" or the UPI QR on the bill's page) settles that bill first; every other payment, and anything a payment
     * against a bill had over, settles the oldest bills first, so what the party still owes ([balance]) sits on the
     * newest ones. Returns (bill, amount still outstanding), oldest first.
     */
    fun outstandingBills(balance: Double, partyEntries: List<Entry>): List<Pair<Entry, Double>> {
        var remaining = balance
        val payable = remaining < -0.004
        remaining = kotlin.math.abs(remaining)
        if (remaining <= 0.004) return emptyList()
        val bills = partyEntries.filter { e ->
            val correctSide = if (payable) {
                e.type == EntryType.PURCHASE || e.type == EntryType.OLD_PAYABLE
            } else {
                e.type == EntryType.SALE || e.type == EntryType.OLD_RECEIVABLE
            }
            correctSide && e.due > Paise.of(0.004)
        }.sortedByDescending { it.date }
        val left = leftAfterPaymentsAgainst(bills, partyEntries, payable)
        val out = mutableListOf<Pair<Entry, Double>>()
        for (b in bills) {
            val o = minOf(left.getValue(b.id), remaining)
            if (o > 0.004) {
                out += b to o
                remaining -= o
            }
        }
        return out.reversed()
    }

    /** What each of [bills] has left to pay after the payments taken against it (never below nothing). */
    private fun leftAfterPaymentsAgainst(
        bills: List<Entry>,
        partyEntries: List<Entry>,
        payable: Boolean,
    ): Map<String, Double> {
        val paymentType = if (payable) EntryType.PAYMENT_OUT else EntryType.PAYMENT_IN
        val against = partyEntries.filter { it.type == paymentType && it.linkId != null }
            .groupBy { it.linkId }
            .mapValues { (_, payments) -> payments.sumOf { it.paid.rupees() } }
        return bills.associate { b -> b.id to (b.due.rupees() - (against[b.id] ?: 0.0)).coerceAtLeast(0.0) }
    }
}
