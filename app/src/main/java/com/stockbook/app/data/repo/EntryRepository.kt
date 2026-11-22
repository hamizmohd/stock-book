package com.stockbook.app.data.repo

import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.mapInPlace
import com.stockbook.app.data.newId
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.upsert
import com.stockbook.app.util.t

/**
 * Bills and other entries: numbering, saving, stock transfers between stores, and deleting.
 *
 * Every add, change and delete is written to the activity log ([audit]); [describe] gives the log's wording
 * (Db formats the amounts). [refuse] turns a failed role check into the on-screen refusal, [deny] shows any other
 * refusal, [save] writes what changed (Db's for now).
 */
class EntryRepository(
    private val state: ShopState,
    private val policy: () -> AccessPolicy,
    private val refuse: (allowed: Boolean, action: String) -> SaveResult.Denied?,
    private val deny: (reason: String) -> SaveResult.Denied,
    private val audit: AuditRepository,
    private val describe: Describe,
    private val save: () -> Unit,
) {
    /** The activity log's wording for each kind of change. */
    interface Describe {
        fun added(e: Entry): String

        fun changed(old: Entry, new: Entry): String

        fun deleted(e: Entry): String
    }

    val all: List<Entry> get() = state.entries

    /** The next free number for this kind of bill (types that share a prefix share the numbers). */
    fun nextNumber(type: EntryType): Int =
        (state.entries.filter { it.type.prefix == type.prefix }.maxOfOrNull { it.number } ?: 0) + 1

    fun save(e: Entry): SaveResult {
        val old = state.entries.firstOrNull { it.id == e.id }
        // A new bill needs the right to make that kind of bill; changing one needs the right to edit that bill.
        refuse(if (old == null) policy().canCreate(e.type) else policy().canEdit(old), "save ${e.type}")?.let {
            return it
        }
        val isNew = old == null
        val toSave = if (e.number == 0) e.copy(number = nextNumber(e.type)) else e
        state.entries.upsert(toSave) { it.id }
        if (isNew) {
            audit.log("add", toSave, describe.added(toSave))
        } else if (old != toSave) {
            audit.log("edit", toSave, describe.changed(old, toSave), old)
        }
        // A sale made from a delivery challan: the challan stops counting stock so it isn't deducted twice.
        if (isNew && e.type == EntryType.SALE) {
            val idx = state.entries.indexOfFirst { it.id == e.linkId && it.type == EntryType.DELIVERY_CHALLAN }
            if (idx >= 0) state.entries[idx] = state.entries[idx].copy(type = EntryType.CHALLAN_BILLED)
        }
        save()
        return SaveResult.Ok
    }

    /**
     * Moves stock from the entry's store to [Entry.otherStoreId]. Items are matched by
     * name in the destination store and created there if missing.
     */
    fun saveTransfer(out: Entry): SaveResult {
        refuse(policy().canCreate(EntryType.TRANSFER_OUT), "stock transfer")?.let { return it }
        val nothing = { deny(t("Nothing was transferred: the other store or the items no longer exist")) }
        val toStore = out.otherStoreId ?: return nothing()
        if (state.stores.none { it.id == toStore } || toStore == out.storeId) return nothing()
        val items = state.items
        val inLines = out.lines.mapNotNull { line ->
            val src = items.firstOrNull { it.id == line.itemId } ?: return@mapNotNull null
            val dest = items.firstOrNull { it.storeId == toStore && it.name.equals(src.name, true) }
                ?: src.copy(id = newId(), storeId = toStore, openingStock = 0.0, createdAt = System.currentTimeMillis())
                    .also { items.add(it) }
            line.copy(itemId = dest.id)
        }
        if (inLines.isEmpty()) return nothing()
        // Only the lines that could be received leave the source store, so both halves always carry the same goods.
        val outE = out.copy(
            type = EntryType.TRANSFER_OUT,
            number = nextNumber(EntryType.TRANSFER_OUT),
            lines = out.lines.filter { l -> items.any { it.id == l.itemId } },
        )
        val inE = Entry(
            type = EntryType.TRANSFER_IN,
            number = nextNumber(EntryType.TRANSFER_IN),
            storeId = toStore,
            date = out.date,
            lines = inLines,
            remark = out.remark,
            linkId = outE.id,
            otherStoreId = out.storeId,
        )
        state.entries.add(outE.copy(linkId = inE.id))
        state.entries.add(inE)
        save()
        return SaveResult.Ok
    }

    /** Deletes an entry (both halves of a transfer); it goes to the recycle bin through the activity log. */
    fun delete(id: String): SaveResult {
        refuse(policy().canDelete, "delete entry")?.let { return it }
        state.bankLines.mapInPlace { if (it.entryId == id) it.copy(entryId = null, auto = false) else it }
        val e = state.entries.firstOrNull { it.id == id } ?: return deny(t("This entry no longer exists"))
        audit.log("delete", e, describe.deleted(e), e)
        if (e.type.isTransfer) {
            state.entries.firstOrNull { it.id == e.linkId }?.let {
                audit.log("delete", it, "${it.numberStr} deleted (other half of transfer)", it)
            }
        }
        state.entries.removeAll { it.id == id || (e.type.isTransfer && it.id == e.linkId) }
        // Deleting the sale of a billed challan puts the challan back to unbilled.
        val idx = state.entries.indexOfFirst { it.id == e.linkId && it.type == EntryType.CHALLAN_BILLED }
        if (idx >= 0 && e.type == EntryType.SALE) {
            state.entries[idx] = state.entries[idx].copy(type = EntryType.DELIVERY_CHALLAN)
        }
        save()
        return SaveResult.Ok
    }
}
