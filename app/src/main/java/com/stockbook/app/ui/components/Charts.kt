package com.stockbook.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.Trends
import com.stockbook.app.util.money
import com.stockbook.app.util.t
import kotlin.math.abs

/**
 * A bar chart of [bars] (backlog 14). Bars below zero (a month with a loss) hang under the zero line in red. Tapping
 * a bar selects it; the selected bar is drawn in full colour, the others lighter. Screen readers hear every bar's
 * label and value.
 */
@Composable
fun BarChart(
    bars: List<Trends.Bar>,
    color: Color,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val max = bars.maxOfOrNull { it.value }?.coerceAtLeast(0.0) ?: 0.0
    val min = bars.minOfOrNull { it.value }?.coerceAtMost(0.0) ?: 0.0
    val span = (max - min).takeIf { it > 0.0 } ?: 1.0
    val said = bars.joinToString(", ") { "${it.label} ${money(it.value)}" }
    // A3: the bars rise from the zero line when the chart opens or its figures change. Read only while drawing, so
    // the rise redraws the chart without recomposing it.
    val still = LocalReducedMotion.current
    val grow = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(bars) {
        if (!still) {
            grow.snapTo(0f)
            grow.animateTo(1f, Motion.enter(Motion.EMPHASISED))
        }
    }
    Column(modifier.semantics { contentDescription = said }) {
        Canvas(
            Modifier.fillMaxWidth().height(120.dp).pointerInput(bars.size) {
                detectTapGestures { p ->
                    val slot = size.width / bars.size.coerceAtLeast(1)
                    onSelect((p.x / slot).toInt().coerceIn(0, bars.lastIndex))
                }
            },
        ) {
            val slot = size.width / bars.size.coerceAtLeast(1)
            val barW = slot * 0.56f
            val zeroY = (size.height * (max / span)).toFloat()
            drawLine(Hairline, Offset(0f, zeroY), Offset(size.width, zeroY), 1.dp.toPx())
            val stub = 3.dp.toPx()
            bars.forEachIndexed { i, b ->
                val x = i * slot + (slot - barW) / 2
                if (b.value == 0.0) {
                    // A month with nothing still shows, as a short grey mark on the line.
                    drawRoundRect(Hairline, Offset(x, zeroY - stub), Size(barW, stub), CornerRadius(stub / 2, stub / 2))
                    return@forEachIndexed
                }
                val h = (size.height * (abs(b.value) / span)).toFloat().coerceAtLeast(2f) * grow.value
                val loss = b.value < 0
                val base = if (loss) OutRed else color
                val fill = if (i == selected) base else base.copy(alpha = .35f)
                val top = if (loss) zeroY else zeroY - h
                drawRoundRect(fill, Offset(x, top), Size(barW, h), CornerRadius(6.dp.toPx(), 6.dp.toPx()))
            }
        }
        Spacer(Modifier.height(Space.Xs))
        Row(Modifier.fillMaxWidth()) {
            bars.forEachIndexed { i, b ->
                Text(
                    b.label,
                    Modifier.weight(1f),
                    style = SbType.Caption,
                    textAlign = TextAlign.Center,
                    color = if (i == selected) Ink else TextMuted,
                    fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Sales, profit or money received over the last months ([monthly]) or days, with the chosen bar's figure on top.
 * [showProfit] is false for staff who may not see costs.
 */
class TrendsState(private val shop: ShopQueries, private val monthly: Boolean) {
    var measure by mutableStateOf(Trends.Measure.SALES)
        private set
    val bars by derivedStateOf { if (monthly) Trends.months(shop, measure) else Trends.days(shop, measure) }
    var selected by mutableIntStateOf(if (monthly) 5 else 6)
        private set

    fun selectMeasure(next: Trends.Measure) {
        measure = next
        selected = if (monthly) 5 else 6
    }

    fun selectBar(index: Int) {
        selected = index
    }
}

@Composable
fun TrendsCard(
    shop: ShopQueries,
    monthly: Boolean,
    showProfit: Boolean,
    modifier: Modifier = Modifier,
    state: TrendsState = remember(shop, monthly) { TrendsState(shop, monthly) },
) {
    val measure = state.measure
    val bars = state.bars
    val selected = state.selected
    val chosen = bars.getOrNull(selected)
    val measures = Trends.Measure.entries.filter { it != Trends.Measure.PROFIT || showProfit }
    Column(modifier.fillMaxWidth().softCard(Corners.Panel).padding(Space.L)) {
        Text(
            t(if (monthly) "Last 6 months" else "Last 7 days"),
            style = SbType.BodySmall,
            color = TextMuted,
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(vertical = Space.Xs),
            horizontalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            measures.forEach { m ->
                FilterChip(measure == m, { state.selectMeasure(m) }, { Text(t(m.title)) })
            }
        }
        if (chosen != null) {
            Text(
                (if (monthly) chosen.label else t("Day {0}", chosen.label)) + " · " + t(measure.title),
                style = SbType.Caption,
                color = TextMuted,
            )
            AmountText(
                money(chosen.value),
                style = SbType.H2,
                color = if (chosen.value < 0) OutRed else Ink,
            )
            Spacer(Modifier.height(Space.S))
        }
        val color = when (measure) {
            Trends.Measure.SALES -> Brand
            Trends.Measure.PROFIT -> InGreen
            Trends.Measure.RECEIVED -> InGreen
            Trends.Measure.PURCHASES -> Amber
        }
        BarChart(bars, color, selected, state::selectBar)
    }
}
