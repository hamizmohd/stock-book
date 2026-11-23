package com.stockbook.app.data.repo

import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.Store
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.upsert
import com.stockbook.app.util.t

/**
 * Stores / godowns: adding, renaming and deleting them. Deleting a store deletes its items and bills.
 *
 * [refuse] turns a failed role check into the on-screen refusal, [deny] shows any other refusal, [afterDelete] tidies
 * up after a delete (bank lines of removed bills, making sure a store is left selected; it also saves), [save]
 * writes what changed.
 */
class StoreRepository(
    private val state: ShopState.Writer,
    private val policy: () -> AccessPolicy,
    private val refuse: (allowed: Boolean, action: String) -> SaveResult.Denied?,
    private val deny: (reason: String) -> SaveResult.Denied,
    private val afterDelete: () -> Unit,
    private val save: () -> Unit,
) {
    val all: List<Store> get() = state.stores

    fun save(s: Store): SaveResult {
        refuse(policy().canDelete, "save store")?.let { return it }
        state.stores.upsert(s) { it.id }
        save()
        return SaveResult.Ok
    }

    fun delete(id: String): SaveResult {
        refuse(policy().canDelete, "delete store")?.let { return it }
        if (state.stores.size <= 1) return deny(t("The last store can't be deleted"))
        val itemIds = state.items.filter { it.storeId == id }.map { it.id }.toSet()
        state.items.removeAll { it.id in itemIds }
        state.entries.removeAll { it.storeId == id }
        state.stores.removeAll { it.id == id }
        afterDelete()
        return SaveResult.Ok
    }
}
