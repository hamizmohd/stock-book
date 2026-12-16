@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
internal fun LineHeader(l: BankLine, modifier: Modifier, trailing: @Composable () -> Unit = {}) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                l.desc.ifBlank {
                    "(no narration)"
                },
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                l.date.dateStr() + (if (l.ref.isNotBlank()) " · Ref ${l.ref}" else ""),
                style = SbType.Caption,
                color = TextMuted,
            )
        }
        Spacer(Modifier.width(Space.S))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                (
                    if (l.amount.isPositive) {
                        "+ "
                    } else {
                        "- "
                    }
                    ) + moneyAbs(l.amount.rupees()),
                fontWeight = FontWeight.Bold,
                color = if (l.amount.isPositive) InGreen else OutRed,
            )
            trailing()
        }
    }
}

@Composable
internal fun UnmatchedCard(
    l: BankLine,
    cands: List<Entry>,
    partyName: (Entry) -> String?,
    onMatch: (Entry) -> Unit,
    onIgnore: () -> Unit,
    onCreate: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.L, vertical = Space.Xs).softCard().padding(Space.M)) {
        LineHeader(l, Modifier.fillMaxWidth())
        if (cands.isNotEmpty()) {
            Spacer(Modifier.height(Space.S))
            Text(t("Possible match"), style = SbType.Caption, color = TextMuted)
            cands.forEach { e ->
                Row(
                    Modifier.fillMaxWidth().padding(top = Space.Xs).clip(Corners.Small).background(Surface2)
                        .clickable { onMatch(e) }.padding(Space.S),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${e.type.label} ${e.numberStr} · ${partyName(e) ?: e.category.ifBlank {
                                null
                            }?.let(::t) ?: e.remark}",
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(e.date.dateStr(), style = SbType.Caption, color = TextMuted)
                    }
                    Text(t("Match"), color = Brand, fontWeight = FontWeight.Bold)
                }
            }
        }
        Row(Modifier.padding(top = Space.S), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            Button(
                onClick = onCreate,
                contentPadding = PaddingValues(horizontal = Space.M),
            ) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(Space.Xs))
                Text(t("Add to books"))
            }
            OutlinedButton(onClick = onIgnore) { Text(t("Ignore")) }
        }
    }
}

@Composable
internal fun MatchedCard(
    l: BankLine,
    e: Entry?,
    partyName: (Entry) -> String?,
    onUnmatch: () -> Unit,
    nav: NavController,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.L, vertical = Space.Xs).softCard().padding(Space.M)) {
        LineHeader(l, Modifier.fillMaxWidth())
        Row(Modifier.padding(top = Space.Xs), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.CheckCircle, null, tint = InGreen, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Space.Xs))
            Text(
                if (e == null) {
                    t("Entry deleted")
                } else {
                    "${e.type.label} ${e.numberStr} · ${partyName(e) ?: t(e.category)}" +
                        if (l.auto) " " + t("(auto)") else ""
                },
                style = SbType.BodySmall,
                modifier = Modifier.weight(1f).clickable(enabled = e != null) {
                    e?.let { nav.navigate(Routes.entryView(it.id)) }
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onUnmatch) { Text(t("Unmatch")) }
        }
    }
}
