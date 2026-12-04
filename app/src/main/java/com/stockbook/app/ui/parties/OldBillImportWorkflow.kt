package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.stockbook.app.container
import com.stockbook.app.data.Party
import com.stockbook.app.data.SaveResult
import com.stockbook.app.util.OldBillImport
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.money
import com.stockbook.app.util.t
import com.stockbook.app.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
@Suppress("LongMethod")
fun OldBillImportWorkflow(party: Party) {
    val ctx = LocalContext.current
    val app = ctx.container
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf<ByteArray?>(null) }
    var preview by remember { mutableStateOf<OldBillImport.Preview?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val bytes = readPartyImportFile(ctx, uri)
                    source = bytes
                    preview = withContext(Dispatchers.Default) {
                        OldBillImport.read(bytes, party, app.shop.storeId, app.shop.entries, app.shop.now())
                    }
                }.onFailure { toast(ctx, it.message ?: t("Could not read the file")) }
            }
        }
    }
    OutlinedButton(
        onClick = {
            launcher.launch(
                arrayOf(
                    "text/csv", "text/plain", "application/vnd.ms-excel",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "*/*",
                ),
            )
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(t("Import old unpaid bills")) }
    preview?.let { result ->
        AlertDialog(
            onDismissRequest = {
                preview = null
                source = null
            },
            title = { Text(t("Review old bills")) },
            text = {
                Column {
                    Text(
                        t(
                            "For this party only. Columns: Bill No, Bill Date, Due Date, Amount, " +
                                "Included in Opening (Yes/No). Dates: YYYY-MM-DD.",
                        ),
                    )
                    if (result.problem.isNotBlank()) Text(result.problem)
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(result.rows) { row ->
                            val bill = row.bill
                            Text(
                                if (bill == null) {
                                    "${row.line}: ${row.problem}"
                                } else {
                                    "${row.line}: ${bill.oldBillRef} · ${money(bill.oldDueAmount.rupees())}\n" +
                                        "${bill.date.dateStr()} → ${bill.dueDate.dateStr()}" +
                                        if (bill.openingApplied > com.stockbook.app.data.Paise.ZERO) {
                                            " · in opening"
                                        } else {
                                            ""
                                        }
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = result.ready, onClick = {
                    val bytes = source ?: return@TextButton
                    val fresh = OldBillImport.read(bytes, party, app.shop.storeId, app.shop.entries, app.shop.now())
                    if (!fresh.ready || fresh.rows.size != result.rows.size) {
                        preview = fresh
                    } else {
                        when (val saved = app.entries.saveOldBills(fresh.bills)) {
                            SaveResult.Ok -> {
                                toast(ctx, t("{0} old bills imported", fresh.bills.size))
                                preview = null
                                source = null
                            }

                            is SaveResult.Denied -> toast(ctx, saved.reason)
                        }
                    }
                }) { Text(t("Import")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    preview = null
                    source = null
                }) { Text(t("Cancel")) }
            },
        )
    }
}
