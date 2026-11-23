package com.stockbook.app.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.Entry
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.Composition
import com.stockbook.app.util.EInvoice
import com.stockbook.app.util.EWayBill
import com.stockbook.app.util.Period
import com.stockbook.app.util.Report
import com.stockbook.app.util.TallyExport
import com.stockbook.app.util.buildReport

/** What the "Send to CA / Tally" screen shows. */
data class CaUiState(
    val period: Period,
    val from: Long,
    val to: Long,
    /** The period in words ("This Month", "1 Nov 2026 - 30 Nov 2026"). */
    val label: String,
    val businessName: String,
    /** Bills the last e-invoice / e-way bill export left out, with what they need. */
    val missing: List<String>,
    /** The CMP-08 figures, for a shop on the composition scheme; null otherwise. */
    val composition: Composition.Summary?,
)

sealed interface CaEvent {
    data class ChangePeriod(val period: Period, val from: Long, val to: Long) : CaEvent
}

/**
 * Works out the accountant's files for the chosen period. The screen writes them to files and shares them; the
 * contents are made here so they can be tested without a phone.
 */
class CaViewModel(private val shop: ShopQueries) : ViewModel() {
    private var period by mutableStateOf(Period.MONTH)
    private var from by mutableLongStateOf(shop.now())
    private var to by mutableLongStateOf(shop.now())
    private var missing by mutableStateOf<List<String>>(emptyList())

    private val range get() = period.range(from, to)

    private val composition by derivedStateOf {
        if (shop.settings.composition) Composition.summary(shop, range) else null
    }

    val state: CaUiState
        get() = CaUiState(period, from, to, period.describe(from, to), shop.settings.businessName, missing, composition)

    /** A file name part for the period, e.g. "This_Month". */
    val stamp: String get() = period.describe(from, to).replace(Regex("[^A-Za-z0-9]+"), "_")

    fun onEvent(e: CaEvent) {
        when (e) {
            is CaEvent.ChangePeriod -> {
                period = e.period
                from = e.from
                to = e.to
            }
        }
    }

    /** Tally masters XML and vouchers XML for the period, or null when there is nothing to send. */
    fun tally(): Pair<String, String>? {
        val vs = TallyExport.vouchers(shop, shop.entries.filter { it.date in range })
        if (vs.isEmpty()) return null
        return TallyExport.mastersXml(TallyExport.ledgers(shop, vs)) to TallyExport.vouchersXml(vs)
    }

    /** The e-invoice JSON and how many bills went in; bills that need details are listed in the state. */
    fun einvoice(): Pair<String, Int> {
        val (arr, bad) = EInvoice.build(shop, range)
        missing = describe(bad)
        return arr.toString(2) to arr.length()
    }

    /** The e-way bill JSON and how many bills went in; bills that need details are listed in the state. */
    fun eway(): Pair<String, Int> {
        val (obj, bad) = EWayBill.build(shop, range)
        missing = describe(bad)
        return obj.toString(2) to obj.getJSONArray("billLists").length()
    }

    /** The Excel (CSV) reports for the accountant. */
    fun excelReports(): List<Report> = listOf("daybook", "gstr1", "gstpurchase", "hsn", "pnl", "balances").map { k ->
        buildReport(shop, k, range, period.describe(from, to))
    }

    private fun describe(bad: List<Pair<Entry, List<String>>>) =
        bad.map { (e, p) -> "${e.numberStr}: add ${p.joinToString(", ")}" }
}
