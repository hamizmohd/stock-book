package com.stockbook.app.data.repo

import com.stockbook.app.data.Category
import com.stockbook.app.data.Item
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.UnitFix
import com.stockbook.app.data.mapInPlace
import com.stockbook.app.data.newId
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.upsert
import com.stockbook.app.data.upsertAll
import com.stockbook.app.util.t
import com.stockbook.app.util.tn
import java.io.File

/**
 * Items and their categories: saving, deleting and copying them between stores.
 *
 * A saved bill never changes because of its items (the owner's rule, docs/AUDIT.md finding 1): renaming an item leaves
 * the name on old bills as it was, and an item that is on a bill can't be deleted.
 *
 * [refuse] turns a check that failed into the on-screen refusal (ShopData.refuse); [deny] shows any other refusal;
 * [photo] is the item's photo file; [save] writes what changed (ShopData's save); [note] adds a line to the activity
 * log.
 */
class ItemRepository(
    private val state: ShopState.Writer,
    private val policy: () -> AccessPolicy,
    private val refuse: (allowed: Boolean, action: String) -> SaveResult.Denied?,
    private val photo: (itemId: String) -> File,
    private val deny: (reason: String) -> SaveResult.Denied,
    private val save: () -> Unit,
    private val note: (summary: String) -> Unit = {},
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

    /** Adds [newCategories] and saves [list] as one change (the ready list, an imported file): one write, however many items. */
    fun saveAll(newCategories: List<Category>, list: List<Item>): SaveResult {
        refuse(policy().canManageItems, "save items")?.let { return it }
        if (list.isEmpty()) return SaveResult.Ok
        state.categories.upsertAll(newCategories) { it.id }
        state.items.upsertAll(list) { it.id }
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
        // A raw material of another item: deleting it would leave that item made from nothing.
        state.items.firstOrNull { other -> other.id != id && other.bom.any { it.itemId == id } }?.let { maker ->
            return deny(t("{0} is made from this item. Take it out of {0}'s raw materials first.", maker.name))
        }
        state.items.removeAll { it.id == id }
        photo(id).delete()
        save()
        return SaveResult.Ok
    }

    /** F8: what correcting item [id] to [unit], one of which is [factor] of its main unit, would change. */
    fun planUnitFix(id: String, unit: String, factor: Double): UnitFix.Result {
        val item = state.items.firstOrNull { it.id == id } ?: return UnitFix.Result.Refused("Item not found")
        return UnitFix.plan(item, unit, factor, state.items, state.entries, state.priceLists)
    }

    /**
     * F8: corrects item [id]'s main unit ([UnitFix]) as one change: the item, recipes that use it, its saved bills and
     * the price lists, worked out again here from the shop as it is now. Owner and admin only.
     */
    fun fixUnits(id: String, unit: String, factor: Double): SaveResult {
        refuse(policy().canFixUnits, "fix units")?.let { return it }
        val plan = when (val r = planUnitFix(id, unit, factor)) {
            is UnitFix.Result.Refused -> return deny(r.reason)
            is UnitFix.Result.Ok -> r.plan
        }
        val items = (plan.recipes + plan.item).associateBy { it.id }
        val bills = plan.entries.associateBy { it.id }
        val lists = plan.priceLists.associateBy { it.id }
        state.items.mapInPlace { items[it.id] ?: it }
        state.entries.mapInPlace { bills[it.id] ?: it }
        state.priceLists.mapInPlace { lists[it.id] ?: it }
        val i = plan.item
        val size = if (i.hasSecUnit && plan.factor > 1.0) " (1 ${i.unit} = ${fmt(i.conversion)} ${i.secUnit})" else ""
        note(
            "${i.name}: main unit ${plan.before.unit} → ${i.unit}$size; ${bills.size} bills now read in ${i.unit}, " +
                "amounts unchanged",
        )
        save()
        return SaveResult.Ok
    }

    private fun fmt(v: Double) = if (v == Math.rint(v)) v.toLong().toString() else "%.3f".format(java.util.Locale.US, v)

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
        val wanted = ids.toHashSet()
        val there = state.items.filter { it.storeId == toStore }.mapTo(HashSet()) { it.name.lowercase() }
        val copies = state.items.filter { it.id in wanted && there.add(it.name.lowercase()) }.map {
            it.copy(id = newId(), storeId = toStore, openingStock = 0.0, createdAt = System.currentTimeMillis())
        }
        state.items.addAll(copies)
        save()
        return copies.size
    }
}
