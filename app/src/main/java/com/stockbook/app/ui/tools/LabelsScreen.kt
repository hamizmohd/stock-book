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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*

// Barcode / price labels for items, made as a PDF to print.

/**
 * Pick items and how many labels of each, the label paper (A4 sticker sheets, a roll for a label printer, or shelf
 * price tags) and what the labels show; then make a PDF or print on the Bluetooth receipt printer.
 */
@Composable
fun LabelsScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { LabelsViewModel(app.shop, app.items, app.settings) }
    val ui = vm.state
    var pickPaper by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            BackBar(
                t("Labels & price tags"),
                { nav.back() },
                subtitle = tn(ui.total, "{0} label", "{0} labels") + " · " + tn(ui.pages, "{0} page", "{0} pages"),
            )
        },
        bottomBar = {
            LabelsBar(ui, vm, onPaper = { pickPaper = true }) { thermal ->
                val chosen = vm.labelsToPrint()
                when {
                    chosen.isEmpty() -> toast(ctx, t("Choose items first"))

                    thermal -> {
                        toast(ctx, t("Printing…"))
                        val bytes = ThermalPrinter.labels(app.shop, chosen, vm.printOptions)
                        ThermalPrinter.send(app.shop, ctx, bytes) { err -> toast(ctx, t(err ?: "Printed")) }
                    }

                    else -> openFile(ctx, "application/pdf") { Labels.pdf(ctx, chosen, vm.printOptions) }
                }
            }
        },
    ) { pad -> LabelsList(ui, vm, Modifier.padding(pad)) }
    if (pickPaper) {
        PickerDialog(
            t("Label paper"),
            Labels.Layout.entries,
            { t(it.title) },
            onDismiss = { pickPaper = false },
        ) { vm.onEvent(LabelsEvent.Paper(it)) }
    }
}

/** The paper, what the labels show, and the two ways to print them. */
@Composable
private fun LabelsBar(
    ui: LabelsUiState,
    vm: LabelsViewModel,
    onPaper: () -> Unit,
    onPrint: (thermal: Boolean) -> Unit,
) {
    val o = ui.options
    Column(Modifier.fillMaxWidth().background(Surface2).navigationBarsPadding().padding(Space.M)) {
        PickField(t("Label paper"), t(o.layout.title)) { onPaper() }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            if (!o.layout.tag) {
                FilterChip(o.showPrice, { vm.onEvent(LabelsEvent.ShowPrice(!o.showPrice)) }, { Text(t("Price")) })
            }
            FilterChip(o.showMrp, { vm.onEvent(LabelsEvent.ShowMrp(!o.showMrp)) }, { Text(t("MRP")) })
            FilterChip(
                o.shopName.isNotEmpty(),
                { vm.onEvent(LabelsEvent.ShowShop(o.shopName.isEmpty())) },
                { Text(t("Shop name")) },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            if (vm.printerSet) {
                OutlinedButton(onClick = { onPrint(true) }, Modifier.weight(1f).height(52.dp)) {
                    Icon(Icons.Default.Print, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(Space.Xs))
                    Text(t("Print"))
                }
            }
            Button(onClick = { onPrint(false) }, Modifier.weight(1f).height(52.dp)) {
                Icon(Icons.Default.PictureAsPdf, null, Modifier.size(18.dp))
                Spacer(Modifier.width(Space.Xs))
                Text(t("Make PDF"))
            }
        }
    }
}

/** The items to choose from, how many labels of each, and quick ways to fill the counts. */
@Composable
private fun LabelsList(ui: LabelsUiState, vm: LabelsViewModel, modifier: Modifier) {
    LazyColumn(modifier) {
        item {
            HowItWorks(
                "labels",
                "Choose items and how many labels of each, then print them or make a PDF for label paper.",
                "Items without a barcode get a new code automatically.",
                modifier = Modifier.padding(Space.L, Space.S),
            )
            SearchBox(ui.query, { vm.onEvent(LabelsEvent.Search(it)) }, t("Search items"))
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.L),
                horizontalArrangement = Arrangement.spacedBy(Space.S),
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
                style = SbType.Caption,
                color = TextMuted,
                modifier = Modifier.padding(Space.L, Space.Xs),
            )
        }
        items(ui.rows, key = { it.item.id }) { row ->
            val i = row.item
            val n = row.copies
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.L, vertical = Space.Xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(i.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        i.barcode.ifBlank {
                            t("No barcode yet")
                        } + " · " + money(i.salePrice),
                        style = SbType.Caption,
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
