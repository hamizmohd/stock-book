package com.stockbook.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.Period
import com.stockbook.app.util.REPORT_KINDS
import com.stockbook.app.util.Report
import com.stockbook.app.util.ReportKind
import com.stockbook.app.util.buildReport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The list of reports: only the store's name to show in the bar. */
data class ReportsUiState(val storeName: String)

class ReportsViewModel(private val shop: ShopQueries) : ViewModel() {
    val state: ReportsUiState get() = ReportsUiState(shop.currentStore.name)
}

/**
 * One report on screen: which report, the period chosen, and the report itself once built ([report] is null and
 * [loading] true the first time, while it is being added up).
 */
data class ReportUiState(
    val kind: ReportKind,
    val period: Period,
    val from: Long,
    val to: Long,
    val report: Report?,
    val loading: Boolean,
    /** [report] as the phone shows it, worked out with it off the main thread. */
    val shown: ShownReport? = null,
)

sealed interface ReportEvent {
    data class ChangePeriod(val period: Period, val from: Long, val to: Long) : ReportEvent
}

/**
 * Builds report [key] for the chosen period on [worker] (a year of bills takes a while on a cheap phone, so not on
 * the main thread); built again only when the shop's data or the period changes. The last report stays on screen
 * while the next one is built.
 */
class ReportViewModel(
    private val shop: ShopQueries,
    key: String,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    /** The dates to open on ("Ask StockBook" opens a report on the dates it answered for); null: this month. */
    start: LongRange? = null,
) : ViewModel() {
    private val kind = REPORT_KINDS.firstOrNull { it.key == key } ?: REPORT_KINDS.first()
    private var period by mutableStateOf(start?.let(::periodOf) ?: Period.MONTH)
    private var from by mutableLongStateOf(start?.first ?: shop.now())
    private var to by mutableLongStateOf(start?.last ?: shop.now())

    private var report by mutableStateOf<Report?>(null)
    private var shown by mutableStateOf<ShownReport?>(null)
    private var loading by mutableStateOf(true)

    init {
        viewModelScope.launch {
            // Any change to the data (revision), the settings or the period builds the report again.
            snapshotFlow {
                Triple(period.range(from, to), period.describe(from, to), shop.dataRevision to shop.settings)
            }
                .collectLatest { (range, label) ->
                    loading = true
                    val built = withContext(worker) {
                        val r = if (kind.usesPeriod) {
                            buildReport(shop, kind.key, range, label)
                        } else {
                            buildReport(shop, kind.key, Period.ALL.range(), "")
                        }
                        r to ShownReport(r)
                    }
                    report = built.first
                    shown = built.second
                    loading = false
                }
        }
    }

    val state: ReportUiState get() = ReportUiState(kind, period, from, to, report, loading, shown)

    private companion object {
        /** The named period with exactly these dates ("This month"), or Custom for others (last week, last year). */
        fun periodOf(range: LongRange): Period =
            Period.entries.firstOrNull { it != Period.CUSTOM && it.range() == range } ?: Period.CUSTOM
    }

    fun onEvent(e: ReportEvent) {
        when (e) {
            is ReportEvent.ChangePeriod -> {
                period = e.period
                from = e.from
                to = e.to
            }
        }
    }
}
