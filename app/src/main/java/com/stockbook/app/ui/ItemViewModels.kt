package com.stockbook.app.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.Category
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.ItemSearch
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.ImportResult
import com.stockbook.app.util.Period
import com.stockbook.app.util.Report
import com.stockbook.app.util.buildReport
import com.stockbook.app.util.importItemsCsvInBackground
import com.stockbook.app.util.sortedByName
import com.stockbook.app.util.stockInHand
import com.stockbook.app.util.t

// ======================= Items tab =======================

data class ItemsUiState(
    val query: String,
    /** Category id to show, or "" for all. */
    val category: String,
    val lowOnly: Boolean,
    val archivedOnly: Boolean,
    /** 0 name, 1 stock low → high, 2 stock high → low, 3 newest first. */
    val sort: Int,
    /** The items shown, each with its stock. */
    val rows: List<Pair<Item, Double>>,
    /** Stock value of the items shown, at average cost. */
    val listValue: Double,
    val categories: List<Category>,
    val storeName: String,
    /** The store has no items at all (rather than none matching). */
    val storeEmpty: Boolean,
    val canManage: Boolean,
    val canSeeCost: Boolean,
    /** More than one store, so items can be copied to another. */
    val canCopy: Boolean,
)

sealed interface ItemsEvent {
    data class Search(val text: String) : ItemsEvent

    data class Category(val id: String) : ItemsEvent

    data object ToggleLow : ItemsEvent

    data object ShowAll : ItemsEvent

    data object ShowArchived : ItemsEvent

    data class Sort(val by: Int) : ItemsEvent
}

class ItemsViewModel(
    private val shop: ShopQueries,
    private val items: ItemRepository,
    private val policy: () -> AccessPolicy,
) : ViewModel() {
    private var query by mutableStateOf("")
    private var category by mutableStateOf("")
    private var lowOnly by mutableStateOf(false)
    private var archivedOnly by mutableStateOf(false)
    private var sort by mutableIntStateOf(0)
    private var cachedRevision = Int.MIN_VALUE
    private var cachedQuery = ""
    private var cachedCategory = ""
    private var cachedLowOnly = false
    private var cachedArchivedOnly = false
    private var cachedSort = -1
    private var cachedRole: Role? = null
    private var cachedState: ItemsUiState? = null

    private val rows by derivedStateOf {
        val stock = shop.stockMap()
        val search = ItemSearch.Query(query)
        shop.storeItems()
            .filter { it.archived == archivedOnly }
            .filter {
                query.isBlank() || search.matches(it) ||
                    it.barcode.contains(query.trim()) || it.hsn.contains(query) ||
                    it.fields.values.any { v -> v.contains(query, true) }
            }
            .filter { category.isEmpty() || it.categoryId == category }
            .filter { !lowOnly || isLow(it, stock[it.id] ?: 0.0, shop) }
            .let { l ->
                when (sort) {
                    1 -> l.sortedBy { stock[it.id] ?: 0.0 }
                    2 -> l.sortedByDescending { stock[it.id] ?: 0.0 }
                    3 -> l.sortedByDescending { it.createdAt }
                    else -> l.sortedByName { it.name }
                }
            }
            .map { it to (stock[it.id] ?: 0.0) }
    }

    val state: ItemsUiState
        get() {
            val revision = shop.dataRevision
            val p = policy()
            cachedState?.let { cached ->
                val sameSearch = cachedQuery == query && cachedCategory == category
                val sameFilters = cachedLowOnly == lowOnly && cachedArchivedOnly == archivedOnly && cachedSort == sort
                val sameDataAndRole = cachedRevision == revision && cachedRole == p.role
                if (sameDataAndRole && sameSearch && sameFilters) {
                    return cached
                }
            }
            val avg = shop.avgCostMap()
            return ItemsUiState(
                query, category, lowOnly, archivedOnly, sort, rows,
                rows.sumOf { (i, s) -> stockInHand(s) * (avg[i.id] ?: 0.0) },
                shop.categories.sortedBy { it.name.lowercase() },
                t(shop.currentStore.name),
                shop.storeItems().isEmpty(),
                p.canManageItems,
                p.canSeeCost,
                shop.stores.size > 1 && p.canManageItems,
            ).also {
                cachedRevision = revision
                cachedQuery = query
                cachedCategory = category
                cachedLowOnly = lowOnly
                cachedArchivedOnly = archivedOnly
                cachedSort = sort
                cachedRole = p.role
                cachedState = it
            }
        }

    fun onEvent(e: ItemsEvent) {
        when (e) {
            is ItemsEvent.Search -> query = e.text

            is ItemsEvent.Category -> {
                category = if (category == e.id) "" else e.id
            }

            ItemsEvent.ToggleLow -> {
                lowOnly = !lowOnly
                archivedOnly = false
            }

            ItemsEvent.ShowAll -> {
                category = ""
                lowOnly = false
                archivedOnly = false
            }

            ItemsEvent.ShowArchived -> {
                category = ""
                lowOnly = false
                archivedOnly = true
            }

            is ItemsEvent.Sort -> sort = e.by
        }
    }

    /** The item in this store with that barcode, if any (the scanner). */
    fun findByBarcode(code: String): Item? = shop.storeItems().firstOrNull { it.barcode == code }

    fun stockReport(): Report = buildReport(shop, "stock", Period.ALL.range(), "As of today")

    /** Imports items from a CSV file's text into the current store. */
    suspend fun importCsv(text: String): ImportResult = importItemsCsvInBackground(shop, items, text)
}

// ======================= Add / edit item =======================

/**
 * The add / edit item screen's data: the item, categories, units, raw materials to pick from, and saving (with an
 * opening stock for a new item), deleting and adding a category. The form's typed text stays on the screen until Save.
 */
class ItemEditViewModel(
    private val shop: ShopQueries,
    private val items: ItemRepository,
    private val entries: EntryRepository,
    private val policy: () -> AccessPolicy,
    id: String,
) : ViewModel() {
    /** The item being edited, or null for a new one. */
    val existing: Item? = shop.item(id)

    /** A new item goes into the store being shown. */
    val storeId: String = existing?.storeId ?: shop.storeId

    /** Saved bills this item is on: such an item can't be deleted (saved bills stay as they were). */
    val billCount: Int get() = existing?.let { items.billsWith(it.id) } ?: 0

    /** The owner's own item fields (Settings → Custom fields). */
    val fieldDefs: List<com.stockbook.app.data.CustomField>
        get() = shop.settings.fieldsOf(com.stockbook.app.data.FieldKind.ITEM)

    val currency: String get() = shop.settings.currency
    val categories: List<Category> get() = shop.categories.sortedBy { it.name.lowercase() }
    val canDelete: Boolean get() = existing != null && policy().canDelete

    /** May correct the main unit of a saved item (F8). */
    val canFixUnits: Boolean get() = existing != null && policy().canFixUnits

    fun category(id: String?): Category? = shop.category(id)

    fun item(id: String?): Item? = shop.item(id)

    /** Other items in the same store (for the duplicate-name check and the raw-material list). */
    fun others(itemId: String): List<Item> = shop.items.filter { it.storeId == storeId && it.id != itemId }

    /** Items of the current store that can still be raw materials of [itemId] (not itself, not already [taken]). */
    fun materials(itemId: String, taken: Collection<String>): List<Item> =
        shop.storeItems().filter { it.id != itemId && it.id !in taken }.sortedBy { it.name.lowercase() }

    /** Units already used by the shop's items, for the unit picker. */
    fun usedUnits(): List<String> = shop.items.map { it.unit } + shop.items.map { it.secUnit }

    fun save(i: Item): SaveResult = items.save(i)

    /**
     * A new item tracked by serial number / IMEI with opening pieces: the pieces are recorded as a Stock In so each
     * serial is known, and the item's opening stock itself goes back to 0. Call after [save] succeeded.
     */
    fun recordOpeningSerials(i: Item, serials: List<String>): SaveResult {
        items.save(i.copy(openingStock = 0.0))
        return entries.save(
            Entry(
                type = EntryType.STOCK_IN,
                storeId = i.storeId,
                lines = listOf(
                    EntryLine(
                        i.id,
                        i.name,
                        serials.size.toDouble(),
                        i.purchasePrice,
                        0.0,
                        i.unit,
                        serials = serials.joinToString(", "),
                    ),
                ),
                remark = "Opening stock",
            ),
        )
    }

    fun saveCategory(c: Category): SaveResult = items.saveCategory(c)

    fun delete(): Boolean = existing?.let { items.delete(it.id).ok } ?: false
}
