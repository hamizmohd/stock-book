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
import com.stockbook.app.data.Party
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
    /** The answer to the latest search or filter isn't ready yet: the rows are still the last one's. */
    val loading: Boolean = false,
    /** The store, period, filter and search the rows are for. */
    val shownFor: String = "",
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
    private var largeResult by mutableStateOf(EntryQueryResult(emptyList(), 0.0, 0.0, 0, "", loading = true))
    private var queryJob: Job? = null

    init {
        // Followed in a small shop too: a sync or import can make it a large one while the tab is open.
        viewModelScope.launch {
            snapshotFlow { Triple(shop.dataRevision, shop.storeId, shop.entries.size >= BACKGROUND_FROM) }
                .collectLatest { (_, _, large) -> if (large) refreshLarge() }
        }
    }

    /** What the list is asked for now. */
    private val asked get() = EntrySearch(shop.storeId, period.range(from, to), typeFilter, query)

    private val list by derivedStateOf { filterEntries(shop.storeEntries(), shop.parties, asked).entries }
    private val sales by derivedStateOf { list.filter { it.type == EntryType.SALE }.sumOf { it.billTotal.rupees() } }
    private val purchases by derivedStateOf {
        list.filter { it.type == EntryType.PURCHASE }.sumOf { it.billTotal.rupees() }
    }

    val state: EntriesUiState
        get() = if (shop.entries.size >= BACKGROUND_FROM) {
            EntriesUiState(
                period, from, to, typeFilter, query,
                largeResult.entries, largeResult.sales, largeResult.purchases,
                largeResult.allCount, largeResult.loading, largeResult.shownFor,
            )
        } else {
            EntriesUiState(
                period, from, to, typeFilter, query, list, sales, purchases, shop.storeEntries().size,
                shownFor = asked.toString(),
            )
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
        if (shop.entries.size >= BACKGROUND_FROM) refreshLarge()
    }

    /** Finds the entries again off the UI thread; the rows on screen stay until then (unless it is another store). */
    private fun refreshLarge() {
        queryJob?.cancel()
        val revision = shop.dataRevision
        val search = asked
        largeResult = largeResult.takeIf { it.storeId == search.storeId }?.copy(loading = true)
            ?: EntryQueryResult(emptyList(), 0.0, 0.0, 0, search.storeId, loading = true)
        queryJob = viewModelScope.launch {
            // While typing, only the last letter's search is worth doing.
            if (search.query.isNotBlank()) delay(TYPING_PAUSE_MS)
            // Compose gives us its immutable backing lists without copying every record on Main.
            val entries = shop.entriesSnapshot()
            val parties = shop.parties.toList()
            val found = withContext(Dispatchers.Default) { filterEntries(entries, parties, search) }
            if (revision == shop.dataRevision && search == asked) largeResult = found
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

private const val TYPING_PAUSE_MS = 80L

private data class EntrySearch(val storeId: String, val range: LongRange, val typeFilter: String, val query: String)

private data class EntryQueryResult(
    val entries: List<Entry>,
    val sales: Double,
    val purchases: Double,
    val allCount: Int,
    val storeId: String,
    val shownFor: String = "",
    val loading: Boolean = false,
)

/** Pure search/sort work: safe to run on a worker after copying the shop's immutable records. */
private fun filterEntries(entries: List<Entry>, parties: List<Party>, search: EntrySearch): EntryQueryResult {
    val query = search.query
    val inStore = entries.filter { it.storeId == search.storeId }
    val named = if (query.isBlank()) {
        emptySet()
    } else {
        parties.filter { it.name.contains(query, true) }.mapTo(HashSet()) { it.id }
    }
    val found = inStore.asSequence()
        .filter { it.date in search.range }
        .filter {
            when (search.typeFilter) {
                "" -> true
                "IN" -> it.type.stockSign > 0
                "OUT" -> it.type.stockSign < 0
                else -> it.type.name == search.typeFilter
            }
        }
        .filter { e ->
            query.isBlank() || e.partyId in named || e.numberStr.contains(query, true) ||
                e.lines.any { it.name.contains(query, true) } || e.remark.contains(query, true)
        }
        .sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt })
        .toList()
    return EntryQueryResult(
        found,
        found.filter { it.type == EntryType.SALE }.sumOf { it.billTotal.rupees() },
        found.filter { it.type == EntryType.PURCHASE }.sumOf { it.billTotal.rupees() },
        inStore.size,
        search.storeId,
        shownFor = search.toString(),
    )
}
