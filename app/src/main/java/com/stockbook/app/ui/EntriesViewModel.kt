package com.stockbook.app.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.Period
import com.stockbook.app.util.Report
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.inr
import com.stockbook.app.util.q
import com.stockbook.app.util.t
import com.stockbook.app.util.tn

/** What the Entries tab shows: the filters and the entries that pass them, with the sales and purchase totals. */
data class EntriesUiState(
    val period: Period,
    val from: Long,
    val to: Long,
    /** "" all, "IN" stock in, "OUT" stock out, or an [EntryType] name. */
    val typeFilter: String,
    val query: String,
    val entries: List<Entry>,
    val sales: Double,
    val purchases: Double,
    /** How many entries the store has in all (so an empty period isn't mistaken for an empty shop). */
    val allCount: Int = 0,
) {
    /** The filter in words, or null when none is set. */
    val filterLabel: String?
        get() = when {
            typeFilter.isEmpty() -> null
            typeFilter == "IN" -> "Stock In"
            typeFilter == "OUT" -> "Stock Out"
            else -> EntryType.entries.firstOrNull { it.name == typeFilter }?.label
        }
}

sealed interface EntriesEvent {
    data class ChangePeriod(val period: Period, val from: Long, val to: Long) : EntriesEvent

    data class Search(val text: String) : EntriesEvent

    data class Filter(val type: String) : EntriesEvent
}

/** The current store's entries for a period, filtered by type and searched by number, party, item or remark. */
class EntriesViewModel(private val shop: ShopQueries) : ViewModel() {
    private var period by mutableStateOf(Period.MONTH)
    private var from by mutableLongStateOf(shop.now())
    private var to by mutableLongStateOf(shop.now())
    private var typeFilter by mutableStateOf("")
    private var query by mutableStateOf("")

    private val list by derivedStateOf {
        val range = period.range(from, to)
        val q = query
        shop.storeEntries()
            .filter { it.date in range }
            .filter {
                when (typeFilter) {
                    "" -> true
                    "IN" -> it.type.stockSign > 0
                    "OUT" -> it.type.stockSign < 0
                    else -> it.type.name == typeFilter
                }
            }
            .filter { e ->
                q.isBlank() ||
                    e.numberStr.contains(q, true) ||
                    (shop.party(e.partyId)?.name?.contains(q, true) == true) ||
                    e.lines.any { it.name.contains(q, true) } ||
                    e.remark.contains(q, true)
            }
            .sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt })
    }
    private val sales by derivedStateOf { list.filter { it.type == EntryType.SALE }.sumOf { it.billTotal.rupees() } }
    private val purchases by derivedStateOf {
        list.filter { it.type == EntryType.PURCHASE }.sumOf { it.billTotal.rupees() }
    }

    val state: EntriesUiState
        get() = EntriesUiState(period, from, to, typeFilter, query, list, sales, purchases, shop.storeEntries().size)

    fun onEvent(e: EntriesEvent) {
        when (e) {
            is EntriesEvent.ChangePeriod -> {
                period = e.period
                from = e.from
                to = e.to
            }

            is EntriesEvent.Search -> query = e.text

            is EntriesEvent.Filter -> typeFilter = e.type
        }
    }

    /** The entries on screen as a report (the PDF button). */
    fun report(): Report {
        val s = state
        return Report(
            "All Entries",
            "${t(shop.currentStore.name)}  •  ${s.period.describe(s.from, s.to)}",
            listOf("Date", "No.", "Type", "Party / Store", "Qty", "Amount"),
            listOf(1.5f, 1.1f, 1.5f, 2.6f, 0.9f, 1.4f),
            4,
            s.entries.map { e ->
                listOf(
                    e.date.dateStr(),
                    e.numberStr,
                    e.kindLabel,
                    shop.party(e.partyId)?.name ?: e.otherStoreId?.let { shop.store(it)?.name?.let(::t) } ?: "-",
                    if (e.type.noItems) "-" else e.totalQty.q(),
                    inr(e.amount.rupees()),
                )
            },
            listOf(
                tn(s.entries.size, "{0} entry", "{0} entries"),
                "",
                "",
                t("Sales {0} | Purchase {1}", inr(s.sales), inr(s.purchases)),
                "",
                "",
            ),
        )
    }
}
