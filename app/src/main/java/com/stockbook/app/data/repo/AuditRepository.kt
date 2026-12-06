package com.stockbook.app.data.repo

import com.stockbook.app.data.Audit
import com.stockbook.app.data.CASH_ACCOUNT
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryLine
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.rules.AccessPolicy
import org.json.JSONObject

/**
 * The activity log (who added, changed or deleted which bill) and the recycle bin built on it: a deleted bill keeps
 * its last version in the log, so it can be put back.
 *
 * [userName] is who is logged in ("Owner" when nobody is); [nextNumber] gives the next free bill number of a type,
 * for a restored bill whose number was taken meanwhile; [save] writes what changed (ShopData's).
 */
class AuditRepository(
    private val state: ShopState.Writer,
    private val policy: () -> AccessPolicy,
    private val refuse: (allowed: Boolean, action: String) -> SaveResult.Denied?,
    private val userName: () -> String,
    private val nextNumber: (seriesKey: String) -> Int,
    private val save: () -> Unit,
) {
    val all: List<Audit> get() = state.audits

    /** Adds a line to the activity log, newest first; the log keeps the last 5,000. */
    fun log(action: String, e: Entry, summary: String, before: Entry? = null) {
        state.audits.add(
            0,
            Audit(
                by = userName(),
                action = action,
                entryId = e.id,
                summary = summary,
                before = before?.toJson()?.toString() ?: "",
            ),
        )
        if (state.audits.size > MAX) state.audits.removeRange(MAX, state.audits.size)
    }

    /** Adds a line about a change that isn't one bill (a unit correction touching many), newest first. */
    fun note(summary: String) {
        state.audits.add(0, Audit(by = userName(), action = "edit", summary = summary))
        if (state.audits.size > MAX) state.audits.removeRange(MAX, state.audits.size)
    }

    /** Deleted bills that can still be restored (newest first). */
    fun recycleBin(): List<Audit> {
        val ids = state.entries.map { it.id }.toHashSet()
        return state.audits.filter {
            it.action == "delete" && !it.restored && it.before.isNotBlank() && it.entryId !in ids
        }
    }

    /** A deleted bill as it can come back today, or null if its party, store or items no longer exist. */
    private fun restorable(a: Audit, taken: Set<Pair<String, Int>> = emptySet()): Entry? {
        val e = runCatching { Entry.from(JSONObject(a.before)) }.getOrNull() ?: return null
        val lines = e.lines.filter { l -> state.items.any { it.id == l.itemId } }
        if (!stillFits(e, lines)) return null
        val key = e.seriesKey to e.number
        val clash = key in taken || state.entries.any { it.seriesKey == e.seriesKey && it.number == e.number }
        fun account(id: String?) = state.accounts.firstOrNull { it.id == id }
        return e.copy(
            lines = lines,
            number = if (clash) nextNumber(e.seriesKey) else e.number,
            // A bank account deleted since then moved its entries to Cash in Hand; a restored bill follows them.
            accountId = if (account(e.accountId) == null) CASH_ACCOUNT else e.accountId,
            toAccountId = e.toAccountId?.let { if (account(it) == null) CASH_ACCOUNT else it },
        )
    }

    /** Whether [e] can join the shop as it is today, keeping only the [lines] whose items still exist. */
    private fun stillFits(e: Entry, lines: List<EntryLine>): Boolean = when {
        state.entries.any { it.id == e.id } -> false
        e.partyId != null && state.parties.none { it.id == e.partyId } -> false
        state.stores.none { it.id == e.storeId } -> false
        e.type.isOldDue -> oldBillFits(e)
        else -> e.type.noItems || lines.isNotEmpty()
    }

    /**
     * An old unpaid bill comes back only if it is still on the party's side (receivable from a customer, payable to
     * a supplier), its bill number is still free, and the opening balance still has room for what it took from it.
     */
    private fun oldBillFits(e: Entry): Boolean {
        val party = state.parties.firstOrNull { it.id == e.partyId } ?: return false
        val supplier = party.type == PartyType.SUPPLIER
        val others = state.entries.filter { it.type.isOldDue && it.partyId == e.partyId }
        val opening = party.openingBalance.v
        val applied = others.sumOf { it.openingApplied.v } + e.openingApplied.v
        val wrongSide = applied > 0L && if (supplier) opening >= 0L else opening <= 0L
        return e.type == (if (supplier) EntryType.OLD_PAYABLE else EntryType.OLD_RECEIVABLE) &&
            others.none { it.oldBillRef.equals(e.oldBillRef, ignoreCase = true) } &&
            applied <= kotlin.math.abs(opening) &&
            !wrongSide
    }

    /**
     * Puts a deleted bill back. Returns false if its items, party or store no longer exist.
     * A stock transfer comes back as a pair (both stores), and a sale made from a delivery challan marks the
     * challan as billed again, so stock is never counted on one side only or deducted twice.
     */
    fun restoreDeleted(a: Audit): Boolean {
        if (refuse(policy().canDelete, "restore deleted bill") != null) return false
        val back = restorable(a) ?: return false
        val restored = listOf(a to back) + (twinOf(back) ?: return false)
        restored.forEach { (audit, e) ->
            val i = state.audits.indexOfFirst { it.id == audit.id }
            if (i >= 0) state.audits[i] = state.audits[i].copy(restored = true)
            state.entries.add(e)
        }
        if (back.type == EntryType.SALE) {
            val idx = state.entries.indexOfFirst { it.id == back.linkId && it.type == EntryType.DELIVERY_CHALLAN }
            if (idx >= 0) state.entries[idx] = state.entries[idx].copy(type = EntryType.CHALLAN_BILLED)
        }
        restored.forEach { (_, e) -> log("restore", e, "${e.numberStr} restored from recycle bin") }
        save()
        return true
    }

    /**
     * What has to come back with [back]: the other half of a stock transfer that was deleted with it (empty when
     * there is none to bring), or null when that half can't come back, so neither does [back].
     */
    private fun twinOf(back: Entry): List<Pair<Audit, Entry>>? {
        val linkId = back.linkId
        if (!back.type.isTransfer || linkId == null || state.entries.any { it.id == linkId }) return emptyList()
        val twinAudit = state.audits.firstOrNull {
            it.action == "delete" && !it.restored && it.before.isNotBlank() && it.entryId == linkId
        } ?: return null
        val twin = restorable(twinAudit, setOf(back.type.prefix to back.number)) ?: return null
        return listOf(twinAudit to twin)
    }

    companion object {
        const val MAX = 5000
    }
}
