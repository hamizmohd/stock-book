@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*

// Barcode / price labels for items, made as a PDF to print.

/** Pick items and how many labels of each; makes an A4 sheet of barcode labels (3 × 8, standard sticker paper). */
@Composable
fun LabelsScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { LabelsViewModel(app.shop, app.items) }
    val ui = vm.state
    Scaffold(
        topBar = {
            BackBar(t("Barcode labels"), { nav.back() }, subtitle = tn(ui.total, "{0} label", "{0} labels"))
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(12.dp)) {
                CheckRow(ui.showPrice, { vm.onEvent(LabelsEvent.ShowPrice(it)) }, t("Show sale price / MRP on labels"))
                Button(onClick = {
                    val withCodes = vm.labelsToPrint()
                    if (withCodes.isEmpty()) {
                        toast(ctx, t("Choose items first"))
                        return@Button
                    }
                    openFile(ctx, "application/pdf") { Labels.pdf(ctx, withCodes, ui.showPrice) }
                }, Modifier.fillMaxWidth().height(52.dp)) { Text(t("Make labels PDF")) }
            }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            item {
                SearchBox(ui.query, { vm.onEvent(LabelsEvent.Search(it)) }, t("Search items"))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AssistChip(
                        onClick = { vm.onEvent(LabelsEvent.OnePerPiece) },
                        label = { Text(t("One per piece in stock")) },
                    )
                    AssistChip(onClick = { vm.onEvent(LabelsEvent.OneEach) }, label = { Text(t("1 each")) })
                    AssistChip(onClick = { vm.onEvent(LabelsEvent.Clear) }, label = { Text(t("Clear")) })
                }
                Text(
                    t("Items without a barcode get a new code automatically."),
                    fontSize = 12.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(16.dp, 6.dp),
                )
            }
            items(ui.rows, key = { it.item.id }) { row ->
                val i = row.item
                val n = row.copies
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(i.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            i.barcode.ifBlank {
                                t("No barcode yet")
                            } + " · " + money(i.salePrice),
                            fontSize = 12.sp,
                            color = TextMuted,
                        )
                    }
                    IconButton(onClick = {
                        vm.onEvent(LabelsEvent.SetCopies(i.id, n - 1))
                    }) { Icon(Icons.Default.RemoveCircleOutline, t("Less")) }
                    Text(n.toString(), Modifier.width(32.dp), fontWeight = FontWeight.Bold)
                    IconButton(onClick = {
                        vm.onEvent(LabelsEvent.SetCopies(i.id, n + 1))
                    }) { Icon(Icons.Default.AddCircleOutline, t("More")) }
                }
            }
        }
    }
}
