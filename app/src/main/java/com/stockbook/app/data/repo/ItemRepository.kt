package com.stockbook.app.data.repo

import com.stockbook.app.data.Category
import com.stockbook.app.data.Item
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.mapInPlace
import com.stockbook.app.data.newId
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.upsert
import com.stockbook.app.util.tn
import java.io.File

/**
 * Items and their categories: saving, deleting and copying them between stores.
 *
 * A saved bill never changes because of its items (the owner's rule, docs/AUDIT.md finding 1): renaming an item leaves
 * the name on old bills as it was, and an item that is on a bill can't be deleted.
 *
 * [refuse] turns a check that failed into the on-screen refusal (ShopData.refuse); [deny] shows any other refusal;
 * [photo] is the item's photo file; [save] writes what changed (ShopData's save).
 */
class ItemRepository(
    private val state: ShopState.Writer,
    private val policy: () -> AccessPolicy,
    private val refuse: (allowed: Boolean, action: String) -> SaveResult.Denied?,
    private val photo: (itemId: String) -> File,
    private val deny: (reason: String) -> SaveResult.Denied,
    private val save: () -> Unit,
) {
    val all: List<Item> get() = state.items

    /** May the person using the app add or change items? */
    val canManage: Boolean get() = policy().canManageItems

    fun save(i: Item): SaveResult {
        refuse(policy().canManageItems, "save item")?.let { return it }
        state.items.upsert(i) { it.id }
        save()
        return SaveResult.Ok
    }

    fun delete(id: String): SaveResult {
        refuse(policy().canDelete, "delete item")?.let { return it }
        val bills = billsWith(id)
        if (bills > 0) {
            return deny(
                tn(
                    bills,
                    "This item is on {0} bill. Saved bills stay as they were, so it can't be deleted.",
                    "This item is on {0} bills. Saved bills stay as they were, so it can't be deleted.",
                ),
            )
        }
        state.items.removeAll { it.id == id }
        photo(id).delete()
        save()
        return SaveResult.Ok
    }

    /** How many saved bills have item [id] on a line. */
    fun billsWith(id: String): Int = state.entries.count { e -> e.lines.any { it.itemId == id } }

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
