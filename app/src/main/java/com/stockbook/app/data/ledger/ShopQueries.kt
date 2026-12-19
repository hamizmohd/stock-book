package com.stockbook.app.data.ledger

import com.stockbook.app.data.Account
import com.stockbook.app.data.Audit
import com.stockbook.app.data.BankLine
import com.stockbook.app.data.Category
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PriceList
import com.stockbook.app.data.Settings
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Staff
import com.stockbook.app.data.Store
import com.stockbook.app.data.sumOfPaise
import com.stockbook.app.data.toPaise
import java.util.concurrent.ConcurrentHashMap

/**
 * Read-only questions about the shop: records by id, bills grouped by store, party and item, and the totals
 * (stock, batches, serials, balances, average cost, points), each worked out once per data revision
 * ([revision] moves on every change). Screens and reports read the shop through it; only repositories change it.
 */
class ShopQueries(
    private val state: ShopState,
    private val revision: () -> Int,
    private val wallClock: () -> Long = System::currentTimeMillis,
) {
    // ---------- the records, read-only ----------

    val stores: List<Store> get() = state.stores
    val categories: List<Category> get() = state.categories
    val items: List<Item> get() = state.items
    val parties: List<Party> get() = state.parties
    val entries: List<Entry> get() = state.entries
    fun entriesSnapshot(): List<Entry> = state.entriesSnapshot()
    val accounts: List<Account> get() = state.accounts
    val staff: List<Staff> get() = state.staff
    val bankLines: List<BankLine> get() = state.bankLines
    val priceLists: List<PriceList> get() = state.priceLists
    val audits: List<Audit> get() = state.audits
    val settings: Settings get() = state.settings

    /** Moves on every change to the data: work that depends on the data is redone when it moves. */
    val dataRevision: Int get() = revision()

    /** The store the app is showing. */
    val currentStore: Store get() = state.stores.firstOrNull { it.id == state.settings.currentStoreId }
        ?: state.stores.first()

    val storeId: String get() = currentStore.id

    /** The phone's own clock (reports use it for "today"). */
    fun now(): Long = wallClock()

    /** Bank lines already matched to a bill. */
    fun reconciledIds(): Set<String> = state.bankLines.mapNotNull { it.entryId }.toHashSet()

    // ---------- cached totals ----------

    /** A value computed once per data revision. */
    private class Memo<T>(val f: () -> T) {
        private var at = -1
        private var value: Any? = null

        @Synchronized fun clear() {
            at = -1
            value = null
        }

        // Reports are built off the main thread while screens read the same totals on it.
        @Suppress("UNCHECKED_CAST")
        @Synchronized
        fun get(rev: Int): T {
            if (at != rev) {
                value = f()
                at = rev
            }
            return value as T
        }
    }

    /** Like [Memo], for a value per record (a party's unpaid bills): each worked out once per data revision. */
    private class KeyMemo<T : Any> {
        private var at = -1
        private var values = ConcurrentHashMap<String, T>()

        @Synchronized fun clear() {
            at = -1
            values = ConcurrentHashMap()
        }

        fun get(key: String, rev: Int, f: () -> T): T {
            val map = synchronized(this) {
                if (at != rev) {
                    values = ConcurrentHashMap()
                    at = rev
                }
                values
            }
            return map[key] ?: f().also { map[key] = it }
        }
    }

    // Bills grouped by store, party and item. Walking every bill for each party or item made screens freeze
    // with a year of data (300 parties × 36,000 bills on the home screen alone); one walk per change is enough.
    private val byStoreMemo = Memo { state.entries.groupBy { it.storeId } }
    private val byPartyMemo = Memo {
        val m = HashMap<String, ArrayList<Entry>>()
        state.entries.forEach { e -> e.partyId?.let { m.getOrPut(it) { ArrayList() }.add(e) } }
        m as Map<String, List<Entry>>
    }
    private val byItemMemo = Memo {
        val m = HashMap<String, ArrayList<Entry>>()
        state.entries.forEach { e ->
            var last: String? = null
            e.lines.forEach { l ->
                if (l.itemId != last) {
                    val list = m.getOrPut(l.itemId) { ArrayList() }
                    if (list.lastOrNull() !== e) {
                        list.add(e)
                    }
                    last = l.itemId
                }
            }
        }
        m as Map<String, List<Entry>>
    }

    /** Release references to closed-shop bills before another large shop is loaded. */
    internal fun releaseBillLists() {
        byStoreMemo.clear()
        byPartyMemo.clear()
        byItemMemo.clear()
        outstandingMemo.clear()
    }

    /** Price for [item] on a sale to [party]: party's price list, then wholesale price, then sale price. */
    fun salePriceFor(item: Item, party: Party?): Double {
        party?.priceListId?.let { pl ->
            state.priceLists.firstOrNull { it.id == pl }?.prices?.get(item.id)?.let {
                if (it > 0) {
                    return it
                }
            }
        }
        return if (party?.wholesale == true && item.wholesalePrice > 0) item.wholesalePrice else item.salePrice
    }

    // ---------- credit limit & loyalty ----------

    /** How far a new due amount would take the party over its credit limit (0 = within limit or no limit). */
    fun overCreditLimit(p: Party?, extraDue: Double): Double {
        if (p == null || p.creditLimit.v <= 0) return 0.0
        return (partyBalance(p) + extraDue - p.creditLimit.rupees()).coerceAtLeast(0.0)
    }

    private val pointsMemo = Memo { Totals.points(state.entries, state.settings.pointsPer100) }

    /** Loyalty points a customer has (whole points). [except] leaves out one bill (when editing it). */
    fun points(p: Party?, except: Entry? = null): Double {
        if (p == null || !state.settings.loyalty) return 0.0
        var v = pointsMemo.get(revision())[p.id] ?: 0.0
        if (except != null && except.partyId == p.id) {
            v -= Totals.pointsEarned(except, state.settings.pointsPer100)
            v += except.pointsUsed
        }
        return kotlin.math.floor(v + 1e-9).coerceAtLeast(0.0)
    }

    // ---------- serial numbers ----------

    private val serialMemo = Memo { Totals.serials(state.entries) }

    /** Serial numbers / IMEIs of an item that are in stock. */
    fun serialsInStock(itemId: String): Set<String> = serialMemo.get(revision())[itemId] ?: emptySet()

    /** Bills that mention a serial number / IMEI (warranty lookups). */
    fun findSerial(q: String): List<Entry> {
        val k = q.trim()
        if (k.length < 3) return emptyList()
        return state.entries.filter { e ->
            e.lines.any { l -> l.serialList.any { it.contains(k, true) } }
        }.sortedByDescending { it.date }
    }

    // ---------- reorder ----------

    data class Reorder(
        val item: Item,
        val stock: Double,
        val soldPerDay: Double,
        val daysLeft: Double,
        val suggest: Double,
    )

    /** Items that will run out soon, from the last [days] days of sales; suggests enough for [cover] days. */
    fun reorderList(days: Int = 30, cover: Int = 30): List<Reorder> {
        val sold = soldSince(System.currentTimeMillis() - days * 86_400_000L)
        val st = stockMap()
        return storeItems().mapNotNull { i ->
            val perDay = ((sold[i.id] ?: 0.0) / days).coerceAtLeast(0.0)
            val stock = st[i.id] ?: 0.0
            val need = maxOf(perDay * cover, i.lowStock * 2) - stock
            val daysLeft = if (perDay > 0) stock / perDay else Double.MAX_VALUE
            val runningLow = daysLeft < 14 || stock <= i.lowStock
            if (need > 0.0001 && runningLow) Reorder(i, stock, perDay, daysLeft, kotlin.math.ceil(need)) else null
        }.sortedBy { it.daysLeft }
    }

    /** How much of each item left this store since [since]: sold, issued or sent on a challan, less returns. */
    private fun soldSince(since: Long): Map<String, Double> {
        val sold = HashMap<String, Double>()
        state.entries.filter { it.date >= since && it.storeId == storeId }.forEach { e ->
            val sign = when (e.type) {
                EntryType.SALE, EntryType.STOCK_OUT, EntryType.DELIVERY_CHALLAN -> 1.0
                EntryType.SALES_RETURN -> -1.0
                else -> return@forEach
            }
            e.lines.forEach { sold[it.itemId] = (sold[it.itemId] ?: 0.0) + sign * it.moved }
        }
        return sold
    }

    // ---------- queries ----------

    /**
     * Finds a record by id without walking the whole list. Lists and reports ask for the item or party of every row,
     * so with thousands of bills a walk per row made screens slow. The positions are rebuilt when the data changes;
     * every hit is checked against the list itself and a miss falls back to a walk, so an answer is never stale.
     */
    private class Index<T>(private val list: List<T>, private val idOf: (T) -> String) {
        private var at = -1
        private var size = -1
        private var pos = HashMap<String, Int>()

        @Synchronized fun get(id: String?, rev: Int): T? {
            if (id.isNullOrEmpty()) return null
            if (at != rev || size != list.size) {
                val m = HashMap<String, Int>(list.size * 2)
                list.forEachIndexed { i, v -> m.putIfAbsent(idOf(v), i) }
                pos = m
                at = rev
                size = list.size
            }
            pos[id]?.let { i -> list.getOrNull(i)?.takeIf { idOf(it) == id }?.let { return it } }
            return list.firstOrNull { idOf(it) == id }
        }
    }

    private val itemIndex = Index(state.items) { it.id }
    private val partyIndex = Index(state.parties) { it.id }
    private val entryIndex = Index(state.entries) { it.id }
    private val categoryIndex = Index(state.categories) { it.id }

    fun item(id: String?): Item? = itemIndex.get(id, revision())
    fun party(id: String?): Party? = partyIndex.get(id, revision())
    fun entry(id: String?): Entry? = entryIndex.get(id, revision())
    fun store(id: String?): Store? = state.stores.firstOrNull { it.id == id }
    fun category(id: String?): Category? = categoryIndex.get(id, revision())

    private val stockMemo = Memo { Totals.stock(state.items, state.entries) }

    /** Current stock for every item (primary units). Cached until the next change. */
    fun stockMap(): Map<String, Double> = stockMemo.get(revision())

    fun stockOf(itemId: String): Double = stockMap()[itemId] ?: 0.0

    private val batchMemo = Memo { Totals.batches(state.items, state.entries) }

    /** Batch-wise stock of an item, earliest expiry first (FEFO). Batches without expiry come last. */
    fun batches(item: Item): List<Batch> = batchMemo.get(revision())[item.id] ?: emptyList()

    /** Batches in stock in the current store that expire before now + [days] (expired ones included). */
    fun expiringBatches(days: Int): List<Pair<Item, Batch>> {
        val limit = System.currentTimeMillis() + days * 86_400_000L
        return storeItems().filter { it.trackBatch }.flatMap { i ->
            batches(i).filter { it.qty > 0.0001 && it.expiry in 1..limit }.map { i to it }
        }.sortedBy { it.second.expiry }
    }

    fun partyBalance(p: Party): Double = partyBalances()[p.id] ?: p.openingBalance.rupees()

    /** What [p] owed just before [bill] (shown on the bill with the total due after it). */
    fun balanceBefore(p: Party, bill: Entry): Double = Totals.balanceBefore(p, bill, partyEntries(p.id))

    /**
     * For a sale or purchase bill with a party, when the setting is on and there was something owed before: the
     * previous balance, the total due with this bill (both as on the bill's date) and the balance today, as the bill's
     * reader sees them (what the customer owes for a sale, what the shop owes for a purchase; below zero is an
     * advance). Null otherwise.
     */
    fun billBalance(e: Entry): BillBalance? {
        if (!settings.showBalanceOnBill || (e.type != EntryType.SALE && e.type != EntryType.PURCHASE)) return null
        val p = party(e.partyId) ?: return null
        val before = balanceBefore(p, e) * e.type.partySign
        if (kotlin.math.abs(before) < 0.005) return null
        return BillBalance(before, before + e.due.rupees(), partyBalance(p) * e.type.partySign)
    }

    /**
     * How much of what was left due on bill [e] has been paid (or settled by a return) since: its due less what is
     * still due on it. 0 for a bill without a party or one that doesn't take payment.
     */
    fun paidLater(e: Entry): Double {
        if (!e.type.tracksPayment) return 0.0
        val p = party(e.partyId) ?: return 0.0
        val still = outstandingOn(p, e.id)
        return (e.due.rupees() - still).coerceAtLeast(0.0)
    }

    // Added up in whole paise; see Totals.partyBalances.
    private val partyMemo = Memo { Totals.partyBalances(state.parties, state.entries) }

    fun partyBalances(): Map<String, Double> = partyMemo.get(revision())

    private val avgMemo = Memo { Totals.averageCost(state.items, state.entries) }

    /** Weighted average purchase cost per primary unit (opening stock valued at purchase price). */
    fun avgCostMap(): Map<String, Double> = avgMemo.get(revision())

    /** Gross profit on sales (minus sales returns) using average purchase cost. */
    // Cost at average price is not a whole-paise amount, so the total is rounded to paise once at the end.
    fun profit(list: List<Entry>, avg: Map<String, Double> = avgCostMap()): Double = toPaise(
        list.sumOf { e ->
            val sign = when (e.type) {
                EntryType.SALE -> 1.0
                EntryType.SALES_RETURN -> -1.0
                else -> 0.0
            }
            if (sign ==
                0.0
            ) {
                0.0
            } else {
                sign *
                    (e.lines.sumOf { l -> l.amount.rupees() - (avg[l.itemId] ?: 0.0) * l.moved } - e.discount.rupees())
            }
        },
    ) / 100.0

    /** Net profit = gross profit + other income - expenses. */
    fun netProfit(list: List<Entry>, avg: Map<String, Double> = avgCostMap()): Double = (
        Paise.of(profit(list, avg)) + list.filter { it.type == EntryType.INCOME }.sumOfPaise { it.paid } -
            list.filter { it.type == EntryType.EXPENSE }.sumOfPaise { it.paid }
        ).rupees()

    fun account(id: String?): Account? = state.accounts.firstOrNull { it.id == id }

    /**
     * A bill line's HSN code: the one saved with the line (T3, a saved bill never changes), or for a line saved before
     * lines kept it, the item's code today.
     */
    fun lineHsn(l: EntryLine): String = l.hsn.ifBlank { item(l.itemId)?.hsn.orEmpty() }

    /** Movement of one entry for one account (+ in, - out). */
    fun accountDelta(e: Entry, accountId: String): Double = when {
        e.type == EntryType.CONTRA && e.accountId == accountId -> -e.paid.rupees()
        e.type == EntryType.CONTRA && e.toAccountId == accountId -> e.paid.rupees()
        e.type != EntryType.CONTRA && e.accountId == accountId -> e.cashDelta.rupees()
        else -> 0.0
    }

    private val accountMemo = Memo { Totals.accountBalances(state.accounts, state.entries) }

    fun accountBalance(a: Account): Double = accountMemo.get(revision())[a.id] ?: a.openingBalance.rupees()

    /**
     * Bills of a party that are still unpaid, newest payments settling the oldest bills first.
     * Returns pairs of (bill, amount still outstanding).
     */
    fun outstandingBills(p: Party): List<Pair<Entry, Double>> = outstanding(p).bills

    /** What is still unpaid on bill [billId] of [p] (0 when it is settled). */
    fun outstandingOn(p: Party, billId: String): Double = outstanding(p).byBill[billId] ?: 0.0

    /** A party's unpaid bills, oldest first, and the same by bill id (every row of a list of bills asks). */
    private class Outstanding(val bills: List<Pair<Entry, Double>>) {
        val byBill: Map<String, Double> = bills.associate { (bill, left) -> bill.id to left }
    }

    private val outstandingMemo = KeyMemo<Outstanding>()

    private fun outstanding(p: Party): Outstanding = outstandingMemo.get(p.id, revision()) {
        Outstanding(Totals.outstandingBills(partyBalance(p), partyEntries(p.id)))
    }

    fun isInterState(p: Party?): Boolean = p != null && p.state.isNotBlank() && state.settings.state.isNotBlank() &&
        !p.state.equals(state.settings.state, true)

    fun storeItems(): List<Item> = state.items.filter { it.storeId == storeId }

    fun storeEntries(): List<Entry> = byStoreMemo.get(revision())[storeId] ?: emptyList()

    fun partyEntries(partyId: String): List<Entry> = byPartyMemo.get(revision())[partyId] ?: emptyList()

    fun itemEntries(itemId: String): List<Entry> = byItemMemo.get(revision())[itemId] ?: emptyList()

    /**
     * What item [itemId] was billed at before, on sale bills ([sale]) or purchase bills: the newest prices (up to [n]
     * different ones, newest first) and the newest one for [partyId]. Prices are per primary unit, before tax and
     * line discount, as bills store them. The bill being edited ([except]) is left out.
     */
    fun pastPrices(itemId: String, sale: Boolean, partyId: String?, except: String? = null, n: Int = 5): PastPrices {
        val type = if (sale) EntryType.SALE else EntryType.PURCHASE
        val bills = itemEntries(itemId).filter { it.type == type && it.id != except }
            .sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt })
        fun priceOn(e: Entry): PastPrice? =
            e.lines.firstOrNull { it.itemId == itemId && it.price > 0 }?.let { PastPrice(it.price, e.date, e.partyId) }
        val forParty = partyId?.let { p -> bills.firstOrNull { it.partyId == p }?.let(::priceOn) }
        val recent = bills.asSequence().mapNotNull(::priceOn).distinctBy { it.price }.take(n).toList()
        return PastPrices(forParty, recent)
    }

    /**
     * The profit a sale with these [lines] and bill [discount] makes at average purchase cost (as the profit report
     * counts it). [BillProfit.costKnown] is false when an item has no purchase cost yet, so the profit is too high.
     */
    fun billProfit(lines: List<EntryLine>, discount: Double, avg: Map<String, Double> = avgCostMap()): BillProfit {
        val cost = lines.sumOf { (avg[it.itemId] ?: 0.0) * it.moved }
        val sales = lines.sumOf { it.amount.rupees() }
        val known = lines.all { (avg[it.itemId] ?: 0.0) > 0 }
        return BillProfit(toPaise(sales - cost - discount) / 100.0, sales - discount, known)
    }

    /**
     * Adds up stock, balances and the grouped bill lists once, before the first screen is drawn. With a year of
     * bills this takes a few seconds: the app start calls it on a background thread so the loading spinner keeps
     * turning instead of the screen freezing.
     */
    fun warmUp() {
        stockMap()
        avgCostMap()
        partyBalances()
        accountMemo.get(revision())
        pointsMemo.get(revision())
        byStoreMemo.get(revision())
        byPartyMemo.get(revision())
    }
}

/**
 * A bill's party balance ([ShopQueries.billBalance]): owed before the bill and in all with it, as on the bill's date,
 * and owed today. They differ once anything was paid, returned or billed after it.
 */
data class BillBalance(val before: Double, val total: Double, val now: Double) {
    /** The bill's total no longer matches today's balance: show its date, and today's balance too. */
    val changed: Boolean get() = kotlin.math.abs(now - total) > 0.004
}

/** A price an item was billed at: per primary unit, before tax and line discount, on [date], to or from [partyId]. */
class PastPrice(val price: Double, val date: Long, val partyId: String?)

/** An item's earlier prices ([ShopQueries.pastPrices]): the newest for the bill's party, and the newest ones. */
class PastPrices(val forParty: PastPrice?, val recent: List<PastPrice>)

/** Profit of a sale being made ([ShopQueries.billProfit]): [amount] on sales of [sales], before tax. */
class BillProfit(val amount: Double, val sales: Double, val costKnown: Boolean) {
    /** Profit as a share of the sale, in percent (0 for an empty bill). */
    val percent: Double get() = if (sales > 0) amount * 100 / sales else 0.0
}
