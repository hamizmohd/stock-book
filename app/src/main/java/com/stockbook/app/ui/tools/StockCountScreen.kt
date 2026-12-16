@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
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
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.container
import com.stockbook.app.util.*

/**
 * Stock-taking: the store's items with the stock the app has; type what is on the shelf (or scan each piece), see
 * the differences, then apply: one Stock In of what was found over and one Stock Out of what was missing.
 */
@Composable
fun StockCountScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { StockCountViewModel(app.shop, app.entries, app.policy, createSavedStateHandle()) }
    val ui = vm.state
    var confirm by remember { mutableStateOf(false) }
    // Batch scan: every piece on the shelf is scanned in one go; Back ends it.
    val scan = rememberBatchScanner { code, next ->
        val item = vm.scanned(code)
        toast(ctx, if (item == null) t("No item with barcode {0}", code) else t("{0} counted", item.name))
        next()
    }
    Scaffold(
        topBar = {
            BackBar(t("Stock count"), { nav.back() }, subtitle = t("{0} of {1} items counted", ui.counted, ui.total)) {
                IconButton(onClick = scan) { Icon(Icons.Default.QrCodeScanner, t("Scan barcode")) }
            }
        },
        bottomBar = { CountSummary(ui) { confirm = true } },
    ) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            item {
                SearchBox(ui.query, vm::search, t("Search items"))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.L),
                    horizontalArrangement = Arrangement.spacedBy(Space.S),
                ) {
                    listOf(
                        CountFilter.ALL to t("All"),
                        CountFilter.NOT_COUNTED to t("Not counted"),
                        CountFilter.DIFFERENT to t("Different"),
                    ).forEach { (f, label) ->
                        FilterChip(selected = ui.filter == f, onClick = { vm.show(f) }, label = { Text(label) })
                    }
                }
                HowItWorks(
                    "stock-count",
                    "Type what is on the shelf, or scan each piece. The stock changes only when you apply.",
                    "Applying saves the differences as a Stock In and a Stock Out, so they show in each item's history.",
                    modifier = Modifier.padding(Space.L, Space.Xs),
                )
                if (ui.leftOut > 0) {
                    Text(
                        t("{0} batch or serial items aren't listed: adjust them on the item's page.", ui.leftOut),
                        style = SbType.Caption,
                        color = Amber,
                        modifier = Modifier.padding(horizontal = Space.L),
                    )
                }
            }
            items(ui.rows, key = { it.item.id }) { row -> CountRowView(row) { vm.setCount(row.item.id, it) } }
        }
    }
    if (confirm) {
        ConfirmDialog(
            t("Make the stock match your count?"),
            t("{0} items go up and {1} items go down, saved as a Stock In and a Stock Out.", ui.more, ui.less),
            t("Apply count"),
            onDismiss = { confirm = false },
        ) {
            when (val n = vm.apply(System.currentTimeMillis().dateStr())) {
                null -> toast(ctx, t("Only the owner or an admin can change stock"))

                0 -> toast(ctx, t("Nothing to change: the stock already matches"))

                else -> {
                    toast(ctx, tn(n, "{0} bill saved", "{0} bills saved"))
                    nav.back()
                }
            }
        }
    }
}

@Composable
private fun CountRowView(row: CountRow, onCount: (String) -> Unit) {
    val i = row.item
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.L, vertical = Space.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(i.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t("In app: {0}", "${row.inApp.q()} ${i.unit}"), style = SbType.Caption, color = TextMuted)
            if (row.differs) {
                Text(
                    (if (row.diff > 0) "+" else "") + row.diff.q() + " " + i.unit,
                    style = SbType.Caption,
                    fontWeight = FontWeight.SemiBold,
                    color = if (row.diff > 0) InGreen else OutRed,
                )
            }
        }
        Field(row.counted, onCount, t("Counted"), Modifier.width(110.dp), number = true)
    }
}

@Composable
private fun CountSummary(ui: StockCountUiState, onApply: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Surface2).navigationBarsPadding().padding(Space.M),
        verticalArrangement = Arrangement.spacedBy(Space.Xs),
    ) {
        Row {
            Text(
                t("More than in app: {0}", ui.more) + " · " + money(ui.moreValue),
                Modifier.weight(1f),
                style = SbType.BodySmall,
                color = InGreen,
            )
            Text(
                t("Less than in app: {0}", ui.less) + " · " + money(ui.lessValue),
                style = SbType.BodySmall,
                color = OutRed,
            )
        }
        Button(
            onClick = onApply,
            enabled = ui.canApply && ui.more + ui.less > 0,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text(t("Apply count")) }
        if (!ui.canApply) {
            Text(t("Only the owner or an admin can change stock"), style = SbType.Caption, color = TextMuted)
        }
    }
}
