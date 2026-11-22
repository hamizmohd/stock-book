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

/** Shows how the statement columns were read; lets the user fix them before importing. */
@Composable
internal fun MappingDialog(p: BankImport.Parsed, account: Account, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val initial = remember { BankImport.Mapping.fromJson(account.stmtMap, p.headers) ?: BankImport.guess(p.headers) }
    var m by remember { mutableStateOf(initial) }
    var pick by remember { mutableStateOf<String?>(null) }
    val preview = remember(m) { BankImport.toLines(p, m.copy(dateFormat = ""), account.id) }
    val opts = listOf("None") + p.headers.mapIndexed { i, h -> h.ifBlank { "Column ${i + 1}" } }
    fun name(i: Int) = if (i < 0) "None" else opts[i + 1]

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
        title = { Text(t("Check statement columns"), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    tn(
                        p.rows.size,
                        "{0} row found. Fix any column that is wrong; this is remembered for {1}.",
                        "{0} rows found. Fix any column that is wrong; this is remembered for {1}.",
                        account.name,
                    ),
                    fontSize = 13.sp,
                    color = TextMuted,
                )
                val fields = listOf(
                    "Date *" to m.date,
                    "Narration" to m.desc,
                    "Cheque / Ref no." to m.ref,
                    "Withdrawal (Debit)" to m.debit,
                    "Deposit (Credit)" to m.credit,
                    "Single amount column" to m.amount,
                    "Dr / Cr column" to m.drcr,
                    "Balance" to m.balance,
                )
                fields.forEach { (label, idx) -> PickField(label, name(idx)) { pick = label } }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text(t("Preview"), fontWeight = FontWeight.SemiBold)
                val (pl, skipped) = preview
                if (pl.isEmpty()) Text(t("No rows could be read with these columns."), color = OutRed, fontSize = 13.sp)
                pl.take(4).forEach { l ->
                    Row {
                        Text(l.date.dateStr(), fontSize = 12.sp, modifier = Modifier.width(84.dp))
                        Text(
                            l.desc,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            (
                                if (l.amount.isPositive) {
                                    "+"
                                } else {
                                    ""
                                }
                                ) + inr(l.amount.rupees()),
                            fontSize = 12.sp,
                            color = if (l.amount.isPositive) InGreen else OutRed,
                        )
                    }
                }
                if (skipped > 0) {
                    Text(
                        t(
                            "{0} rows without a date or amount will be skipped (headers, totals, blank lines).",
                            skipped,
                        ),
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = m.valid && preview.first.isNotEmpty(), onClick = {
                val fmt = BankImport.detectDateFormat(p.rows, m.date)
                val final = m.copy(dateFormat = fmt)
                Db.saveAccount(account.copy(stmtMap = final.toJson(p.headers)))
                val (lines, skipped) = BankImport.toLines(p, final, account.id)
                val added = Db.addBankLines(lines)
                val auto = BankImport.autoMatch(Db.queries, Db.bankRepo, account.id)
                toast(
                    ctx,
                    t("{0} new lines", added) + (
                        if (lines.size > added) {
                            ", " + t(
                                "{0} already imported",
                                lines.size - added,
                            )
                        } else {
                            ""
                        }
                        ) + ", " + t("{0} matched automatically", auto),
                )
                onDismiss()
            }) { Text(t("Import")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
    pick?.let { field ->
        PickerDialog("Column for $field", opts, { it }, onDismiss = { pick = null }) { choice ->
            val i = opts.indexOf(choice) - 1
            m = when (field) {
                "Date *" -> m.copy(date = i)

                "Narration" -> m.copy(desc = i)

                "Cheque / Ref no." -> m.copy(ref = i)

                "Withdrawal (Debit)" -> m.copy(debit = i, amount = if (i >= 0) -1 else m.amount)

                "Deposit (Credit)" -> m.copy(credit = i, amount = if (i >= 0) -1 else m.amount)

                "Single amount column" -> m.copy(
                    amount = i,
                    debit = if (i >= 0) -1 else m.debit,
                    credit = if (i >= 0) -1 else m.credit,
                )

                "Dr / Cr column" -> m.copy(drcr = i)

                else -> m.copy(balance = i)
            }
        }
    }
}
