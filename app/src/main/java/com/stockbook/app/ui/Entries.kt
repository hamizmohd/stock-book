@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.*
import com.stockbook.app.util.*

// ======================= Entries list tab =======================

@Composable
fun EntriesTab(nav: NavController) {
    val ctx = LocalContext.current
    var period by rememberSaveable { mutableStateOf(Period.MONTH) }
    var from by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var to by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var typeFilter by rememberSaveable { mutableStateOf("") }
    var q by rememberSaveable { mutableStateOf("") }
    var typeMenu by remember { mutableStateOf(false) }
    val range = period.range(from, to)
    val list = remember(Db.revision, Db.storeId, range.first, range.last, typeFilter, q) {
        Db.storeEntries()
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
                q.isBlank() || e.numberStr.contains(
                    q,
                    true,
                ) || (Db.party(e.partyId)?.name?.contains(q, true) == true) ||
                    e.lines.any { it.name.contains(q, true) } || e.remark.contains(q, true)
            }
            .sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt })
    }
    val sales = remember(list) { list.filter { it.type == EntryType.SALE }.sumOf { it.billTotal } }
    val purchases = remember(list) { list.filter { it.type == EntryType.PURCHASE }.sumOf { it.billTotal } }

    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(10.dp))
        PeriodBar(period, from, to, { p, f, t ->
            period = p
            from = f
            to = t
        })
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(q, { q = it }, t("Search no., party, item"), Modifier.weight(1f))
            Box {
                IconButton(onClick = {
                    typeMenu = true
                }) {
                    Icon(Icons.Default.FilterList, "Filter", tint = if (typeFilter.isNotEmpty()) Brand else TextMuted)
                }
                DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
                    (
                        listOf("" to "All entries", "IN" to "All Stock In", "OUT" to "All Stock Out") +
                            EntryType.entries.map { it.name to it.label }
                        ).forEach { (k, v) ->
                        DropdownMenuItem(text = { Text(v) }, leadingIcon = {
                            if (typeFilter ==
                                k
                            ) {
                                Icon(
                                    Icons.Default.Check,
                                    null,
                                )
                            }
                        }, onClick = {
                            typeFilter = k
                            typeMenu = false
                        })
                    }
                }
            }
            IconButton(onClick = {
                val rows = list.map { e ->
                    listOf(
                        e.date.dateStr(),
                        e.numberStr,
                        e.type.label,
                        Db.party(e.partyId)?.name ?: e.otherStoreId?.let { Db.store(it)?.name } ?: "-",
                        if (e.type.noItems) "-" else e.totalQty.q(),
                        inr(e.amount),
                    )
                }
                val r = Report(
                    "All Entries",
                    "${Db.currentStore.name}  •  ${period.describe(from, to)}",
                    listOf("Date", "No.", "Type", "Party / Store", "Qty", "Amount"),
                    listOf(1.5f, 1.1f, 1.5f, 2.6f, 0.9f, 1.4f),
                    4,
                    rows,
                    listOf(
                        tn(list.size, "{0} entry", "{0} entries"),
                        "",
                        "",
                        t("Sales {0} | Purchase {1}", inr(sales), inr(purchases)),
                        "",
                        "",
                    ),
                )
                openFile(ctx, "application/pdf") { reportPdf(ctx, r) }
            }) { Icon(Icons.Default.PictureAsPdf, "PDF", tint = TextMuted) }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatBox(t("Sales"), money(sales), Modifier.weight(1f), InGreen)
            StatBox(t("Purchases"), money(purchases), Modifier.weight(1f), OutRed)
        }
        if (typeFilter.isNotEmpty()) {
            Text(
                "Filter: " +
                    (
                        EntryType.entries.firstOrNull { it.name == typeFilter }?.label
                            ?: if (typeFilter == "IN") "Stock In" else "Stock Out"
                        ) +
                    "  ✕",
                color = Brand,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp).clickable {
                    typeFilter = ""
                },
            )
        }
        if (list.isEmpty()) {
            EmptyState(
                Icons.Default.Receipt,
                t("No transaction added"),
                t("Change the date filter or add a new entry"),
            )
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
            items(list, key = { it.id }) { e -> EntryRow(e) { nav.navigate(Routes.entryView(e.id)) } }
        }
    }
}
