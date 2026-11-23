package com.stockbook.app.data.repo

import com.stockbook.app.data.Category
import com.stockbook.app.data.Item
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.mapInPlace
import com.stockbook.app.data.newId
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.upsert
import java.io.File

/**
 * Items and their categories: saving, deleting and copying them between stores, with what that changes in bills.
 *
 * [refuse] turns a check that failed into the on-screen refusal (ShopData.refuse); [photo] is the item's photo file;
 * [afterLinesRemoved] tidies bank lines whose bill disappeared; [save] writes what changed (ShopData's save).
 */
class ItemRepository(
    private val state: ShopState.Writer,
    private val policy: () -> AccessPolicy,
    private val refuse: (allowed: Boolean, action: String) -> SaveResult.Denied?,
    private val photo: (itemId: String) -> File,
    private val afterLinesRemoved: () -> Unit,
    private val save: () -> Unit,
) {
    val all: List<Item> get() = state.items

    /** May the person using the app add or change items? */
    val canManage: Boolean get() = policy().canManageItems

    fun save(i: Item): SaveResult {
        refuse(policy().canManageItems, "save item")?.let { return it }
        state.items.upsert(i) { it.id }
        // keep line names in sync with renamed items
        val renamed = state.entries.any { e -> e.lines.any { it.itemId == i.id && it.name != i.name } }
        if (renamed) {
            state.entries.mapInPlace { e ->
                if (e.lines.none { it.itemId == i.id }) {
                    e
                } else {
                    e.copy(lines = e.lines.map { if (it.itemId == i.id) it.copy(name = i.name, unit = i.unit) else it })
                }
            }
        }
        save()
        return SaveResult.Ok
    }

    fun delete(id: String): SaveResult {
        refuse(policy().canDelete, "delete item")?.let { return it }
        state.items.removeAll { it.id == id }
        photo(id).delete()
        state.entries.mapInPlace { e ->
            if (e.lines.any { it.itemId == id }) e.copy(lines = e.lines.filter { it.itemId != id }) else e
        }
        state.entries.removeAll { !it.type.noItems && it.lines.isEmpty() }
        afterLinesRemoved()
        save()
        return SaveResult.Ok
    }

    val categories: List<Category> get() = state.categories

    fun saveCategory(c: Category): SaveResult {
        refuse(policy().canManageItems, "save category")?.let { return it }
        state.categories.upsert(c) { it.id }
        save()
        return SaveResult.Ok
    }

    /** Deletes a category; its items stay, without a category. */
    fun deleteCategory(id: String): SaveResult {
        refuse(policy().canManageItems, "delete category")?.let { return it }
        state.categories.removeAll { it.id == id }
        state.items.mapInPlace { if (it.categoryId == id) it.copy(categoryId = null) else it }
        save()
        return SaveResult.Ok
    }

    /** Copies items (with 0 opening stock) from another store into [toStore]; items it already has are skipped. */
    fun copy(ids: Collection<String>, toStore: String): Int {
        if (refuse(policy().canManageItems, "copy items") != null) return 0
        var n = 0
        state.items.filter { it.id in ids }.forEach { src ->
            if (state.items.none { it.storeId == toStore && it.name.equals(src.name, true) }) {
                state.items.add(
                    src.copy(
                        id = newId(),
                        storeId = toStore,
                        openingStock = 0.0,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                n++
            }
        }
        save()
        return n
    }
}
