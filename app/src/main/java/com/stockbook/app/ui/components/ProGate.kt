package com.stockbook.app.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockbook.app.container
import com.stockbook.app.data.Pro
import com.stockbook.app.data.ProFeature
import com.stockbook.app.util.t

/**
 * Puts Stock Book Pro in front of a button: `gate.then(ProFeature.LABELS) { … }` runs it straight away with Pro;
 * without it, says what the feature does and offers Pro (docs/FREE_PRO.md). Bought there, the action then runs.
 */
class ProGate internal constructor(private val pro: () -> Boolean, private val asking: MutableState<Asked?>) {
    /** A Pro feature waiting for Pro, and what to do once it is there. */
    internal class Asked(val feature: ProFeature, val action: () -> Unit)

    /** This phone has Pro now. */
    val isPro: Boolean get() = pro()

    fun then(feature: ProFeature, action: () -> Unit) {
        if (pro()) action() else asking.value = Asked(feature, action)
    }

    /** [action] straight away when it isn't [needsPro]; otherwise as [then]. */
    fun ifNeeded(needsPro: Boolean, feature: ProFeature, action: () -> Unit) {
        if (needsPro) then(feature, action) else action()
    }
}

/** True while this phone has Pro; follows a purchase or a refund as it happens. */
@Composable
fun rememberIsPro(): Boolean {
    val on by LocalContext.current.container.pro.isPro.collectAsState()
    return on
}

/** A [ProGate] for this screen; its offer shows over the screen while open. */
@Composable
fun rememberProGate(): ProGate {
    val on = rememberIsPro()
    val asking = remember { mutableStateOf<ProGate.Asked?>(null) }
    // Bought while the offer was open: carry on with what was asked for.
    LaunchedEffect(on) {
        val waiting = asking.value
        if (on && waiting != null) {
            asking.value = null
            waiting.action()
        }
    }
    asking.value?.let { a -> ProOfferDialog(a.feature) { asking.value = null } }
    val latest = rememberUpdatedState(on)
    return remember { ProGate({ latest.value }, asking) }
}

/** A whole screen that needs [feature]: the screen with Pro, else what it does and how to get Pro. */
@Composable
fun ProRoute(feature: ProFeature?, content: @Composable () -> Unit) {
    val on = rememberIsPro()
    if (feature == null || on) content() else ProLockedScreen(feature)
}

/** The offer over a screen: what [feature] does, the price, Buy Pro and Not now. */
@Composable
fun ProOfferDialog(feature: ProFeature, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.WorkspacePremium, null, tint = Brand) },
        title = { Text(t(feature.title), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) },
        text = { ProOfferText(feature) },
        confirmButton = { TextButton(onClick = { buyPro(ctx) }) { Text(t("Get Pro")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Not now")) } },
    )
}

/** What [feature] does, what Pro costs, and the promise that a shop's records stay free. */
@Composable
fun ProOfferText(feature: ProFeature) {
    val price by LocalContext.current.container.pro.price.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(t(feature.what), fontSize = 15.sp)
        Text(proPriceLine(price), fontWeight = FontWeight.SemiBold, color = Ink)
        Text(
            t("Pro also gives staff, more phones, stores, bank matching, books, CA exports and advanced reports."),
            fontSize = 13.sp,
            color = TextMuted,
        )
        Text(
            t("Your data is always yours. Backup, restore and export are free forever."),
            fontSize = 12.sp,
            color = TextMuted,
        )
    }
}

/** Opens Google Play's payment sheet for Pro (in test copies, turns Pro on). */
internal fun buyPro(ctx: android.content.Context) {
    ctx.findActivity()?.let { ctx.container.pro.buy(it) }
}

/** "₹471 once (₹399 + GST). No yearly fee.", with Play's own price once Play has said it. */
fun proPriceLine(playPrice: String?): String =
    t("{0} once ({1} + GST). No yearly fee.", playPrice ?: Pro.PRICE, Pro.PRICE_BEFORE_GST)

/** In place of a Pro screen without Pro: what it does, Get Pro, and Restore purchase for a phone that has it. */
@Composable
private fun ProLockedScreen(feature: ProFeature) {
    val ctx = LocalContext.current
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    Scaffold(topBar = { BackBar(t(feature.title), { back?.onBackPressed() }) }, containerColor = Surface2) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(Icons.Default.WorkspacePremium, null, tint = Brand, modifier = Modifier.size(56.dp))
            Text(t("Part of Stock Book Pro"), fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Ink)
            ProOfferText(feature)
            Button(
                onClick = { buyPro(ctx) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(t("Get Pro")) }
            TextButton(onClick = { ctx.container.pro.refresh() }) { Text(t("Restore purchase")) }
        }
    }
}
