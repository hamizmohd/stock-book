@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.Batch
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.*
import java.io.File

// The item page's cards for serial numbers, variants, production and batches (ItemDetailScreen lays them out).

/** Serial numbers / IMEIs of this item still in stock. */
@Composable
internal fun SerialsCard(serials: Collection<String>) {
    InfoCard(Modifier.fillMaxWidth()) {
        Text(t("Serial no. / IMEI in stock ({0})", serials.size), fontWeight = FontWeight.SemiBold)
        if (serials.isEmpty()) {
            Text(t("None"), color = TextMuted, style = SbType.BodySmall)
        } else {
            Text(serials.joinToString(", "), style = SbType.BodySmall)
        }
    }
}

/** The other sizes / colours in the item's variant group with their stock; tapping one opens it. */
@Composable
internal fun VariantsCard(item: Item, siblings: List<Item>, stock: Map<String, Double>, onOpen: (String) -> Unit) {
    InfoCard(Modifier.fillMaxWidth()) {
        Text(t("Variants of {0}", item.variantGroup), fontWeight = FontWeight.SemiBold)
        siblings.forEach { v ->
            Row(
                Modifier.fillMaxWidth().clickable(enabled = v.id != item.id) {
                    onOpen(v.id)
                }.padding(vertical = Space.Xs),
            ) {
                Text(
                    listOf(v.size, v.color).filter { it.isNotBlank() }.joinToString(" / ").ifBlank { v.name },
                    Modifier.weight(1f),
                    fontWeight = if (v.id == item.id) FontWeight.Bold else FontWeight.Normal,
                )
                Text("${(stock[v.id] ?: 0.0).q()} ${v.unit}")
            }
        }
        Text(t("Total: {0}", siblings.sumOf { stock[it.id] ?: 0.0 }.q()), fontWeight = FontWeight.Medium)
    }
}

/**
 * Making the item from its raw materials (bill of materials): what the quantity needs against what is in stock (red
 * when short), and, for a role that may add stock, a quantity and a Make button.
 */
@Composable
internal fun ProductionCard(item: Item, shop: ShopQueries, canMake: Boolean, onMake: (Double) -> Unit) {
    var makeQty by remember { mutableStateOf("1") }
    val st = shop.stockMap()
    InfoCard(Modifier.fillMaxWidth()) {
        Text(t("Make / Production"), fontWeight = FontWeight.SemiBold)
        Text(t("Raw materials for 1 {0}:", item.unit), style = SbType.BodySmall, color = TextMuted)
        item.bom.forEach { b ->
            val r = shop.item(b.itemId) ?: return@forEach
            val need = b.qty * num(makeQty)
            val have = st[r.id] ?: 0.0
            Row {
                Text(r.name, Modifier.weight(1f))
                Text(
                    "${need.q()} / ${have.q()} ${r.unit}",
                    color = if (need > have + 1e-9) OutRed else TextMuted,
                    style = SbType.BodySmall,
                )
            }
        }
        if (canMake) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                Field(makeQty, { makeQty = it }, t("Quantity to make"), Modifier.weight(1f), number = true)
                Button(onClick = { onMake(num(makeQty)) }) { Text(t("Make")) }
            }
        }
    }
}

/** Batches with stock left, with expiry: red once expired, amber within 30 days. */
@Composable
internal fun BatchesCard(item: Item, batches: List<Batch>) {
    val now = System.currentTimeMillis()
    InfoCard(Modifier.fillMaxWidth()) {
        Text(t("Batches"), fontWeight = FontWeight.SemiBold)
        val bs = batches.filter { kotlin.math.abs(it.qty) > 0.0001 }
        if (bs.isEmpty()) Text(t("No batch in stock"), color = TextMuted, style = SbType.BodySmall)
        bs.forEach { b ->
            val soon = b.expiry in 1..(now + 30L * 86_400_000L)
            Row(Modifier.padding(vertical = Space.Xs), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(b.name.ifBlank { "No batch" }, fontWeight = FontWeight.Medium)
                    if (b.expiry > 0) {
                        Text(
                            (if (b.expiry < now) "Expired " else "Expires ") + b.expiry.dateStr(),
                            style = SbType.Caption,
                            color = when {
                                b.expiry < now -> OutRed
                                soon -> Amber
                                else -> TextMuted
                            },
                        )
                    }
                }
                Text("${b.qty.q()} ${item.unit}", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
