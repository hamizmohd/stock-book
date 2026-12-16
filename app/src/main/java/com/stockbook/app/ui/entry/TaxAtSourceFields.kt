package com.stockbook.app.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.TaxAtSource
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.field
import com.stockbook.app.util.money
import com.stockbook.app.util.t

/**
 * F6: the TCS on a sale or purchase, added to the bill before the round-off. "2%" fills the usual amount on the bill
 * with GST; the amount can always be typed instead.
 */
@Composable
internal fun TcsField(form: BillForm, draft: Entry, currency: String) {
    val sale = form.type == EntryType.SALE
    Field(
        form.tcsTxt,
        { form.tcsTxt = it },
        t(if (sale) "TCS collected" else "TCS charged by the supplier"),
        number = true,
        prefix = currency,
        trailing = {
            TextButton(onClick = { form.tcsTxt = TaxAtSource.goodsTcs(draft).rupees().field() }) { Text("2%") }
        },
    )
    Text(
        t("Only on scrap, alcoholic liquor and tendu leaves: 2% of the bill."),
        style = SbType.Caption,
        color = TextMuted,
    )
}

/**
 * F6: the TDS kept back on a sale (by the customer) or a purchase (by the shop). The party then owes that much less;
 * the bill total stays the same. Needs a party: TDS is always kept back by or from someone known.
 */
@Composable
internal fun TdsField(form: BillForm, draft: Entry, shop: ShopQueries, currency: String) {
    if (form.party == null) return
    val sale = form.type == EntryType.SALE
    val suggested = if (sale) {
        TaxAtSource.saleTds(draft)
    } else {
        TaxAtSource.purchaseTds(draft, form.partyObj, shop.entries)
    }
    Field(
        form.tdsTxt,
        { form.tdsTxt = it },
        t(if (sale) "TDS kept back by the customer" else "TDS you keep back"),
        number = true,
        prefix = currency,
        trailing = {
            if (suggested.isPositive) {
                TextButton(onClick = { form.tdsTxt = suggested.rupees().field() }) { Text(t("Fill")) }
            }
        },
    )
    Text(tdsHint(sale, suggested, form.partyObj?.pan.isNullOrBlank()), style = SbType.Caption, color = TextMuted)
}

private fun tdsHint(sale: Boolean, suggested: Paise, noPan: Boolean): String {
    val amount = money(suggested.rupees())
    return when {
        sale -> t("A customer with turnover over ₹10 crore may pay 0.1% less as TDS: {0} on this bill.", amount)

        suggested.isPositive && noPan ->
            t("This supplier has no PAN: keep back 5% of the amount beyond ₹50 lakh this year, {0}.", amount)

        suggested.isPositive ->
            t("Keep back 0.1% of what you buy from this supplier beyond ₹50 lakh this year: {0}.", amount)

        else -> t("Only if your turnover last year was over ₹10 crore, beyond ₹50 lakh a year from one supplier.")
    }
}
