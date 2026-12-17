package com.stockbook.app.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.Audit
import com.stockbook.app.data.Item
import com.stockbook.app.data.ItemSearch
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.PriceList
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.repo.PartyRepository
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.Labels
import com.stockbook.app.util.num
import com.stockbook.app.util.sortedByName

// ======================= Barcode labels =======================

data class LabelRow(val item: Item, val copies: Int)

data class LabelsUiState(
    val query: String,
    val showPrice: Boolean,
    val rows: List<LabelRow>,
    val total: Int,
    /** The paper, and what the labels show besides name and barcode. */
    val options: Labels.Options = Labels.Options(),
    /** How many pages (sheets, or labels on a roll) the chosen labels take. */
    val pages: Int = 1,
)

sealed interface LabelsEvent {
    data class Search(val text: String) : LabelsEvent

    data class ShowPrice(val on: Boolean) : LabelsEvent

    data class ShowMrp(val on: Boolean) : LabelsEvent

    data class ShowShop(val on: Boolean) : LabelsEvent

    /** The label paper (remembered for next time). */
    data class Paper(val layout: Labels.Layout) : LabelsEvent

    data class SetCopies(val itemId: String, val copies: Int) : LabelsEvent

    /** As many labels as pieces in stock (at least one) for every item shown. */
    data object OnePerPiece : LabelsEvent

    data object OneEach : LabelsEvent

    data object Clear : LabelsEvent
}

/** Choosing items and how many barcode labels of each. */
class LabelsViewModel(
    private val shop: ShopQueries,
    private val items: ItemRepository,
    private val settings: SettingsRepository? = null,
) : ViewModel() {
    private val copies = mutableStateMapOf<String, Int>()
    private var query by mutableStateOf("")
    private var showPrice by mutableStateOf(true)
    private var showMrp by mutableStateOf(true)
    private var showShop by mutableStateOf(false)
    private var layout by mutableStateOf(
        Labels.Layout.entries.firstOrNull { it.name == shop.settings.labelLayout } ?: Labels.Layout.A4_24,
    )

    private val options: Labels.Options
        get() = Labels.Options(layout, showPrice, showMrp, if (showShop) shop.settings.businessName else "")

    /** The items found, A to Z: worked out again for a new search or a changed item, not for each label counted. */
    private val shown by derivedStateOf {
        shop.storeItems().filter(ItemSearch.Query(query)::matches).sortedByName { it.name }
    }

    val state: LabelsUiState
        get() {
            val total = copies.values.sum()
            return LabelsUiState(
                query,
                showPrice,
                shown.map { LabelRow(it, copies[it.id] ?: 0) },
                total,
                options,
                Labels.pages(total, layout),
            )
        }

    /** A Bluetooth receipt printer is chosen (Settings → Thermal Printer), so labels can print on it. */
    val printerSet: Boolean get() = shop.settings.printerAddress.isNotBlank()

    /** The choices the PDF and the Bluetooth printer use. */
    val printOptions: Labels.Options get() = options

    fun onEvent(e: LabelsEvent) {
        when (e) {
            is LabelsEvent.Search -> query = e.text

            is LabelsEvent.ShowPrice -> showPrice = e.on

            is LabelsEvent.ShowMrp -> showMrp = e.on

            is LabelsEvent.ShowShop -> showShop = e.on

            is LabelsEvent.Paper -> {
                layout = e.layout
                settings?.update { it.copy(labelLayout = e.layout.name) }
            }

            is LabelsEvent.SetCopies -> copies[e.itemId] = e.copies.coerceAtLeast(0)

            LabelsEvent.OnePerPiece -> {
                val stock = shop.stockMap()
                shown.forEach { copies[it.id] = maxOf(1, (stock[it.id] ?: 0.0).toInt()) }
            }

            LabelsEvent.OneEach -> shown.forEach { copies[it.id] = 1 }

            LabelsEvent.Clear -> copies.clear()
        }
    }

    /**
     * The items and label counts to print. Items without a barcode get one first (only for staff who may edit
     * items; others are left out). Empty when nothing is chosen.
     */
    fun labelsToPrint(): List<Pair<Item, Int>> {
        val wanted = copies.filterValues { it > 0 }
        val chosen = wanted.keys.mapNotNull(shop::item).sortedByName { it.name }
        // Price tags have no barcode, so an item doesn't need one for them.
        val ready = if (layout.tag) chosen else Labels.ensureBarcodes(items, chosen).filter { it.barcode.isNotBlank() }
        return ready.map { it to (wanted[it.id] ?: 0) }
    }
}

// ======================= Price lists =======================

data class PriceListRow(val list: PriceList, val parties: Int)

/** Price lists for special customers: the list, making one, editing its prices, deleting it. */
class PriceListsViewModel(private val shop: ShopQueries, private val parties: PartyRepository) : ViewModel() {
    val rows: List<PriceListRow>
        get() = shop.priceLists.map { pl -> PriceListRow(pl, shop.parties.count { it.priceListId == pl.id }) }

    val currency: String get() = shop.settings.currency

    /** The items of the current store for the price editor, filtered by [query]. */
    fun editorItems(query: String): List<Item> =
        shop.storeItems().filter(ItemSearch.Query(query)::matches).sortedByName { it.name }

    /** Makes a new, empty price list and returns it (to open its editor). */
    fun create(name: String): PriceList = PriceList(name = name).also { parties.savePriceList(it) }

    /** Saves the typed prices; empty or zero prices mean "normal sale price" and are left out. */
    fun save(pl: PriceList, typed: Map<String, Double>): SaveResult =
        parties.savePriceList(pl.copy(prices = typed.filterValues { it > 0 }))

    fun delete(id: String): SaveResult = parties.deletePriceList(id)

    /** Customers for the price list editor, A to Z, filtered by [query] (name or phone). */
    fun customers(query: String): List<Party> = shop.parties
        .filter { it.type == PartyType.CUSTOMER }
        .filter { query.isBlank() || it.name.contains(query, true) || it.phone.contains(query.trim()) }
        .sortedBy { it.name.lowercase() }

    /** The parties on price list [id] now. */
    fun members(id: String): Set<String> = shop.parties.filter { it.priceListId == id }.map { it.id }.toSet()

    /** The name of price list [id], or null. */
    fun listName(id: String?): String? = shop.priceLists.firstOrNull { it.id == id }?.name

    /** Adds a new customer straight onto price list [listId]. */
    fun addCustomer(name: String, phone: String, listId: String): Party =
        Party(name = name, phone = phone, priceListId = listId).also { parties.save(it) }

    /**
     * Saves the prices and which parties use this list: [members] move onto it (from normal prices or another list),
     * parties no longer ticked go back to normal prices.
     */
    fun save(pl: PriceList, typed: Map<String, Double>, members: Set<String>): SaveResult {
        val saved = save(pl, typed)
        if (saved != SaveResult.Ok) return saved
        val moved = shop.parties.mapNotNull { p ->
            val on = p.id in members
            when {
                on && p.priceListId != pl.id -> p.copy(priceListId = pl.id)
                !on && p.priceListId == pl.id -> p.copy(priceListId = null)
                else -> null
            }
        }
        return parties.saveAll(moved)
    }
}

// ======================= Activity log & recycle bin =======================

data class ActivityUiState(
    /** 0 activity, 1 recycle bin. */
    val tab: Int,
    val query: String,
    /** Newest first, at most 500. */
    val activity: List<Audit>,
    val bin: List<Audit>,
    val canRestore: Boolean,
)

sealed interface ActivityEvent {
    data class SelectTab(val tab: Int) : ActivityEvent

    data class Search(val text: String) : ActivityEvent
}

/** The activity log (searchable) and the recycle bin of deleted bills. */
class ActivityViewModel(
    private val shop: ShopQueries,
    private val audit: AuditRepository,
    private val policy: () -> AccessPolicy,
) : ViewModel() {
    private var tab by mutableIntStateOf(0)
    private var query by mutableStateOf("")

    val state: ActivityUiState
        get() = ActivityUiState(
            tab,
            query,
            shop.audits.filter {
                query.isBlank() || it.summary.contains(query, true) || it.by.contains(query, true)
            }.take(500),
            audit.recycleBin(),
            policy().canDelete,
        )

    fun onEvent(e: ActivityEvent) {
        when (e) {
            is ActivityEvent.SelectTab -> tab = e.tab
            is ActivityEvent.Search -> query = e.text
        }
    }

    /** Can the bill of this log row still be opened? */
    fun billExists(entryId: String): Boolean = shop.entry(entryId) != null

    /** Puts a deleted bill back; false if its party or items are gone. */
    fun restore(a: Audit): Boolean = audit.restoreDeleted(a)
}

// ======================= Stock count (stock-taking) =======================

/**
 * A count as typed, read as numbers are everywhere in the app ("1,200" is 1200, not 1.2): null when nothing is typed,
 * it isn't a number, or it is below zero (a shelf can't hold less than nothing), so it isn't counted.
 */
internal fun countTyped(text: String): Double? {
    val t = text.trim()
    if (t.none { it.isDigit() } || t.startsWith("-")) return null
    val v = num(t)
    // num() gives 0 for what isn't a number ("1-2", "12kg"): that must not count the shelf as empty.
    val saysZero = t.all { !it.isDigit() || Character.digit(it, 10) == 0 }
    return v.takeIf { it > 0 || saysZero }
}

/** One item on the count: the app's stock, what was counted (as typed, blank = not counted yet) and the difference. */
data class CountRow(val item: Item, val inApp: Double, val counted: String) {
    val found: Double? get() = countTyped(counted)
    val diff: Double get() = found?.minus(inApp) ?: 0.0
    val differs: Boolean get() = found != null && kotlin.math.abs(diff) >= 1e-9
}

enum class CountFilter { ALL, NOT_COUNTED, DIFFERENT }

data class StockCountUiState(
    val query: String,
    val filter: CountFilter,
    val rows: List<CountRow>,
    val counted: Int,
    val total: Int,
    /** Items counted over / under the app's stock, and their value at average cost. */
    val more: Int,
    val moreValue: Double,
    val less: Int,
    val lessValue: Double,
    /** Batch- or serial-tracked items left out of the count (adjusted on the item's page). */
    val leftOut: Int,
    val canApply: Boolean,
)

/**
 * Stock-taking (docs/COMPETITORS.md): count the shelf, typing quantities or scanning a piece at a time, see the
 * differences, then make the app's stock match in one step ([com.stockbook.app.data.repo.EntryRepository.applyCount]).
 * The counts are kept in [saved], so a count in progress survives the phone closing the app in the background.
 */
class StockCountViewModel(
    private val shop: ShopQueries,
    private val entries: com.stockbook.app.data.repo.EntryRepository,
    private val policy: () -> AccessPolicy,
    private val saved: androidx.lifecycle.SavedStateHandle,
) : ViewModel() {
    private val counts = mutableStateMapOf<String, String>().apply { putAll(decode(saved[KEY] ?: "")) }
    private var query by mutableStateOf("")
    private var filter by mutableStateOf(CountFilter.ALL)

    /** The items to count, A to Z. */
    private val countable by derivedStateOf {
        shop.storeItems().filter { !it.trackBatch && !it.trackSerial }.sortedByName { it.name }
    }

    val state: StockCountUiState
        get() {
            val stock = shop.stockMap()
            val avg = shop.avgCostMap()
            val all = countable.map { CountRow(it, stock[it.id] ?: 0.0, counts[it.id] ?: "") }
            val search = ItemSearch.Query(query)
            val shown = all.filter {
                search.matches(it.item) &&
                    when (filter) {
                        CountFilter.ALL -> true
                        CountFilter.NOT_COUNTED -> it.found == null
                        CountFilter.DIFFERENT -> it.differs
                    }
            }
            fun value(r: CountRow) = kotlin.math.abs(r.diff) * (avg[r.item.id] ?: r.item.purchasePrice)
            val more = all.filter { it.differs && it.diff > 0 }
            val less = all.filter { it.differs && it.diff < 0 }
            val p = policy()
            return StockCountUiState(
                query, filter, shown, all.count { it.found != null }, all.size,
                more.size, more.sumOf(::value), less.size, less.sumOf(::value),
                shop.storeItems().count { it.trackBatch || it.trackSerial },
                p.canCreate(com.stockbook.app.data.EntryType.STOCK_IN) &&
                    p.canCreate(com.stockbook.app.data.EntryType.STOCK_OUT),
            )
        }

    fun search(text: String) {
        query = text
    }

    fun show(f: CountFilter) {
        filter = f
    }

    fun setCount(itemId: String, text: String) {
        if (text.isBlank()) counts.remove(itemId) else counts[itemId] = text
        keep()
    }

    /** A scanned barcode counts one more piece of its item; returns the item, or null if no counted item has it. */
    fun scanned(code: String): Item? {
        val item = countable.firstOrNull { it.barcode == code.trim() } ?: return null
        val now = counts[item.id]?.let(::countTyped) ?: 0.0
        setCount(item.id, (now + 1).let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() })
        return item
    }

    /** Makes the stock match the count; returns how many bills were saved, or null if not allowed. */
    fun apply(note: String): Int? {
        val found = counts.mapNotNull { (id, text) ->
            countTyped(text)?.let { id to it }
        }.toMap()
        val made = entries.applyCount(found, shop.stockMap(), note = note) ?: return null
        counts.clear()
        keep()
        return made.size
    }

    private fun keep() {
        saved[KEY] = counts.entries.joinToString("\n") { "${it.key}\t${it.value}" }
    }

    private companion object {
        const val KEY = "counts"

        fun decode(s: String): Map<String, String> = s.lineSequence().mapNotNull { line ->
            line.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] }
        }.toMap()
    }
}
