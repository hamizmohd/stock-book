package com.stockbook.app.data

import com.stockbook.app.data.ledger.ShopQueries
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
     * @param shop lookups and stock / balance totals of the shop
     * @param settings the shop's settings (negative-stock rule)
     * @param draft the bill as it would be saved
     * @param editing the saved bill being changed, or null for a new one
     * @param source the order / challan this bill is made from, if any
     * @param typedDiscount the discount as typed (the draft's discount also holds redeemed loyalty points)
     * @param creditAgreed the owner has already agreed to go over the credit limit
     * @param isOwner the owner is using the app (only the owner may go over a credit limit)
     */
    fun check(
        shop: ShopQueries,
        settings: Settings,
        draft: Entry,
        editing: Entry?,
        source: Entry?,
        typedDiscount: Double = draft.discount.rupees(),
        creditAgreed: Boolean = false,
        isOwner: Boolean = true,
    ): Result {
        val type = draft.type
        val party = shop.party(draft.partyId)
        if (type.noItems) {
            if (type.isPayment && draft.partyId == null) return Result.Stop(t("Select a party"))
            if (draft.paid <= Paise.ZERO) return Result.Stop(t("Enter amount"))
            if (type == EntryType.CONTRA && draft.accountId == draft.toAccountId) {
                return Result.Stop(t("Choose two different accounts"))
            }
            return Result.Ok
        }
        if (draft.lines.isEmpty()) return Result.Stop(t("Please enter quantity for at least 1 item"))
        // A return made from a bill (B7) never takes back more than the bill had, counting earlier returns.
        (source ?: editing?.linkId?.let { shop.entry(it) })?.let { bill ->
            Returns.problem(shop.entries, bill, draft)?.let { return Result.Stop(it) }
        }
        val previousIds = ((editing?.lines ?: emptyList()) + (source?.lines ?: emptyList()))
            .map { it.itemId }.toSet()
        val archived = draft.lines.firstOrNull { line ->
            line.itemId !in previousIds && shop.item(line.itemId)?.archived == true
        }
        if (archived != null) {
            return Result.Stop(t("{0} is archived. Restore it before adding it to a new bill.", archived.name))
        }
        if (draft.lines.any { it.price < 0 } || typedDiscount < 0 || draft.charges < Paise.ZERO ||
            draft.paid < Paise.ZERO
        ) {
            return Result.Stop(t("Amounts can't be negative"))
        }
        if ((type.priceKind == PriceKind.SALE || type.tracksPayment) && draft.billTotal < Paise.of(-0.004)) {
            return Result.Stop(t("Discount is more than the bill amount"))
        }
        // Money still due must belong to someone, or it silently disappears from the books.
        if (type.tracksPayment && draft.partyId == null && abs(draft.due.rupees()) > 0.004) {
            return Result.Stop(
                t(
                    if (draft.due > Paise.ZERO) {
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
                val item = shop.item(l.itemId) ?: continue
                if (!item.trackSerial) continue
                val sn = l.serialList
                if (sn.size.toDouble() != l.moved) {
                    return Result.Stop(t("{0}: enter {1} serial no. / IMEI (one per piece)", item.name, l.moved.q()))
                }
                if (sn.toSet().size != sn.size) {
                    return Result.Stop(t("{0}: the same serial no. is entered twice", item.name))
                }
                if (type.stockSign < 0) {
                    val have = shop.serialsInStock(item.id) + inThisBill
                    sn.firstOrNull {
                        it !in have
                    }?.let { return Result.Stop(t("{0}: serial no. {1} is not in stock", item.name, it)) }
                } else {
                    val have = shop.serialsInStock(item.id) - inThisBill
                    sn.firstOrNull {
                        it in have
                    }?.let { return Result.Stop(t("{0}: serial no. {1} is already in stock", item.name, it)) }
                }
            }
        }
        if (type == EntryType.SALE && !creditAgreed) {
            val over = shop.overCreditLimit(party, (draft.due - (editing?.due ?: Paise.ZERO)).rupees())
            if (over > 0.004) {
                if (!isOwner) return Result.Stop(t("Credit limit crossed by {0}. Ask the owner.", money(over)))
                return Result.AskCredit(over)
            }
        }
        if (type == EntryType.TRANSFER_OUT && draft.otherStoreId == null) {
            return Result.Stop(t("Select the store to transfer to"))
        }
        if (type.stockSign != 0) {
            val missing = draft.lines.filter { l ->
                val item = shop.item(l.itemId) ?: return@filter false
                item.trackBatch && l.batch.isBlank() &&
                    (type.stockSign > 0 || shop.batches(item).any { b -> b.name.isNotBlank() && b.qty > 0 })
            }.map { it.name }
            if (missing.isNotEmpty()) {
                return Result.Stop(
                    (if (type.stockSign > 0) "Enter batch no. for: " else "Choose a batch for: ") +
                        missing.joinToString(),
                )
            }
        }
        if (type.stockSign < 0) {
            val stock = shop.stockMap()
            // Quantities already out of stock for this bill: the entry being edited, or the challan being billed.
            val already =
                (editing?.lines ?: emptyList()) +
                    (if (source?.type == EntryType.DELIVERY_CHALLAN) source.lines else emptyList())
            val old = already.groupBy { it.itemId }.mapValues { e -> e.value.sumOf { it.moved } }
            val short = draft.lines.groupBy { it.itemId }.mapNotNull { (id, ls) ->
                val avail = (stock[id] ?: 0.0) + (old[id] ?: 0.0)
                if (ls.sumOf { it.moved } > avail + 1e-9) "${ls.first().name} (available ${avail.q()})" else null
            }
            if (short.isNotEmpty()) {
                if (type == EntryType.TRANSFER_OUT || settings.blockNegativeStock) {
                    return Result.Stop(t("Can't be more than current stock: {0}", short.joinToString()))
                }
                return Result.AskStock(short)
            }
        }
        return Result.Ok
    }
}
