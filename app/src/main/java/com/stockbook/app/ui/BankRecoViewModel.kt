package com.stockbook.app.ui

import androidx.lifecycle.ViewModel
import com.stockbook.app.data.Account
import com.stockbook.app.data.BankLine
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.SaveResult
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.AccountRepository
import com.stockbook.app.data.repo.BankRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.BankImport
import com.stockbook.app.util.Report
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.endOfDay
import com.stockbook.app.util.inr
import com.stockbook.app.util.startOfDay
import com.stockbook.app.util.t
import kotlin.math.abs

/** One bank account's reconciliation: its statement lines against the books. */
data class BankRecoUiState(
    val account: Account,
    /** Newest first. */
    val lines: List<BankLine>,
    val toCheck: List<BankLine>,
    val matched: List<BankLine>,
    val ignored: List<BankLine>,
    /** The statement's first and last date (0 when nothing is imported). */
    val from: Long,
    val to: Long,
    /** Entries for this account in the statement's dates that no line matched. */
    val booksOnly: List<Entry>,
    /** The last balance the statement shows, if it has one. */
    val bankBalance: Double?,
    val bookBalance: Double,
)

class BankRecoViewModel(
    private val shop: ShopQueries,
    private val bank: BankRepository,
    private val accounts: AccountRepository,
    private val policy: () -> AccessPolicy,
    private val accountId: String,
) : ViewModel() {
    /** Null if the account is gone. */
    val state: BankRecoUiState?
        get() {
            val account = shop.account(accountId) ?: return null
            val lines = shop.bankLines.filter { it.accountId == accountId }.sortedByDescending { it.date }
            val from = lines.minOfOrNull { it.date } ?: 0L
            val to = lines.maxOfOrNull { it.date } ?: 0L
            val reconciled = shop.reconciledIds()
            val booksOnly = if (lines.isEmpty()) {
                emptyList()
            } else {
                shop.entries.filter { e ->
                    e.id !in reconciled && e.date in (startOfDay(from)..endOfDay(to)) && delta(e) != 0.0
                }.sortedByDescending { it.date }
            }
            return BankRecoUiState(
                account = account,
                lines = lines,
                toCheck = lines.filter { !it.matched && !it.ignored },
                matched = lines.filter { it.matched },
                ignored = lines.filter { it.ignored },
                from = from,
                to = to,
                booksOnly = booksOnly,
                bankBalance = lines.filter { it.balance != null }.maxByOrNull { it.date }?.balance?.rupees(),
                bookBalance = shop.accountBalance(account),
            )
        }

    /** How much an entry moved this account (+ in, - out). */
    fun delta(e: Entry): Double = shop.accountDelta(e, accountId)

    fun entry(id: String?): Entry? = shop.entry(id)

    fun partyName(e: Entry): String? = shop.party(e.partyId)?.name

    /** "Ravi" for a bill with a party, else its category. */
    fun partyOrCategory(e: Entry): String = partyName(e) ?: t(e.category)

    /** Book entries that could be this statement line (same amount, close date), best first. */
    fun candidates(l: BankLine): List<Entry> = BankImport.candidates(shop, l).take(3)

    fun match(lineId: String, entryId: String) = bank.match(lineId, entryId)

    fun update(l: BankLine): SaveResult = bank.update(l)

    /** Matches every line that has exactly one obvious entry; returns how many. */
    fun autoMatch(): Int = BankImport.autoMatch(shop, bank, accountId)

    fun clear(): SaveResult = bank.clear(accountId)

    /** The kinds of entry this person may make for an unmatched line. */
    fun typesFor(l: BankLine): List<EntryType> = BankImport.typesFor(l).filter { policy().canCreate(it) }

    /** The party a statement line's text most likely names, if any. */
    fun guessParty(desc: String): String? = BankImport.guessParty(shop, desc)

    /**
     * Imports statement [lines] read with column mapping [mapJson] (remembered on the account for next time), then
     * auto-matches. Returns (lines added, lines matched).
     */
    fun import(mapJson: String, lines: List<BankLine>): Pair<Int, Int> {
        state?.account?.let { accounts.save(it.copy(stmtMap = mapJson)) }
        val added = bank.add(lines)
        return added to autoMatch()
    }

    /** The reconciliation statement: book balance, what is only in the bank or only in the books, expected balance. */
    fun report(): Report? {
        val s = state ?: return null
        val rows = mutableListOf<List<String>>()
        rows += listOf("", "", "Balance as per books", "", inr(s.bookBalance))
        s.toCheck.forEach {
            rows += listOf(
                it.date.dateStr(),
                it.ref,
                "In bank, not in books: ${it.desc}",
                if (it.amount.isPositive) "+" else "-",
                inr(it.amount.abs().rupees()),
            )
        }
        s.booksOnly.forEach {
            rows += listOf(
                it.date.dateStr(),
                it.numberStr,
                "In books, not in bank: ${it.type.label} ${partyOrCategory(it)}",
                if (delta(it) > 0) "+" else "-",
                inr(abs(delta(it))),
            )
        }
        val adjusted = s.bookBalance + s.toCheck.sumOf { it.amount.rupees() } - s.booksOnly.sumOf { delta(it) }
        return Report(
            "Bank Reconciliation – ${s.account.name}",
            "Statement ${s.from.dateStr()} to ${s.to.dateStr()}  •  ${s.matched.size} matched",
            listOf("Date", "Ref / No.", "Particulars", "+/-", "Amount"),
            listOf(1.3f, 1.2f, 4f, 0.5f, 1.4f),
            3,
            rows,
            listOf(
                "",
                "",
                "Expected bank balance" + (s.bankBalance?.let { "  (statement shows ${inr(it)})" } ?: ""),
                "",
                inr(adjusted),
            ),
        )
    }
}
