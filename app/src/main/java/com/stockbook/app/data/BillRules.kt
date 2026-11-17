package com.stockbook.app.data

import com.stockbook.app.util.money
import com.stockbook.app.util.q
import com.stockbook.app.util.t
import kotlin.math.abs

/**
 * The rules a bill must pass before it is saved: amounts, party, serial numbers, credit limit, batches and stock.
 * Kept apart from the bill screen so the rules can be tested on their own and are the same wherever a bill is saved from.
 */
object BillRules {
    sealed class Result {
        /** The bill may be saved. */
        object Ok : Result()

        /** The bill can't be saved; [message] says what to correct. */
        data class Stop(val message: String) : Result()

        /** The party would go [over] its credit limit: the owner must agree first. */
        data class AskCredit(val over: Double) : Result()

        /** These items would go below zero stock: the user must agree first. */
        data class AskStock(val short: List<String>) : Result()
    }

    /**
     * @param draft the bill as it would be saved
     * @param editing the saved bill being changed, or null for a new one
     * @param source the order / challan this bill is made from, if any
     * @param typedDiscount the discount as typed (the draft's discount also holds redeemed loyalty points)
     * @param creditAgreed the owner has already agreed to go over the credit limit
     */
    fun check(
        draft: Entry,
        editing: Entry?,
        source: Entry?,
        typedDiscount: Double = draft.discount,
        creditAgreed: Boolean = false,
    ): Result {
        val type = draft.type
        val party = Db.party(draft.partyId)
        if (type.noItems) {
            if (type.isPayment && draft.partyId == null) return Result.Stop(t("Select a party"))
            if (draft.paid <= 0) return Result.Stop(t("Enter amount"))
            if (type == EntryType.CONTRA &&
                draft.accountId == draft.toAccountId
            ) {
                return Result.Stop(t("Choose two different accounts"))
            }
            return Result.Ok
        }
        if (draft.lines.isEmpty()) return Result.Stop(t("Please enter quantity for at least 1 item"))
        if (draft.lines.any { it.price < 0 } || typedDiscount < 0 || draft.charges < 0 ||
            draft.paid < 0
        ) {
            return Result.Stop(t("Amounts can't be negative"))
        }
        if ((type.priceKind == PriceKind.SALE || type.tracksPayment) &&
            draft.billTotal < -0.004
        ) {
            return Result.Stop(t("Discount is more than the bill amount"))
        }
        // Money still due must belong to someone, or it silently disappears from the books.
        if (type.tracksPayment && draft.partyId == null && abs(draft.due) > 0.004) {
            return Result.Stop(
                t(
                    if (draft.due >
                        0
                    ) {
                        "Select a party to keep the balance due, or take full payment"
                    } else {
                        "Paid more than the bill. Select a party or correct the amount"
                    },
                ),
            )
        }

        if (type.stockSign != 0) {
            val inThisBill = (editing?.lines ?: emptyList()).flatMap { it.serialList }.toSet()
            for (l in draft.lines) {
                val item = Db.item(l.itemId) ?: continue
                if (!item.trackSerial) continue
                val sn = l.serialList
                if (sn.size.toDouble() !=
                    l.qty
                ) {
                    return Result.Stop(t("{0}: enter {1} serial no. / IMEI (one per piece)", item.name, l.qty.q()))
                }
                if (sn.toSet().size !=
                    sn.size
                ) {
                    return Result.Stop(t("{0}: the same serial no. is entered twice", item.name))
                }
                if (type.stockSign < 0) {
                    val have = Db.serialsInStock(item.id) + inThisBill
                    sn.firstOrNull {
                        it !in have
                    }?.let { return Result.Stop(t("{0}: serial no. {1} is not in stock", item.name, it)) }
                } else {
                    val have = Db.serialsInStock(item.id) - inThisBill
                    sn.firstOrNull {
                        it in have
                    }?.let { return Result.Stop(t("{0}: serial no. {1} is already in stock", item.name, it)) }
                }
            }
        }
        if (type == EntryType.SALE && !creditAgreed) {
            val over = Db.overCreditLimit(party, draft.due - (editing?.due ?: 0.0))
            if (over > 0.004) {
                if (!Session.isOwner) return Result.Stop(t("Credit limit crossed by {0}. Ask the owner.", money(over)))
                return Result.AskCredit(over)
            }
        }
        if (type == EntryType.TRANSFER_OUT &&
            draft.otherStoreId == null
        ) {
            return Result.Stop(t("Select the store to transfer to"))
        }
        if (type.stockSign != 0) {
            val missing = draft.lines.filter { l ->
                val item = Db.item(l.itemId) ?: return@filter false
                item.trackBatch && l.batch.isBlank() &&
                    (type.stockSign > 0 || Db.batches(item).any { b -> b.name.isNotBlank() && b.qty > 0 })
            }.map { it.name }
            if (missing.isNotEmpty()) {
                return Result.Stop(
                    (if (type.stockSign > 0) "Enter batch no. for: " else "Choose a batch for: ") +
                        missing.joinToString(),
                )
            }
        }
        if (type.stockSign < 0) {
            val stock = Db.stockMap()
            // Quantities already out of stock for this bill: the entry being edited, or the challan being billed.
            val already =
                (editing?.lines ?: emptyList()) +
                    (if (source?.type == EntryType.DELIVERY_CHALLAN) source.lines else emptyList())
            val old = already.groupBy { it.itemId }.mapValues { e -> e.value.sumOf { it.qty } }
            val short = draft.lines.groupBy { it.itemId }.mapNotNull { (id, ls) ->
                val avail = (stock[id] ?: 0.0) + (old[id] ?: 0.0)
                if (ls.sumOf { it.qty } > avail + 1e-9) "${ls.first().name} (available ${avail.q()})" else null
            }
            if (short.isNotEmpty()) {
                if (type == EntryType.TRANSFER_OUT ||
                    Db.settings.blockNegativeStock
                ) {
                    return Result.Stop(t("Can't be more than current stock: {0}", short.joinToString()))
                }
                return Result.AskStock(short)
            }
        }
        return Result.Ok
    }
}
