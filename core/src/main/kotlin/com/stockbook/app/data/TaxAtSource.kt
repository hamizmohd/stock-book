package com.stockbook.app.data

/**
 * F6: income tax deducted or collected at source on bills, for the bigger traders who must (off unless
 * [Settings.taxAtSource] is on). The app suggests the usual amount; the shop's CA decides, so the amount on a bill
 * can always be typed instead.
 *
 * Rules as of 1 April 2026 (Income-tax Act 2025; the 1961 Act's section numbers in brackets):
 * - Buying goods (section 393(1), was 194Q): a buyer whose turnover last year was over ₹10 crore keeps back 0.1% of
 *   what it buys from one supplier beyond ₹50 lakh in a tax year, on the amount before GST; 5% if the supplier has
 *   no PAN. Selling to such a buyer, the shop receives that much less: the customer kept it back.
 * - Selling certain goods (section 394, was 206C(1)): scrap, alcoholic liquor and tendu leaves carry 2% TCS. The
 *   seller adds it to the bill. TCS on all other goods (206C(1H)) ended on 1 April 2025.
 */
object TaxAtSource {
    const val RULES_AS_OF = "1 April 2026"

    /** TDS on buying goods, in percent. */
    const val PURCHASE_TDS_RATE = 0.1

    /** The same when the supplier has no PAN. */
    const val NO_PAN_TDS_RATE = 5.0

    /** Purchases from one supplier in a tax year beyond which TDS applies. */
    val PURCHASE_TDS_LIMIT: Paise = Paise.of(5_000_000.0)

    /** TCS on scrap, alcoholic liquor and tendu leaves, in percent. */
    const val GOODS_TCS_RATE = 2.0

    /** The amount TDS is worked out on: the goods before GST, after the bill's discount and charges. */
    fun base(e: Entry): Paise = e.subtotal - e.discount + e.charges

    /**
     * The TDS to keep back on [bill], a purchase from [supplier], given the shop's other [entries]: only on the part
     * that takes this tax year's purchases from that supplier beyond [PURCHASE_TDS_LIMIT].
     */
    fun purchaseTds(bill: Entry, supplier: Party?, entries: Collection<Entry>): Paise {
        if (supplier == null) return Paise.ZERO
        val year = BillNumbers.financialYear(bill.date)
        val before = entries.filter {
            it.id != bill.id && it.type == EntryType.PURCHASE && it.partyId == supplier.id &&
                BillNumbers.financialYear(it.date) == year && it.date <= bill.date
        }.fold(Paise.ZERO) { sum, e -> sum + base(e) }
        val thisBill = base(bill)
        val over = before + thisBill - PURCHASE_TDS_LIMIT
        val taxed = if (over < thisBill) over else thisBill
        if (!taxed.isPositive) return Paise.ZERO
        return taxed.percent(if (supplier.pan.isBlank()) NO_PAN_TDS_RATE else PURCHASE_TDS_RATE)
    }

    /** The TDS a big customer usually keeps back on [bill], a sale: 0.1% of the goods before GST. */
    fun saleTds(bill: Entry): Paise = base(bill).percent(PURCHASE_TDS_RATE)

    /** TCS at [GOODS_TCS_RATE] on [bill]'s amount with GST, before any TCS already on it and round-off. */
    fun goodsTcs(bill: Entry): Paise = (bill.rawTotal - bill.tcsAmount).percent(GOODS_TCS_RATE)
}
