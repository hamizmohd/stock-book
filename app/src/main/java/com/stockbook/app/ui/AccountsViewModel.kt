package com.stockbook.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.Books
import com.stockbook.app.util.Report
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.f2
import com.stockbook.app.util.t
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the Accounts screen shows, already worked out. */
data class AccountsUiState(
    /** 0 balance sheet, 1 profit & loss, 2 trial balance, 3 ledgers. */
    val tab: Int,
    /** The books as last worked out, or null until the first time they are. */
    val books: AccountsBooks?,
    val businessName: String,
    /** The ledger open in the dialog, or null. */
    val ledger: String?,
    /** That ledger's postings with the running balance (empty while they are worked out). */
    val ledgerRows: List<Pair<Books.Posting, Double>>,
) {
    /** True until the books have been worked out the first time. */
    val loading: Boolean get() = books == null

    /** The first three tabs can be saved as a PDF. */
    val canExport: Boolean get() = tab < 3
}

sealed interface AccountsEvent {
    data class SelectTab(val tab: Int) : AccountsEvent

    data class OpenLedger(val name: String) : AccountsEvent

    data object CloseLedger : AccountsEvent
}

/** The trial balance, profit & loss and balance sheet, worked out together. */
data class AccountsBooks(val trialBalance: List<Books.Bal>, val pnl: Books.Pnl, val sheet: Books.Sheet)

/**
 * Trial balance, profit & loss, balance sheet and ledgers. They go through every bill the shop has, so they are
 * worked out on [worker], away from the main thread, again whenever the shop's records change (ECC review #8: on a
 * big shop the screen froze while they were added up). The last figures stay on screen while new ones are made.
 */
class AccountsViewModel(
    private val shop: ShopQueries,
    private val now: () -> Long = shop::now,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private var tab by mutableIntStateOf(0)
    private var ledger by mutableStateOf<String?>(null)
    private var books by mutableStateOf<AccountsBooks?>(null)
    private var ledgerRows by mutableStateOf<List<Pair<Books.Posting, Double>>>(emptyList())

    init {
        viewModelScope.launch {
            snapshotFlow { shop.dataRevision to shop.settings }.collectLatest {
                books = withContext(worker) {
                    AccountsBooks(Books.trialBalance(shop), Books.profitAndLoss(shop), Books.balanceSheet(shop))
                }
            }
        }
        viewModelScope.launch {
            snapshotFlow { Triple(ledger, shop.dataRevision, shop.settings) }.collectLatest { (name) ->
                if (name == null) {
                    ledgerRows = emptyList()
                } else {
                    // A ledger opened fresh shows nothing of the one before while its rows are made.
                    if (ledgerRows.isNotEmpty() && ledgerRows.first().first.ledger != name) ledgerRows = emptyList()
                    ledgerRows = withContext(worker) { Books.ledger(shop, name).second }
                }
            }
        }
    }

    val state: AccountsUiState
        get() = AccountsUiState(tab, books, shop.settings.businessName, ledger, ledgerRows)

    fun onEvent(e: AccountsEvent) {
        when (e) {
            is AccountsEvent.SelectTab -> tab = e.tab
            is AccountsEvent.OpenLedger -> ledger = e.name
            AccountsEvent.CloseLedger -> ledger = null
        }
    }

    /** The open tab as a report (for the PDF and Share buttons); null on the ledgers tab or while loading. */
    fun report(): Report? {
        val b = books ?: return null
        return when (tab) {
            0 -> balanceSheetReport(b.sheet)
            1 -> profitAndLossReport(b.pnl)
            2 -> trialBalanceReport(b.trialBalance)
            else -> null
        }
    }

    private fun balanceSheetReport(bs: Books.Sheet): Report {
        val n = maxOf(bs.liabilities.size, bs.assets.size)
        return Report(
            "Balance Sheet",
            t("As on {0}", now().dateStr()),
            listOf("Liabilities", "Amount", "Assets", "Amount"),
            listOf(2.4f, 1.3f, 2.4f, 1.3f),
            1,
            (0 until n).map { i ->
                listOf(
                    bs.liabilities.getOrNull(i)?.first ?: "",
                    bs.liabilities.getOrNull(i)?.let { f2(Books.shown(it)) } ?: "",
                    bs.assets.getOrNull(i)?.first ?: "",
                    bs.assets.getOrNull(i)?.second?.let(::f2) ?: "",
                )
            },
            listOf("Total", f2(bs.totalLiabilities), "Total", f2(bs.totalAssets)),
        )
    }

    private fun profitAndLossReport(p: Books.Pnl): Report {
        val rows = mutableListOf(
            listOf("Sales", f2(p.sales)),
            listOf("Add: Closing stock", f2(p.closingStock)),
            listOf("Less: Opening stock", f2(p.openingStock)),
            listOf("Less: Purchases", f2(p.purchases)),
            listOf("Gross Profit", f2(p.grossProfit)),
        )
        // Whole phrases with the ledger inside, so each language orders them its own way ("घटाएं: किराया").
        p.incomes.forEach { rows += listOf(t("Add: {0}", t(it.first)), f2(it.second)) }
        p.expenses.forEach { rows += listOf(t("Less: {0}", t(it.first)), f2(it.second)) }
        return Report(
            "Profit & Loss",
            t("From the start till {0}", now().dateStr()),
            listOf("Particulars", "Amount"),
            listOf(3f, 1.4f),
            1,
            rows,
            listOf(if (p.netProfit >= 0) "Net Profit" else "Net Loss", f2(kotlin.math.abs(p.netProfit))),
        )
    }

    private fun trialBalanceReport(tb: List<Books.Bal>): Report = Report(
        "Trial Balance",
        t("As on {0}", now().dateStr()),
        listOf("Ledger", "Group", "Debit (Dr)", "Credit (Cr)"),
        listOf(2.0f, 1.4f, 1.7f, 1.7f),
        2,
        tb.map {
            listOf(
                it.ledger,
                it.group,
                if (it.amount > 0) f2(it.amount) else "",
                if (it.amount < 0) f2(-it.amount) else "",
            )
        },
        listOf(
            "Total",
            "",
            f2(tb.filter { it.amount > 0 }.sumOf { it.amount }),
            f2(-tb.filter { it.amount < 0 }.sumOf { it.amount }),
        ),
    )

    /** The open ledger as a report, or null when none is open. */
    fun ledgerReport(): Report? = ledger?.let { name ->
        Report(
            "Ledger: $name",
            t("As on {0}", now().dateStr()),
            listOf("Date", "Voucher", "Narration", "Debit (Dr)", "Credit (Cr)", "Balance"),
            listOf(1.3f, 1.4f, 2.6f, 1.2f, 1.2f, 1.5f),
            3,
            ledgerRows.map { (p, run) ->
                listOf(
                    if (p.date == 0L) "Opening" else p.date.dateStr(),
                    "${p.type} ${p.no}".trim(),
                    p.narration,
                    if (p.amount > 0) f2(p.amount) else "",
                    if (p.amount < 0) f2(-p.amount) else "",
                    Books.drCr(run),
                )
            },
        )
    }
}
