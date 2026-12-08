package com.stockbook.app.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.Books
import com.stockbook.app.util.Report
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.f2
import com.stockbook.app.util.t

/** Everything the Accounts screen shows, already worked out. */
data class AccountsUiState(
    /** 0 balance sheet, 1 profit & loss, 2 trial balance, 3 ledgers. */
    val tab: Int,
    val trialBalance: List<Books.Bal>,
    val pnl: Books.Pnl,
    val sheet: Books.Sheet,
    val businessName: String,
    /** The ledger open in the dialog, or null. */
    val ledger: String?,
    /** That ledger's postings with the running balance. */
    val ledgerRows: List<Pair<Books.Posting, Double>>,
) {
    /** The first three tabs can be saved as a PDF. */
    val canExport: Boolean get() = tab < 3
}

sealed interface AccountsEvent {
    data class SelectTab(val tab: Int) : AccountsEvent

    data class OpenLedger(val name: String) : AccountsEvent

    data object CloseLedger : AccountsEvent
}

/** Trial balance, profit & loss, balance sheet and ledgers, rebuilt whenever the shop's records change. */
class AccountsViewModel(private val shop: ShopQueries, private val now: () -> Long = shop::now) : ViewModel() {
    private var tab by mutableIntStateOf(0)
    private var ledger by mutableStateOf<String?>(null)

    // Rebuilt only when a record the books read changes (snapshot state tracks the reads).
    private val trialBalance by derivedStateOf { Books.trialBalance(shop) }
    private val pnl by derivedStateOf { Books.profitAndLoss(shop) }
    private val sheet by derivedStateOf { Books.balanceSheet(shop) }
    private val ledgerRows by derivedStateOf { ledger?.let { Books.ledger(shop, it).second } ?: emptyList() }

    val state: AccountsUiState
        get() = AccountsUiState(tab, trialBalance, pnl, sheet, shop.settings.businessName, ledger, ledgerRows)

    fun onEvent(e: AccountsEvent) {
        when (e) {
            is AccountsEvent.SelectTab -> tab = e.tab
            is AccountsEvent.OpenLedger -> ledger = e.name
            AccountsEvent.CloseLedger -> ledger = null
        }
    }

    /** The open tab as a report (for the PDF and Share buttons); null on the ledgers tab. */
    fun report(): Report? = when (tab) {
        0 -> balanceSheetReport()
        1 -> profitAndLossReport()
        2 -> trialBalanceReport()
        else -> null
    }

    private fun balanceSheetReport(): Report {
        val bs = sheet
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

    private fun profitAndLossReport(): Report {
        val p = pnl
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

    private fun trialBalanceReport(): Report {
        val tb = trialBalance
        return Report(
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
    }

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
