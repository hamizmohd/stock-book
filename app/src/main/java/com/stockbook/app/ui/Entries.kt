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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*

// ======================= Entries list tab =======================

@Composable
fun EntriesTab(nav: NavController) {
    val ctx = LocalContext.current
    val vm = viewModel { EntriesViewModel(ctx.container.shop) }
    val ui = vm.state
    val list = ui.entries
    val typeFilter = ui.typeFilter
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(Space.S))
        PeriodBar(ui.period, ui.from, ui.to, { p, f, t -> vm.onEvent(EntriesEvent.ChangePeriod(p, f, t)) })
        Row(
            Modifier.padding(start = Space.M, end = Space.Xs, top = Space.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SearchBox(ui.query, {
                vm.onEvent(EntriesEvent.Search(it))
            }, t("Search no., party, item"), Modifier.weight(1f))
            EntryTypeFilter(typeFilter) { vm.onEvent(EntriesEvent.Filter(it)) }
            if (ctx.container.policy().canSeeCost) {
                IconButton(enabled = !ui.loading, onClick = {
                    openFile(ctx, "application/pdf") { reportPdf(ctx.container.shop, ctx, vm.report()) }
                }) { Icon(Icons.Default.PictureAsPdf, t("PDF"), tint = TextMuted) }
            }
        }
        HeldBillsRow(nav)
        Row(
            Modifier.padding(horizontal = Space.M, vertical = Space.Xs),
            horizontalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            // The bills' own totals, before returns: Home's "Sales today" takes returns off, so the names differ.
            StatBox(t("Sale bills"), money(ui.sales), Modifier.weight(1f), typeColor(EntryType.SALE))
            val purchases = if (ctx.container.policy().canSeeCost) money(ui.purchases) else t("Hidden")
            StatBox(t("Purchase bills"), purchases, Modifier.weight(1f), typeColor(EntryType.PURCHASE))
        }
        ui.filterLabel?.let { label ->
            Text(
                t("Filter: {0}", t(label)) + "  ✕",
                color = Brand,
                style = SbType.BodySmall,
                modifier = Modifier.padding(horizontal = Space.L).clickable { vm.onEvent(EntriesEvent.Filter("")) },
            )
        }
        val rows = rememberLazyListState()
        TopOnNewSearch(rows, ui.shownFor)
        LazyColumn(state = rows, contentPadding = PaddingValues(bottom = Space.UnderFab)) {
            // Inside the list, so its button can be scrolled to on a small screen or with large text.
            if (ui.loading && list.isEmpty()) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(Space.Xxxl), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (list.isEmpty()) {
                item(key = "empty") { EntriesEmpty(ui) { vm.onEvent(it) } }
            }
            items(list, key = { it.id }) { e -> EntryRow(e) { nav.navigate(Routes.entryView(e.id)) } }
        }
    }
}

/** The filter button of the Entries tab and its list of entry kinds; [typeFilter] is the one now shown. */
@Composable
private fun EntryTypeFilter(typeFilter: String, onPick: (String) -> Unit) {
    var typeMenu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = {
            typeMenu = true
        }) {
            Icon(
                Icons.Default.FilterList,
                t("Filter"),
                tint = if (typeFilter.isNotEmpty()) Brand else TextMuted,
            )
        }
        DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
            (
                listOf("" to t("All entries"), "IN" to t("All stock in"), "OUT" to t("All stock out")) +
                    EntryType.entries.map { it.name to it.label }
                ).forEach { (k, v) ->
                DropdownMenuItem(text = { Text(v) }, leadingIcon = {
                    if (typeFilter == k) {
                        Icon(Icons.Default.Check, null)
                    }
                }, onClick = {
                    onPick(k)
                    typeMenu = false
                })
            }
        }
    }
}

/**
 * Why the list is empty, and the one tap that helps: nothing matches the search or filter (clear them), nothing in
 * this period while other periods have entries (show all), or no entries yet at all.
 */
@Composable
private fun EntriesEmpty(ui: EntriesUiState, onEvent: (EntriesEvent) -> Unit) {
    when {
        ui.query.isNotBlank() || ui.typeFilter.isNotEmpty() -> EmptyState(
            Icons.Default.SearchOff,
            t("Nothing matches"),
            t("Try other words, or clear the search and filter"),
            t("Clear search and filter") to {
                onEvent(EntriesEvent.Search(""))
                onEvent(EntriesEvent.Filter(""))
            },
        )

        ui.allCount > 0 -> EmptyState(
            Icons.Default.EventBusy,
            t("No entries in this period"),
            tn(ui.allCount, "The shop has {0} entry in other periods", "The shop has {0} entries in other periods"),
            t("Show all entries") to { onEvent(EntriesEvent.ChangePeriod(Period.ALL, ui.from, ui.to)) },
        )

        else -> EmptyState(
            Icons.Default.Receipt,
            t("No entries yet"),
            t("Sales, purchases, payments and expenses will show here"),
        )
    }
}

/** Bills on hold at this counter (B4): one row while there are any; tap to see them, pick one up or discard it. */
@Composable
private fun HeldBillsRow(nav: NavController) {
    val app = LocalContext.current.container
    val held = HeldBills.list(app.shop.settings)
    if (held.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.padding(horizontal = Space.M, vertical = Space.Xs).banner(MarigoldSoft).clickable {
            open = true
        }.bannerPadding(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.PauseCircle, null, tint = Amber)
        Spacer(Modifier.width(Space.S))
        Text(
            tn(held.size, "{0} bill on hold", "{0} bills on hold"),
            Modifier.weight(1f),
            fontWeight = FontWeight.SemiBold,
            color = Ink,
        )
        Text(t("Open"), color = Amber, fontWeight = FontWeight.SemiBold)
    }
    if (open) HeldBillsDialog(held, nav) { open = false }
}

@Composable
private fun HeldBillsDialog(held: List<Entry>, nav: NavController, onClose: () -> Unit) {
    val app = LocalContext.current.container
    var discarding by remember { mutableStateOf<Entry?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("Bills on hold")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                held.forEach { e ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            onClose()
                            nav.navigate(Routes.entryHeld(e.type.name, e.id))
                        }.padding(vertical = Space.S),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                app.shop.party(e.partyId)?.name ?: t("Walk-in sale"),
                                fontWeight = FontWeight.SemiBold,
                            )
                            // The time on a line of its own: on a narrow dialog it would wrap into the amount.
                            Text(
                                e.kindLabel + " · " + tn(e.lines.size, "{0} item", "{0} items"),
                                style = SbType.Caption,
                                color = TextMuted,
                            )
                            Text(e.createdAt.dateTimeStr(), style = SbType.Caption, color = TextMuted)
                        }
                        Spacer(Modifier.width(Space.S))
                        AmountText(money(e.billTotal.rupees()), style = SbType.Body)
                        IconButton(onClick = {
                            discarding = e
                        }) { Icon(Icons.Default.Delete, t("Discard"), tint = TextMuted) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(t("Close")) } },
    )
    discarding?.let { e ->
        ConfirmDialog(
            t("Discard this bill?"),
            t("It was never saved, so nothing else changes."),
            t("Discard"),
            onDismiss = { discarding = null },
        ) {
            discarding = null
            HeldBills.release(app.settings, e.id)
        }
    }
}
