package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.container
import com.stockbook.app.data.Item
import com.stockbook.app.data.UnitFix
import com.stockbook.app.util.*

/**
 * F8: correcting an item whose main unit was set wrongly ([UnitFix]). The owner says what the main unit really is and,
 * when its size differs, how the two compare; the screen shows the result before anything changes.
 */
@Composable
fun UnitFixScreen(nav: NavController, id: String) {
    val ctx = LocalContext.current
    val app = ctx.container
    val item = app.shop.item(id)
    if (item == null || !app.policy().canFixUnits) {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    // The likeliest mistake first: the units the wrong way round ("1 PCS = 12 BOX" for a box of twelve).
    val swap = item.hasSecUnit
    var unit by rememberSaveable { mutableStateOf(if (swap) item.secUnit else "") }
    var sameSize by rememberSaveable { mutableStateOf(false) }
    var count by rememberSaveable { mutableStateOf(if (swap) item.conversion.field() else "") }
    var newIsBigger by rememberSaveable { mutableStateOf(true) }
    var confirm by remember { mutableStateOf(false) }

    val n = num(count)
    val factor = factorOf(sameSize, n, newIsBigger)
    val result = remember(unit, factor, app.shop.dataRevision) { app.items.planUnitFix(id, unit, factor) }
    val plan = (result as? UnitFix.Result.Ok)?.plan
    val newUnit = unit.trim().uppercase()

    Scaffold(
        topBar = { BackBar(t("Fix units"), { nav.back() }, subtitle = item.name) },
        bottomBar = {
            Row(Modifier.fillMaxWidth().background(Surface2).navigationBarsPadding().imePadding().padding(12.dp)) {
                Button(
                    onClick = { confirm = true },
                    Modifier.fillMaxWidth().height(52.dp),
                    enabled = plan != null,
                ) { Text(t("Fix units")) }
            }
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                t(
                    "Use this when the main unit was set wrongly. The goods in stock stay the same and saved bills " +
                        "keep their amounts; only how quantities read changes.",
                ),
                color = TextMuted,
                fontSize = 14.sp,
            )
            NowCard(item, app.shop.stockOf(id), app.items.billsWith(id))
            SectionTitle(t("The right main unit"))
            UnitField(unit, { unit = it }, t("Main unit"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!sameSize, { sameSize = false }, { Text(t("A different size")) })
                FilterChip(sameSize, { sameSize = true }, { Text(t("Only the name was wrong")) })
            }
            if (!sameSize) {
                SizeRow(item.unit, newUnit, count, { count = it }, newIsBigger) { newIsBigger = !newIsBigger }
            }
            if (plan != null) {
                AfterCard(plan, app.policy().canSeeCost)
            } else if (newUnit.isNotEmpty() && (sameSize || n > 0)) {
                // Only once something has been typed: an empty form isn't an error.
                Text(t((result as UnitFix.Result.Refused).reason), color = OutRed, fontSize = 14.sp)
            }
        }
    }
    if (confirm && plan != null) {
        FixConfirm(item.name, plan, { confirm = false }) {
            confirm = false
            if (app.items.fixUnits(id, unit, factor).ok) {
                toast(ctx, t("Units fixed"))
                nav.back()
            }
        }
    }
}

/** How many of the old main unit make one new one: 1 for a new name, the count either way round, 0 when not typed. */
private fun factorOf(sameSize: Boolean, count: Double, newIsBigger: Boolean): Double = when {
    sameSize -> 1.0
    count <= 0.0 -> 0.0
    newIsBigger -> count
    else -> 1 / count
}

@Composable
private fun FixConfirm(name: String, plan: UnitFix.Plan, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    ConfirmDialog(
        t("Change {0} to {1}?", name, plan.item.unit),
        tn(
            plan.entries.size,
            "{0} saved bill will show its quantity in {1}. Its amount, GST and your stock stay the same. " +
                "Other phones get the change when they sync.",
            "{0} saved bills will show their quantity in {1}. Their amounts, GST and your stock stay the same. " +
                "Other phones get the change when they sync.",
            plan.item.unit,
        ),
        confirm = t("Fix units"),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

/** The item as it is: its units, stock and how many bills have it. */
@Composable
private fun NowCard(item: Item, stock: Double, bills: Int) {
    InfoCard(Modifier.fillMaxWidth()) {
        Text(t("Now"), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(t("Main unit: {0}", item.unit))
        if (item.hasSecUnit) Text("1 ${item.unit} = ${item.conversion.q()} ${item.secUnit}")
        Text(t("Stock: {0}", "${stock.q()} ${item.unit}"))
        Text(tn(bills, "On {0} saved bill", "On {0} saved bills"), color = TextMuted)
    }
}

/** "1 BOX = [12] PCS", or the other way round when the new unit is the smaller one. */
@Composable
private fun SizeRow(
    oldUnit: String,
    newUnit: String,
    count: String,
    onCount: (String) -> Unit,
    newIsBigger: Boolean,
    onSwap: () -> Unit,
) {
    val shownNew = newUnit.ifEmpty { t("new unit") }
    val (left, right) = if (newIsBigger) shownNew to oldUnit else oldUnit to shownNew
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("1 $left =", fontWeight = FontWeight.Medium)
        Field(count, onCount, t("How many"), Modifier.weight(1f), number = true)
        Text(right, fontWeight = FontWeight.Medium)
    }
    TextButton(onClick = onSwap) {
        Icon(Icons.Default.SwapHoriz, null)
        Spacer(Modifier.width(6.dp))
        Text(t("The other way round"))
    }
}

/** What the item will be, before anything changes. */
@Composable
private fun AfterCard(plan: UnitFix.Plan, canSeeCost: Boolean) {
    val i = plan.item
    val ctx = LocalContext.current
    val stock = ctx.container.shop.stockOf(i.id) / plan.factor
    InfoCard(Modifier.fillMaxWidth()) {
        Text(t("After the change"), fontWeight = FontWeight.Bold, color = InGreen)
        Spacer(Modifier.height(6.dp))
        val inSecond = if (i.hasSecUnit) " (${(stock * i.conversion).q()} ${i.secUnit})" else ""
        Text(t("Stock: {0}", "${stock.q()} ${i.unit}") + inSecond)
        Text(if (i.hasSecUnit) "1 ${i.unit} = ${i.conversion.q()} ${i.secUnit}" else t("No second unit"))
        if (i.salePrice > 0) Text(t("Sale price: {0} per {1}", money(i.salePrice), i.unit))
        if (canSeeCost && i.purchasePrice > 0) Text(t("Purchase price: {0} per {1}", money(i.purchasePrice), i.unit))
        Text(
            tn(
                plan.entries.size,
                "{0} saved bill will read in {1}; amounts stay the same",
                "{0} saved bills will read in {1}; amounts stay the same",
                i.unit,
            ),
            color = TextMuted,
        )
    }
}
