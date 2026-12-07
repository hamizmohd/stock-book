package com.stockbook.app.util

import com.stockbook.app.data.Category
import com.stockbook.app.data.Item
import com.stockbook.app.data.ReadyItem
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.ItemRepository

/** A ticked ready-list item and the sale price typed for it (0 = set it later). */
data class ReadyPick(val item: ReadyItem, val salePrice: Double = 0.0)

/**
 * Adds the ticked ready-list items to this store (S2): name, unit, HSN code and GST rate, in a category named after
 * the list's group, with the sale price typed (GST included, as a shop prices what it sells) and no stock. An item
 * whose name this store already has is skipped, so nothing the owner made is changed. Everything is saved as one
 * change. Returns how many were added (0 when the person may not add items).
 */
fun addReadyItems(shop: ShopQueries, items: ItemRepository, picks: List<ReadyPick>): Int {
    val here = shop.items.filter { it.storeId == shop.storeId }.mapTo(HashSet()) { it.name.trim().lowercase() }
    val categories = shop.categories.associateByTo(HashMap()) { it.name.trim().lowercase() }
    val newCategories = mutableListOf<Category>()
    val added = picks.filter { here.add(it.item.name.lowercase()) }.map { p ->
        val r = p.item
        val category = categories.getOrPut(r.group.lowercase()) { Category(name = r.group).also(newCategories::add) }
        Item(
            storeId = shop.storeId,
            name = r.name,
            categoryId = category.id,
            unit = r.unit,
            hsn = r.hsn,
            gst = r.gst,
            salePrice = p.salePrice.coerceAtLeast(0.0),
            priceInclGst = r.gst > 0,
        )
    }
    return if (items.saveAll(newCategories, added) is SaveResult.Ok) added.size else 0
}
