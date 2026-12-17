package com.stockbook.app.data.repo

import com.stockbook.app.data.BankLine
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ShopState
import com.stockbook.app.data.mapInPlace
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.data.upsert

/** Bank statement lines: importing them, ticking them off against bills, and removing a statement. */
class BankRepository(
    private val state: ShopState.Writer,
    private val policy: () -> AccessPolicy,
    private val refuse: (allowed: Boolean, action: String) -> SaveResult.Denied?,
    private val save: () -> Unit,
) {
    val all: List<BankLine> get() = state.bankLines

    /**
     * Adds statement lines, skipping ones already imported. Returns how many were new (0 if not allowed). Two equal
     * lines on one statement (two ₹20 tea payments on the same day) are both kept: a line is skipped only while the
     * shop already holds as many like it as this statement has so far, so importing it again, or a statement that
     * overlaps it, adds nothing twice.
     */
    fun add(lines: List<BankLine>): Int {
        if (refuse(policy().canSeeMoney, "import statement") != null) return 0
        val held = state.bankLines.groupingBy { it.dupKey }.eachCount()
        val inFile = HashMap<String, Int>()
        val fresh = lines.filter { l ->
            val nth = (inFile[l.dupKey] ?: 0) + 1
            inFile[l.dupKey] = nth
            nth > (held[l.dupKey] ?: 0)
        }
        state.bankLines.addAll(fresh)
        save()
        return fresh.size
    }

    fun update(l: BankLine): SaveResult {
        refuse(policy().canSeeMoney, "bank reconciliation")?.let { return it }
        state.bankLines.upsert(l) { it.id }
        save()
        return SaveResult.Ok
    }

    /** Ticks a statement line off against a bill ([auto]: matched by the app, not by the user). */
    fun match(lineId: String, entryId: String, auto: Boolean = false) {
        state.bankLines.firstOrNull {
            it.id == lineId
        }?.let { update(it.copy(entryId = entryId, ignored = false, auto = auto)) }
    }

    /** Removes an account's whole statement. */
    fun clear(accountId: String): SaveResult {
        refuse(policy().canSeeMoney, "remove statement")?.let { return it }
        state.bankLines.removeAll { it.accountId == accountId }
        save()
        return SaveResult.Ok
    }

    /**
     * Statement lines whose book entry no longer exists (deleted with its party, item or store, or on another phone)
     * go back to "to check"; otherwise they would stay ticked off against a bill that is not in the books.
     */
    fun unlinkOrphans() {
        if (state.bankLines.none { it.entryId != null }) return
        val ids = state.entries.mapTo(HashSet()) { it.id }
        state.bankLines.mapInPlace {
            if (it.entryId != null && it.entryId !in ids) {
                it.copy(entryId = null, auto = false)
            } else {
                it
            }
        }
    }
}
