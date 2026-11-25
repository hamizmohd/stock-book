package com.stockbook.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.Audit
import com.stockbook.app.data.Item
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.PriceList
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.AuditRepository
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.repo.PartyRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.Labels

// ======================= Barcode labels =======================

data class LabelRow(val item: Item, val copies: Int)

data class LabelsUiState(val query: String, val showPrice: Boolean, val rows: List<LabelRow>, val total: Int)

sealed interface LabelsEvent {
    data class Search(val text: String) : LabelsEvent

    data class ShowPrice(val on: Boolean) : LabelsEvent

    data class SetCopies(val itemId: String, val copies: Int) : LabelsEvent

    /** As many labels as pieces in stock (at least one) for every item shown. */
    data object OnePerPiece : LabelsEvent

    data object OneEach : LabelsEvent

    data object Clear : LabelsEvent
}

/** Choosing items and how many barcode labels of each. */
class LabelsViewModel(private val shop: ShopQueries, private val items: ItemRepository) : ViewModel() {
    private val copies = mutableStateMapOf<String, Int>()
    private var query by mutableStateOf("")
    private var showPrice by mutableStateOf(true)

    private fun shown() = shop.storeItems().filter {
        query.isBlank() || it.name.contains(query, true) || it.barcode.contains(query)
    }.sortedBy { it.name.lowercase() }

    val state: LabelsUiState
        get() = LabelsUiState(query, showPrice, shown().map { LabelRow(it, copies[it.id] ?: 0) }, copies.values.sum())

    fun onEvent(e: LabelsEvent) {
        when (e) {
            is LabelsEvent.Search -> query = e.text

            is LabelsEvent.ShowPrice -> showPrice = e.on

            is LabelsEvent.SetCopies -> copies[e.itemId] = e.copies.coerceAtLeast(0)

            LabelsEvent.OnePerPiece -> {
                val stock = shop.stockMap()
                shown().forEach { copies[it.id] = maxOf(1, (stock[it.id] ?: 0.0).toInt()) }
            }

            LabelsEvent.OneEach -> shown().forEach { copies[it.id] = 1 }

            LabelsEvent.Clear -> copies.clear()
        }
    }

    /**
     * The items and label counts to print. Items without a barcode get one first (only for staff who may edit
     * items; others are left out). Empty when nothing is chosen.
     */
    fun labelsToPrint(): List<Pair<Item, Int>> = copies.filterValues { it > 0 }
        .mapNotNull { (id, n) -> shop.item(id)?.let { it to n } }
        .map { (i, n) -> Labels.ensureBarcode(items, i) to n }
        .filter { it.first.barcode.isNotBlank() }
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
        shop.storeItems().filter { query.isBlank() || it.name.contains(query, true) }.sortedBy { it.name.lowercase() }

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
        shop.parties.forEach { p ->
            val on = p.id in members
            if (on && p.priceListId != pl.id) parties.save(p.copy(priceListId = pl.id))
            if (!on && p.priceListId == pl.id) parties.save(p.copy(priceListId = null))
        }
        return SaveResult.Ok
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
