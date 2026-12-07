package com.stockbook.app

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.ledger.Totals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A payment taken against a bill (from the bill's page: "Receive payment" or its UPI QR) settles that bill first;
 * every other payment settles the oldest bills first. What the party owes in all is the same either way.
 */
class PaymentAgainstBillTest {
    private val anil = Party(id = "anil", name = "Anil")
    private val gupta = Party(id = "gupta", name = "Gupta Wholesale", type = PartyType.SUPPLIER)

    private fun bill(id: String, amount: Double, date: Long, type: EntryType = EntryType.SALE, party: Party = anil) =
        Entry(
            id = id, type = type, partyId = party.id, date = date,
            lines = listOf(EntryLine("item", "Item", 1.0, amount, 0.0, "PCS")),
        )

    private fun payment(amount: Double, against: String?, type: EntryType = EntryType.PAYMENT_IN, party: Party = anil) =
        Entry(type = type, partyId = party.id, date = 9_000L, paid = Paise.of(amount), linkId = against)

    private fun outstanding(party: Party, entries: List<Entry>): List<Pair<String, Double>> {
        val balance = Totals.partyBalances(listOf(party), entries).getValue(party.id)
        return Totals.outstandingBills(balance, entries).map { (b, o) -> b.id to Math.round(o * 100) / 100.0 }
    }

    private val older = bill("S-210", 133.25, 1_000L)
    private val s216 = bill("S-216", 890.05, 2_000L)

    @Test fun aPaymentTakenFromABillPaysThatBill() {
        val entries = listOf(older, s216, payment(890.05, against = s216.id))
        assertEquals(
            "S-216 is paid; the older bill is still due",
            listOf("S-210" to 133.25),
            outstanding(anil, entries),
        )
    }

    @Test fun aPaymentNotTakenFromABillStillPaysTheOldestFirst() {
        val entries = listOf(older, s216, payment(890.05, against = null))
        assertEquals(listOf("S-216" to 133.25), outstanding(anil, entries))
    }

    @Test fun partOfABillPaidLeavesTheRestOnIt() {
        val entries = listOf(older, s216, payment(400.0, against = s216.id))
        assertEquals(listOf("S-210" to 133.25, "S-216" to 490.05), outstanding(anil, entries))
    }

    @Test fun moreThanTheBillPaysTheOldestWithTheRest() {
        val entries = listOf(older, s216, payment(1_000.0, against = s216.id))
        assertEquals("₹109.95 over went to the older bill", listOf("S-210" to 23.30), outstanding(anil, entries))
    }

    @Test fun paymentsAgainstAndNotAgainstABillTogether() {
        val entries = listOf(older, s216, payment(890.05, against = s216.id), payment(100.0, against = null))
        assertEquals(listOf("S-210" to 33.25), outstanding(anil, entries))
    }

    @Test fun aPaymentAgainstADeletedBillCountsLikeAnyOther() {
        val entries = listOf(older, s216, payment(100.0, against = "deleted-bill"))
        assertEquals("oldest first", listOf("S-210" to 33.25, "S-216" to 890.05), outstanding(anil, entries))
    }

    @Test fun aSupplierPaidForOnePurchase() {
        val p1 = bill("P-1", 5_000.0, 1_000L, EntryType.PURCHASE, gupta)
        val p2 = bill("P-2", 3_000.0, 2_000L, EntryType.PURCHASE, gupta)
        val entries = listOf(p1, p2, payment(3_000.0, against = p2.id, type = EntryType.PAYMENT_OUT, party = gupta))
        assertEquals(listOf("P-1" to 5_000.0), outstanding(gupta, entries))
    }

    @Test fun theTotalOwedIsTheSameEitherWay() {
        val against = listOf(older, s216, payment(500.0, against = s216.id))
        val notAgainst = listOf(older, s216, payment(500.0, against = null))
        assertEquals(
            outstanding(anil, notAgainst).sumOf { it.second },
            outstanding(anil, against).sumOf { it.second },
            0.001,
        )
    }
}
