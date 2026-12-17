package com.stockbook.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Role
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.newId
import com.stockbook.app.data.repo.BankRepository
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.sortedByName

/** How many items a new bill offers to add with one tap. */
private const val QUICK_ITEMS = 6

/**
 * The bill editor's data: lookups through [shop] (read-only), saving the bill or a stock transfer, matching it to a
 * bank statement line, the next bill number, and who is making it. The bill being typed stays on the screen; the
 * rules a bill must pass are in BillRules.
 */
class EntryEditViewModel(
    val shop: ShopQueries,
    private val entries: EntryRepository,
    private val bank: BankRepository,
    private val policy: () -> AccessPolicy,
) : ViewModel() {
    /** How the bill being made was opened, and what has been typed into it so far. */
    internal class Bill(val start: BillStart, val form: BillForm) {
        /** The bill as it opened (taken once): Back asks first only when the bill differs from it. */
        var opened: Entry? by mutableStateOf(null)
    }

    private var bill: Bill? = null

    /**
     * The bill being made, kept here rather than on the screen: it lives through the phone turning and a visit to
     * another screen (adding a new item or party) and comes back as it was left. Made by [make] the first time.
     */
    internal fun bill(make: () -> Bill): Bill = bill ?: make().also { bill = it }

    /** One id per bill being made: a double tap on Save updates the same bill instead of making two. */
    val newEntryId: String = newId()

    /** The name stored as "made by" on a new bill ("" for the owner). */
    val userName: String get() = policy().userName
    val userId: String get() = policy().userId

    /** The owner is using the app (only the owner may go over a party's credit limit). */
    val isOwner: Boolean get() = policy().role == Role.OWNER

    /** May see purchase costs (and so the profit on a bill being made). */
    val canSeeCost: Boolean get() = policy().canSeeCost

    fun nextNumber(type: EntryType): Int = entries.nextNumber(type)

    /** The number a new bill would get, as shown in the bar (e.g. "GM/25-26/14"). */
    fun nextNumberStr(type: EntryType, date: Long, proforma: Boolean = false): String =
        entries.nextNumberStr(type, date, proforma)

    /** Saves the bill, or both halves of a new stock transfer. False if refused (the reason is shown on screen). */
    fun save(draft: Entry, transfer: Boolean): Boolean =
        (if (transfer) entries.saveTransfer(draft) else entries.save(draft)).ok

    /**
     * Up to [n] items of [storeId] to offer on a new bill: the ones used most on this kind of bill in the last 30
     * days, then the rest by name.
     */
    fun quickItems(storeId: String, type: EntryType, n: Int = QUICK_ITEMS): List<Item> {
        val asked = Triple(shop.dataRevision, storeId, type)
        if (quickFor != asked) {
            quick = findQuickItems(storeId, type)
            quickFor = asked
        }
        return quick.take(n)
    }

    private var quickFor: Triple<Int, String, EntryType>? = null
    private var quick: List<Item> = emptyList()

    private fun findQuickItems(storeId: String, type: EntryType): List<Item> {
        val since = shop.now() - 30 * 86_400_000L
        val used = shop.storeEntries().filter { it.type == type && it.date >= since }
            .flatMap { e -> e.lines.map { it.itemId } }.groupingBy { it }.eachCount()
        return shop.items.filter { it.storeId == storeId && !it.archived }.sortedByName { it.name }
            .sortedByDescending { used[it.id] ?: 0 }.take(QUICK_ITEMS)
    }

    /** Ticks off the bank statement line this bill was made for. */
    fun matchBankLine(lineId: String, entryId: String) = bank.match(lineId, entryId)
}
