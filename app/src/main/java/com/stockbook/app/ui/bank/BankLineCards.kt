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
import androidx.compose.ui.unit.sp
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
                fontSize = 12.sp,
                color = TextMuted,
            )
        }
        Spacer(Modifier.width(8.dp))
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
internal fun UnmatchedCard(l: BankLine, nav: NavController, onCreate: () -> Unit) {
    val cands = remember(l, Db.entries.size, Db.bankLines.size) { BankImport.candidates(Db.queries, l).take(3) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).softCard(16).padding(14.dp)) {
        LineHeader(l, Modifier.fillMaxWidth())
        if (cands.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(t("Possible match"), fontSize = 12.sp, color = TextMuted)
            cands.forEach { e ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(10.dp)).background(Color.White)
                        .clickable { Db.matchBankLine(l.id, e.id) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${e.type.label} ${e.numberStr} · ${Db.party(e.partyId)?.name ?: e.category.ifBlank {
                                e.remark
                            }}",
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(e.date.dateStr(), fontSize = 12.sp, color = TextMuted)
                    }
                    Text(t("Match"), color = Brand, fontWeight = FontWeight.Bold)
                }
            }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onCreate,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp),
            ) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(t("Add to books"))
            }
            OutlinedButton(onClick = {
                Db.updateBankLine(l.copy(ignored = true))
            }, shape = RoundedCornerShape(50)) { Text(t("Ignore")) }
        }
    }
}

@Composable
internal fun MatchedCard(l: BankLine, nav: NavController) {
    val e = Db.entry(l.entryId)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).softCard(16).padding(14.dp)) {
        LineHeader(l, Modifier.fillMaxWidth())
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.CheckCircle, null, tint = InGreen, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                if (e == null) {
                    t("Entry deleted")
                } else {
                    "${e.type.label} ${e.numberStr} · ${Db.party(e.partyId)?.name ?: e.category}" +
                        if (l.auto) " (auto)" else ""
                },
                fontSize = 13.sp,
                modifier = Modifier.weight(1f).clickable(enabled = e != null) {
                    e?.let { nav.navigate(Routes.entryView(it.id)) }
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { Db.updateBankLine(l.copy(entryId = null, auto = false)) }) { Text(t("Unmatch")) }
        }
    }
}
