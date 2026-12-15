package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.container
import com.stockbook.app.data.ProFeature
import com.stockbook.app.data.billing.FakeEntitlement
import com.stockbook.app.util.t
import com.stockbook.app.util.toast

/**
 * Settings → Stock Book Pro: whether this phone has Pro, buying it or getting it back after a new phone or a
 * reinstall (Restore purchase), and everything Pro adds (docs/FREE_PRO.md).
 */
@Composable
fun ProScreen(nav: NavController) {
    val pro = LocalContext.current.container.pro
    val on by pro.isPro.collectAsState()
    Scaffold(topBar = { BackBar(t("Stock Book Pro"), { nav.popBackStack() }) }, containerColor = Surface2) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            item { ProStatusCard(on) }
            if (pro is FakeEntitlement) item { TestSwitch(pro, on) }
            item { SectionTitle(t("What Pro adds")) }
            items(ProFeature.entries, key = { it.name }) { ProFeatureRow(it, on) }
            item {
                Text(
                    t("Your data is always yours. Backup, restore and export are free forever.") + "\n" +
                        t("Without Pro, everything you saved stays and opens; only making new Pro things needs Pro."),
                    fontSize = 13.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                )
            }
        }
    }
}

/** Pro is on, or the price with Get Pro; Restore purchase either way. */
@Composable
private fun ProStatusCard(on: Boolean) {
    val ctx = LocalContext.current
    val pro = ctx.container.pro
    val price by pro.price.collectAsState()
    InfoCard(Modifier.fillMaxWidth().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                Icons.Default.WorkspacePremium,
                null,
                tint = OnBrand,
                modifier = Modifier.size(44.dp).background(if (on) InGreen else Brand, CircleShape).padding(10.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    if (on) t("Pro is on") else t("Free plan"),
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = Ink,
                )
                Text(
                    if (on) t("Thank you for buying Stock Book Pro. It is yours for life.") else proPriceLine(price),
                    fontSize = 13.sp,
                    color = TextMuted,
                )
            }
        }
        if (!on) {
            Button(
                onClick = { buyPro(ctx) },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            ) { Text(t("Get Pro")) }
        }
        TextButton(
            onClick = {
                pro.refresh()
                toast(ctx, t("Checking your purchase with Google Play…"))
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(t("Restore purchase")) }
    }
}

/** Debug, QA and speed copies only: Pro on or off without paying, to try both. */
@Composable
private fun TestSwitch(pro: FakeEntitlement, on: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(CircleShape).background(MarigoldSoft)
            // The whole row flips the switch, not only the switch itself.
            .toggleable(value = on, role = Role.Switch, onValueChange = { pro.set(it) })
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(t("Test copy: Pro without paying"), Modifier.weight(1f), fontSize = 13.sp, color = Ink)
        Switch(checked = on, onCheckedChange = null)
    }
}

/** One thing Pro adds: a tick once it is there, a lock until then. */
@Composable
private fun ProFeatureRow(f: ProFeature, on: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            if (on) Icons.Default.CheckCircle else Icons.Default.Lock,
            null,
            tint = if (on) InGreen else IconMuted,
            modifier = Modifier.size(20.dp).padding(top = 2.dp),
        )
        Column {
            Text(t(f.title), fontWeight = FontWeight.SemiBold, color = Ink)
            Text(t(f.what), fontSize = 13.sp, color = TextMuted)
        }
    }
}
