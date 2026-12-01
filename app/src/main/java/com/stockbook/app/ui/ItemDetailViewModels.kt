package com.stockbook.app.ui

import androidx.lifecycle.ViewModel
import com.stockbook.app.data.Category
import com.stockbook.app.data.Entry
import com.stockbook.app.data.Item
import com.stockbook.app.data.Role
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.repo.ItemRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.t

/**
 * The item page: the item, its stock, average cost and history, and making it from raw materials. Lookups go through
 * [shop] (read-only); changes go through the repositories.
 */
class ItemDetailViewModel(
    val shop: ShopQueries,
    private val entries: EntryRepository,
    private val policy: () -> AccessPolicy,
    private val id: String,
    private val items: ItemRepository? = null,
) : ViewModel() {
    /** Null once the item is gone. */
    val item: Item? get() = shop.item(id)

    val access: AccessPolicy get() = policy()
    val canCreateAny: Boolean get() = policy().role != Role.VIEWER

    fun stock(): Double = shop.stockOf(id)

    /** Average purchase cost (the purchase price until something was bought). */
    fun averageCost(): Double = shop.avgCostMap()[id] ?: (item?.purchasePrice ?: 0.0)

    /** The item's bills, newest first. */
    fun history(): List<Entry> = shop.itemEntries(id).sortedByDescending { it.date }

    /**
     * Makes [qty] of the item from its raw materials (a Stock Out of the materials and a Stock In of the item).
     * Returns the Stock In, or null if refused.
     */
    fun produce(qty: Double): Entry? = item?.let { entries.produce(it, qty, System.currentTimeMillis(), "") }

    /** The prices can be changed right here (staff who may edit items). */
    val canChangePrices: Boolean get() = items != null && policy().canManageItems

    /** Saves new prices from the price card; the purchase price only for those who may see costs. */
    fun savePrices(sale: Double, purchase: Double?): SaveResult {
        val i = item ?: return SaveResult.Denied(t("This item was deleted"))
        val repo = items ?: return SaveResult.Denied(t("Not allowed"))
        return repo.save(
            i.copy(
                salePrice = sale.coerceAtLeast(0.0),
                purchasePrice = purchase?.coerceAtLeast(0.0) ?: i.purchasePrice,
            ),
        )
    }

    /** Keep the item and its bill history while removing it from new-bill choices. */
    fun toggleArchive(): SaveResult {
        val i = item ?: return SaveResult.Denied(t("This item was deleted"))
        val repo = items ?: return SaveResult.Denied(t("Not allowed"))
        return repo.save(i.copy(archived = !i.archived))
    }
}

/** Categories: the list, adding, renaming, deleting, and choosing which items are in one. */
class CategoriesViewModel(val shop: ShopQueries, private val items: ItemRepository) : ViewModel() {
    val categories: List<Category> get() = shop.categories.sortedBy { it.name.lowercase() }

    fun add(name: String): SaveResult = items.saveCategory(Category(name = name))

    fun rename(c: Category, name: String): SaveResult = items.saveCategory(c.copy(name = name))

    fun delete(c: Category): SaveResult = items.deleteCategory(c.id)

    /** Puts [i] into category [c] ([want]) or takes it out. */
    fun setCategory(i: Item, c: Category, want: Boolean) {
        if (want && i.categoryId != c.id) items.save(i.copy(categoryId = c.id))
        if (!want && i.categoryId == c.id) items.save(i.copy(categoryId = null))
    }
}

/** Copying items from another store into the one being shown. */
class CopyItemsViewModel(val shop: ShopQueries, private val items: ItemRepository) : ViewModel() {
    /** The other stores to copy from. */
    val sources get() = shop.stores.filter { it.id != shop.storeId }

    fun itemsIn(storeId: String): List<Item> = shop.items.filter {
        it.storeId == storeId
    }.sortedBy { it.name.lowercase() }

    /** Names (lower case) already in this store; those items are skipped. */
    fun namesHere(): Set<String> = shop.storeItems().map { it.name.lowercase() }.toSet()

    /** Copies the chosen items into the store being shown; returns how many were copied. */
    fun copy(ids: Collection<String>): Int = items.copy(ids, shop.storeId)
}
