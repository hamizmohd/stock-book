@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import com.stockbook.app.util.Period

internal class SetupStep(val title: String, val hint: String, val done: Boolean, val open: () -> Unit)

internal fun gettingStartedSteps(progress: SetupProgress, nav: NavController, openSheet: (String) -> Unit) = listOf(
    SetupStep(
        t("Add your shop details"),
        t("Name, address, GSTIN and UPI for your bills"),
        progress.shopDetails,
    ) {
        nav.navigate(Routes.BUSINESS)
    },
    SetupStep(t("Add your first item"), t("Or import your item list from Excel"), progress.item) {
        nav.navigate(Routes.itemEdit())
    },
    SetupStep(t("Add a customer or supplier"), t("To track who owes you and whom you owe"), progress.party) {
        nav.navigate(Routes.partyEdit())
    },
    SetupStep(
        t("Make your first bill"),
        t("Stock Out → Sale"),
        progress.sale,
    ) { openSheet("out") },
)

/** Short checklist for a new shop. Disappears once every step is done, or when the owner hides it. */
@Composable
internal fun GettingStartedCard(steps: List<SetupStep>, onHide: () -> Unit) {
    val done = steps.count { it.done }
    // Half done: shrinks to one line (tap to see the steps), so the home screen's numbers come first.
    var open by rememberSaveable { mutableStateOf(done * 2 < steps.size) }
    if (!open) {
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(BrandSoft).clickable { open = true }.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(t("Get started"), fontWeight = FontWeight.Bold, color = Ink)
            Spacer(Modifier.width(8.dp))
            Text(
                t("{0} of {1} done", done, steps.size),
                fontSize = 13.sp,
                color = TextMuted,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Default.ExpandMore, null, tint = TextMuted)
            TextButton(onClick = onHide, modifier = Modifier.heightIn(min = 48.dp)) { Text(t("Hide")) }
        }
        return
    }
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(BrandSoft).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t("Get started"), fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
                Text(t("{0} of {1} done", done, steps.size), fontSize = 13.sp, color = TextMuted)
            }
            TextButton(onClick = onHide) { Text(t("Hide")) }
        }
        LinearProgressIndicator(
            progress = { done / steps.size.toFloat() },
            color = Brand,
            trackColor = Color.White,
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).height(6.dp).clip(CircleShape),
        )
        steps.forEach { s ->
            Row(
                Modifier.fillMaxWidth().clip(
                    RoundedCornerShape(12.dp),
                ).clickable(enabled = !s.done, onClick = s.open).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (s.done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    null,
                    tint = if (s.done) InGreen else TextMuted,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        s.title,
                        fontWeight = FontWeight.Medium,
                        color = if (s.done) TextMuted else Ink,
                        textDecoration = if (s.done) TextDecoration.LineThrough else null,
                    )
                    if (!s.done) Text(s.hint, fontSize = 12.sp, color = TextMuted)
                }
                if (!s.done) Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
            }
        }
    }
}
