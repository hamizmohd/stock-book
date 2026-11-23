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
    var typeMenu by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(10.dp))
        PeriodBar(ui.period, ui.from, ui.to, { p, f, t -> vm.onEvent(EntriesEvent.ChangePeriod(p, f, t)) })
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(ui.query, {
                vm.onEvent(EntriesEvent.Search(it))
            }, t("Search no., party, item"), Modifier.weight(1f))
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
                            if (typeFilter == k) {
                                Icon(
                                    Icons.Default.Check,
                                    null,
                                )
                            }
                        }, onClick = {
                            vm.onEvent(EntriesEvent.Filter(k))
                            typeMenu = false
                        })
                    }
                }
            }
            IconButton(onClick = {
                openFile(ctx, "application/pdf") { reportPdf(ctx.container.shop, ctx, vm.report()) }
            }) { Icon(Icons.Default.PictureAsPdf, "PDF", tint = TextMuted) }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatBox(t("Sales"), money(ui.sales), Modifier.weight(1f), InGreen)
            StatBox(t("Purchases"), money(ui.purchases), Modifier.weight(1f), OutRed)
        }
        ui.filterLabel?.let { label ->
            Text(
                "Filter: $label  ✕",
                color = Brand,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp).clickable { vm.onEvent(EntriesEvent.Filter("")) },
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
