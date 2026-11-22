package com.stockbook.app.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.Period
import com.stockbook.app.util.REPORT_KINDS
import com.stockbook.app.util.Report
import com.stockbook.app.util.ReportKind
import com.stockbook.app.util.buildReport

/** The list of reports: only the store's name to show in the bar. */
data class ReportsUiState(val storeName: String)

class ReportsViewModel(private val shop: ShopQueries) : ViewModel() {
    val state: ReportsUiState get() = ReportsUiState(shop.currentStore.name)
}

/** One report on screen: which report, the period chosen, and the report itself, already built. */
data class ReportUiState(val kind: ReportKind, val period: Period, val from: Long, val to: Long, val report: Report)

sealed interface ReportEvent {
    data class ChangePeriod(val period: Period, val from: Long, val to: Long) : ReportEvent
}

/** Builds report [key] for the chosen period; built again only when the shop's data or the period changes. */
class ReportViewModel(private val shop: ShopQueries, key: String) : ViewModel() {
    private val kind = REPORT_KINDS.firstOrNull { it.key == key } ?: REPORT_KINDS.first()
    private var period by mutableStateOf(Period.MONTH)
    private var from by mutableLongStateOf(shop.now())
    private var to by mutableLongStateOf(shop.now())

    private val report by derivedStateOf {
        val range = if (kind.usesPeriod) period.range(from, to) else Period.ALL.range()
        buildReport(shop, kind.key, range, if (kind.usesPeriod) period.describe(from, to) else "")
    }

    val state: ReportUiState get() = ReportUiState(kind, period, from, to, report)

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
