package com.stockbook.app.data

import com.stockbook.app.util.q
import com.stockbook.app.util.t

/**
 * Returning items from a saved bill (B7 in the road-to-10 plan): a sales return made from a sale, a purchase return
 * from a purchase. The return is linked to its bill ([Entry.linkId]), starts with what is still left to return on it
 * (its lines less earlier returns made from it), and may never take back more of an item than the bill had.
 */
object Returns {
    /** The kind of return made from a bill of kind [t], or null when such a bill can't be returned. */
    fun kindFor(t: EntryType): EntryType? = when (t) {
        EntryType.SALE -> EntryType.SALES_RETURN
        EntryType.PURCHASE -> EntryType.PURCHASE_RETURN
        else -> null
    }

    /** Pieces of each item already taken back by returns made from [bill], leaving out the return [exceptId]. */
    private fun returned(entries: List<Entry>, bill: Entry, exceptId: String?): Map<String, Double> {
        val kind = kindFor(bill.type) ?: return emptyMap()
        return entries.filter { it.linkId == bill.id && it.type == kind && it.id != exceptId }
            .flatMap { it.lines }
            .groupBy { it.itemId }
            .mapValues { (_, lines) -> lines.sumOf { it.moved } }
    }

    /**
     * The lines a new return from [bill] starts with: each of the bill's lines with what is still left to return
     * (earlier returns are taken off the first lines of an item first). Lines with nothing left are dropped.
     */
    fun startLines(entries: List<Entry>, bill: Entry): List<EntryLine> {
        val taken = returned(entries, bill, null).toMutableMap()
        return bill.lines.mapNotNull { l ->
            val gone = (taken[l.itemId] ?: 0.0).coerceAtMost(l.moved)
            taken[l.itemId] = (taken[l.itemId] ?: 0.0) - gone
            val left = l.moved - gone
            when {
                left <= EPS -> null

                gone <= EPS -> l

                // Earlier returns took back billed pieces before free ones, so the free pieces are left last.
                else -> {
                    val qty = (l.qty - gone).coerceAtLeast(0.0)
                    l.copy(qty = qty, free = left - qty, serials = "")
                }
            }
        }
    }

    /**
     * The part of [bill]'s discount (loyalty points' worth included) that goes with [lines] being returned: in
     * proportion to what those lines came to on the bill, so a full return gives back what was paid and no more, and
     * returning a quarter of the bill gives back a quarter of the discount too.
     */
    fun discountShare(bill: Entry, lines: List<EntryLine>): Double {
        val whole = billed(bill)
        if (whole <= Paise.ZERO || bill.discount <= Paise.ZERO) return 0.0
        val part = billed(bill.copy(lines = lines)).rupees().coerceAtLeast(0.0)
        return Paise.of(bill.discount.rupees() * (part / whole.rupees()).coerceAtMost(1.0)).rupees()
    }

    /** What [bill]'s lines came to before its own discount and charges (no GST on a reverse-charge bill). */
    private fun billed(bill: Entry): Paise =
        if (bill.reverseCharge) bill.subtotal else bill.subtotal + bill.tax + bill.cess

    /** True if [bill] still has something left to return. */
    fun anythingLeft(entries: List<Entry>, bill: Entry): Boolean =
        kindFor(bill.type) != null && startLines(entries, bill).isNotEmpty()

    /**
     * Why [draft], a return made from [bill], can't be saved, or null if it can: an item that wasn't on the bill, or
     * more of an item than is left to return (counting earlier returns, but not [draft] itself when it is an edit).
     */
    fun problem(entries: List<Entry>, bill: Entry, draft: Entry): String? {
        if (draft.type != kindFor(bill.type)) return null
        val onBill = bill.lines.groupBy { it.itemId }.mapValues { (_, l) -> l.sumOf { it.moved } }
        val before = returned(entries, bill, draft.id)
        draft.lines.groupBy { it.itemId }.forEach { (id, lines) ->
            val name = lines.first().name
            val had = onBill[id] ?: return t("{0} is not on bill {1}", name, bill.numberStr)
            val left = had - (before[id] ?: 0.0)
            val asked = lines.sumOf { it.moved }
            if (asked > left + EPS) {
                val n = left.coerceAtLeast(0.0).q()
                return t("Only {0} of {1} is left to return on bill {2}", n, name, bill.numberStr)
            }
        }
        return null
    }

    private const val EPS = 1e-6
}
