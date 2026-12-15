package com.stockbook.app.data.repo

import com.stockbook.app.data.Entry
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.PriceList
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.mapInPlace
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.upsert
import com.stockbook.app.data.upsertAll

/**
 * Customers and suppliers, and the price lists they can have. Deleting a party deletes its bills too; each one is
 * written to the activity log first ([logDeleted]) so it can be restored from the recycle bin.
 */
class PartyRepository(
    private val state: ShopState.Writer,
    private val policy: () -> AccessPolicy,
    private val refuse: (allowed: Boolean, action: String) -> SaveResult.Denied?,
    private val logDeleted: (bill: Entry, summary: String) -> Unit,
    private val afterEntriesRemoved: () -> Unit,
    private val save: () -> Unit,
) {
    val all: List<Party> get() = state.parties

    fun save(p: Party): SaveResult {
        refuse(policy().canManageParties, "save party")?.let { return it }
        if (!validOpening(p, oldDues()[p.id].orEmpty())) {
            return SaveResult.Denied("Opening balance cannot be less than old bills already included")
        }
        state.parties.upsert(p) { it.id }
        save()
        return SaveResult.Ok
    }

    /** Saves many parties (an import, the members of a price list) as one change. */
    fun saveAll(reviewed: List<Party>): SaveResult {
        refuse(policy().canManageParties, "import parties")?.let { return it }
        if (reviewed.isEmpty()) return SaveResult.Ok
        val old = oldDues()
        if (reviewed.any { !validOpening(it, old[it.id].orEmpty()) }) {
            return SaveResult.Denied("Opening balance cannot be less than old bills already included")
        }
        state.parties.upsertAll(reviewed) { it.id }
        save()
        return SaveResult.Ok
    }

    /** Each party's old bills that are part of its opening balance. */
    private fun oldDues(): Map<String?, List<Entry>> = state.entries.filter { it.type.isOldDue }.groupBy { it.partyId }

    private fun validOpening(p: Party, old: List<Entry>): Boolean {
        val expected = if (p.type == PartyType.SUPPLIER) {
            com.stockbook.app.data.EntryType.OLD_PAYABLE
        } else {
            com.stockbook.app.data.EntryType.OLD_RECEIVABLE
        }
        val applied = old.sumOf { it.openingApplied.v }
        val correctSign = applied == 0L || if (p.type == PartyType.SUPPLIER) {
            p.openingBalance.v < 0L
        } else {
            p.openingBalance.v > 0L
        }
        return old.all { it.type == expected } && correctSign &&
            applied <= kotlin.math.abs(p.openingBalance.v)
    }

    fun delete(id: String): SaveResult {
        refuse(policy().canDelete, "delete party")?.let { return it }
        val name = state.parties.firstOrNull { it.id == id }?.name ?: ""
        state.entries.filter { it.partyId == id }.forEach { logDeleted(it, "${it.numberStr} deleted with party $name") }
        state.parties.removeAll { it.id == id }
        state.entries.removeAll { it.partyId == id }
        afterEntriesRemoved()
        save()
        return SaveResult.Ok
    }

    val priceLists: List<PriceList> get() = state.priceLists

    fun savePriceList(p: PriceList): SaveResult {
        refuse(policy().canManageItems, "save price list")?.let { return it }
        state.priceLists.upsert(p) { it.id }
        save()
        return SaveResult.Ok
    }

    /** Deletes a price list; parties on it go back to normal prices. */
    fun deletePriceList(id: String): SaveResult {
        refuse(policy().canManageItems, "delete price list")?.let { return it }
        state.priceLists.removeAll { it.id == id }
        state.parties.mapInPlace { if (it.priceListId == id) it.copy(priceListId = null) else it }
        save()
        return SaveResult.Ok
    }
}
