package com.stockbook.app.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val loading: Boolean = false,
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
    private var largeResult by mutableStateOf(EntryQueryResult(emptyList(), 0.0, 0.0, 0, loading = true))
    private var queryJob: Job? = null

    init {
        // Followed in a small shop too: a sync or import can make it a large one while the tab is open.
        viewModelScope.launch {
            snapshotFlow { Triple(shop.dataRevision, shop.storeId, shop.entries.size >= LARGE_SHOP_THRESHOLD) }
                .collectLatest { (_, _, large) -> if (large) refreshLarge() }
        }
    }

    private val list by derivedStateOf {
        filterEntries(
            shop.storeEntries(),
            shop.parties.associate { it.id to it.name },
            shop.storeId,
            period.range(from, to),
            typeFilter,
            query,
        ).entries
    }
    private val sales by derivedStateOf { list.filter { it.type == EntryType.SALE }.sumOf { it.billTotal.rupees() } }
    private val purchases by derivedStateOf {
        list.filter { it.type == EntryType.PURCHASE }.sumOf { it.billTotal.rupees() }
    }

    val state: EntriesUiState
        get() = if (shop.entries.size >= LARGE_SHOP_THRESHOLD) {
            EntriesUiState(
                period, from, to, typeFilter, query,
                largeResult.entries, largeResult.sales, largeResult.purchases,
                largeResult.allCount, largeResult.loading,
            )
        } else {
            EntriesUiState(period, from, to, typeFilter, query, list, sales, purchases, shop.storeEntries().size)
        }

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
        if (shop.entries.size >= LARGE_SHOP_THRESHOLD) refreshLarge()
    }

    private fun refreshLarge() {
        queryJob?.cancel()
        largeResult = EntryQueryResult(emptyList(), 0.0, 0.0, 0, loading = true)
        val revision = shop.dataRevision
        val storeId = shop.storeId
        val range = period.range(from, to)
        val filter = typeFilter
        val search = query
        queryJob = viewModelScope.launch {
            if (search.isNotBlank()) delay(180)
            if (revision != shop.dataRevision || storeId != shop.storeId) return@launch
            // Compose gives us its immutable backing list without copying every bill on Main.
            val entries = shop.entriesSnapshot()
            val partyNames = shop.parties.associate { it.id to it.name }
            val found = withContext(Dispatchers.Default) {
                filterEntries(entries, partyNames, storeId, range, filter, search)
            }
            val sameData = revision == shop.dataRevision && storeId == shop.storeId
            val sameQuery = range == period.range(from, to) && filter == typeFilter && search == query
            if (sameData && sameQuery) {
                largeResult = found
            }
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

private const val LARGE_SHOP_THRESHOLD = 10_000

private data class EntryQueryResult(
    val entries: List<Entry>,
    val sales: Double,
    val purchases: Double,
    val allCount: Int,
    val loading: Boolean = false,
)

/** Pure search/sort work: safe to run on a worker after copying the shop's immutable records. */
private fun filterEntries(
    entries: List<Entry>,
    partyNames: Map<String, String>,
    storeId: String,
    range: LongRange,
    typeFilter: String,
    query: String,
): EntryQueryResult {
    val inStore = entries.filter { it.storeId == storeId }
    val found = inStore.asSequence()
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
            query.isBlank() || e.numberStr.contains(query, true) ||
                (partyNames[e.partyId]?.contains(query, true) == true) ||
                e.lines.any { it.name.contains(query, true) } || e.remark.contains(query, true)
        }
        .sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt })
        .toList()
    return EntryQueryResult(
        found,
        found.filter { it.type == EntryType.SALE }.sumOf { it.billTotal.rupees() },
        found.filter { it.type == EntryType.PURCHASE }.sumOf { it.billTotal.rupees() },
        inStore.size,
    )
}
