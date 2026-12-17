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
     * What the person saving has said so far: the discount as typed (null: the draft's own; the draft's discount also
     * holds redeemed loyalty points), whether the owner already agreed to go over the credit limit, and whether the
     * owner is using the app (only the owner may go over a credit limit).
     */
    data class Asked(val typedDiscount: Double? = null, val creditAgreed: Boolean = false, val isOwner: Boolean = true)

    /**
     * @param shop lookups and stock / balance totals of the shop
     * @param settings the shop's settings (negative-stock rule)
     * @param draft the bill as it would be saved
     * @param editing the saved bill being changed, or null for a new one
     * @param source the order / challan this bill is made from, if any
     */
    fun check(
        shop: ShopQueries,
        settings: Settings,
        draft: Entry,
        editing: Entry?,
        source: Entry?,
        asked: Asked = Asked(),
    ): Result = Check(shop, settings, draft, editing, source, asked).result()

    /** One bill checked: each rule in turn, and the first that isn't met decides. */
    private class Check(
        private val shop: ShopQueries,
        private val settings: Settings,
        private val draft: Entry,
        private val editing: Entry?,
        private val source: Entry?,
        private val asked: Asked,
    ) {
        private val type = draft.type

        fun result(): Result {
            if (type.noItems) return amountOnly() ?: Result.Ok
            val rules = listOf(
                ::lines,
                ::returns,
                ::archived,
                ::amounts,
                ::due,
                ::serials,
                ::credit,
                ::transfer,
                ::batches,
                ::stock,
            )
            return rules.firstNotNullOfOrNull { it() } ?: Result.Ok
        }

        /** Payments, receipts, expenses and transfers between accounts: no items, only an amount. */
        private fun amountOnly(): Result? = when {
            type.isPayment && draft.partyId == null -> Result.Stop(t("Select a party"))

            draft.paid <= Paise.ZERO -> Result.Stop(t("Enter amount"))

            type == EntryType.CONTRA && draft.accountId == draft.toAccountId ->
                Result.Stop(t("Choose two different accounts"))

            else -> null
        }

        private fun lines(): Result? =
            if (draft.lines.isEmpty()) Result.Stop(t("Please enter quantity for at least 1 item")) else null

        /** A return made from a bill (B7) never takes back more than the bill had, counting earlier returns. */
        private fun returns(): Result? = (source ?: editing?.linkId?.let { shop.entry(it) })?.let { bill ->
            Returns.problem(shop.entries, bill, draft)?.let { Result.Stop(it) }
        }

        /** An archived item can stay on a bill it was already on, but can't be added to one. */
        private fun archived(): Result? {
            val previousIds = ((editing?.lines ?: emptyList()) + (source?.lines ?: emptyList()))
                .map { it.itemId }.toSet()
            val archived = draft.lines.firstOrNull { line ->
                line.itemId !in previousIds && shop.item(line.itemId)?.archived == true
            } ?: return null
            return Result.Stop(t("{0} is archived. Restore it before adding it to a new bill.", archived.name))
        }

        private fun amounts(): Result? {
            val negative = listOf(
                draft.lines.any { it.price < 0 },
                (asked.typedDiscount ?: draft.discount.rupees()) < 0,
                draft.charges < Paise.ZERO,
                draft.paid < Paise.ZERO,
            ).any { it }
            return when {
                negative -> Result.Stop(t("Amounts can't be negative"))

                (type.priceKind == PriceKind.SALE || type.tracksPayment) && draft.billTotal < Paise.of(-0.004) ->
                    Result.Stop(t("Discount is more than the bill amount"))

                else -> null
            }
        }

        /** Money still due must belong to someone, or it silently disappears from the books. */
        private fun due(): Result? {
            if (!type.tracksPayment || draft.partyId != null || abs(draft.due.rupees()) <= 0.004) return null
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

        /** Items sold by serial number / IMEI: one per piece, none twice, and each in stock (or not, when coming in). */
        private fun serials(): Result? {
            if (type.stockSign == 0) return null
            val inThisBill = (editing?.lines ?: emptyList()).flatMap { it.serialList }.toSet()
            return draft.lines.firstNotNullOfOrNull { l ->
                shop.item(l.itemId)?.takeIf { it.trackSerial }?.let { serialProblem(l, it, inThisBill) }
            }
        }

        private fun serialProblem(l: EntryLine, item: Item, inThisBill: Set<String>): Result? {
            val sn = l.serialList
            if (sn.size.toDouble() != l.moved) {
                return Result.Stop(t("{0}: enter {1} serial no. / IMEI (one per piece)", item.name, l.moved.q()))
            }
            if (sn.toSet().size != sn.size) {
                return Result.Stop(t("{0}: the same serial no. is entered twice", item.name))
            }
            return if (type.stockSign < 0) {
                val have = shop.serialsInStock(item.id) + inThisBill
                sn.firstOrNull {
                    it !in have
                }?.let { Result.Stop(t("{0}: serial no. {1} is not in stock", item.name, it)) }
            } else {
                val have = shop.serialsInStock(item.id) - inThisBill
                sn.firstOrNull { it in have }?.let {
                    Result.Stop(t("{0}: serial no. {1} is already in stock", item.name, it))
                }
            }
        }

        private fun credit(): Result? {
            if (type != EntryType.SALE || asked.creditAgreed) return null
            val party = shop.party(draft.partyId)
            val over = shop.overCreditLimit(party, (draft.due - (editing?.due ?: Paise.ZERO)).rupees())
            return when {
                over <= 0.004 -> null
                !asked.isOwner -> Result.Stop(t("Credit limit crossed by {0}. Ask the owner.", money(over)))
                else -> Result.AskCredit(over)
            }
        }

        private fun transfer(): Result? = if (type == EntryType.TRANSFER_OUT && draft.otherStoreId == null) {
            Result.Stop(t("Select the store to transfer to"))
        } else {
            null
        }

        /** Batch-wise items need their batch: typed when coming in, chosen when going out (if any batch is named). */
        private fun batches(): Result? {
            if (type.stockSign == 0) return null
            val missing = draft.lines.filter { l ->
                val item = shop.item(l.itemId) ?: return@filter false
                item.trackBatch && l.batch.isBlank() &&
                    (type.stockSign > 0 || shop.batches(item).any { b -> b.name.isNotBlank() && b.qty > 0 })
            }.map { it.name }
            if (missing.isEmpty()) return null
            return Result.Stop(
                (if (type.stockSign > 0) "Enter batch no. for: " else "Choose a batch for: ") + missing.joinToString(),
            )
        }

        /** Going out of stock: more than there is is refused or asked about, as the shop's setting says. */
        private fun stock(): Result? {
            if (type.stockSign >= 0) return null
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
            return when {
                short.isEmpty() -> null

                type == EntryType.TRANSFER_OUT || settings.blockNegativeStock ->
                    Result.Stop(t("Can't be more than current stock: {0}", short.joinToString()))

                else -> Result.AskStock(short)
            }
        }
    }
}

/**
 * [d] with its grand total rounded to the nearest rupee when the shop rounds ([on]); stock vouchers and money-only
 * entries are left as they are. Half a rupee goes up, as shops round (kotlin.math.round sends 10.50 to 10).
 */
internal fun roundedToRupee(d: Entry, on: Boolean): Entry {
    val stockVoucher = d.type.isTransfer || d.type == EntryType.STOCK_IN || d.type == EntryType.STOCK_OUT
    if (!on || stockVoucher || d.type.noItems) return d
    val raw = d.rawTotal.rupees()
    return d.copy(roundOff = Paise.of(kotlin.math.floor(raw + 0.5) - raw))
}
