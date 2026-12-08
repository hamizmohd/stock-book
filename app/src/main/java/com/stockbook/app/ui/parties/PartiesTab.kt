@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.stockbook.app.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.abs

// The Parties tab: customers and suppliers with what each owes, search and filters.

@Composable
fun PartiesTab(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { PartiesViewModel(app.shop) }
    val ui = vm.state
    var importRequested by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatBox(t("Total to receive"), money(ui.toReceive), Modifier.weight(1f), InGreen)
            val toPay = if (LocalContext.current.container.policy().canSeeCost) money(ui.toPay) else t("Hidden")
            StatBox(t("Total to pay"), toPay, Modifier.weight(1f), OutRed)
        }
        Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(ui.query, {
                vm.onEvent(PartiesEvent.Search(it))
            }, t("Search party name / phone"), Modifier.weight(1f))
            MenuButton { close ->
                if (app.policy().canManageParties) {
                    DropdownMenuItem(text = { Text(t("Parties") + " · " + t("Import")) }, leadingIcon = {
                        Icon(Icons.Default.UploadFile, null)
                    }, onClick = {
                        close()
                        importRequested = true
                    })
                    DropdownMenuItem(text = { Text(t("Get import template")) }, leadingIcon = {
                        Icon(Icons.Default.Description, null)
                    }, onClick = {
                        close()
                        shareFile(ctx, "text/csv", t("Get import template")) { partyTemplateCsv(ctx) }
                    })
                    HorizontalDivider()
                }
                DropdownMenuItem(text = {
                    Text(t("Party balances PDF"))
                }, leadingIcon = { Icon(Icons.Default.PictureAsPdf, null) }, onClick = {
                    close()
                    openFile(ctx, "application/pdf") {
                        reportPdf(ctx.container.shop, ctx, vm.balancesReport())
                    }
                })
                DropdownMenuItem(text = {
                    Text(t("Party-wise report"))
                }, leadingIcon = { Icon(Icons.Default.Assessment, null) }, onClick = {
                    close()
                    nav.navigate(Routes.report("partywise"))
                })
            }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("All", "Customers", "Suppliers", "To receive", "To pay").map { t(it) }.forEachIndexed { i, s ->
                FilterChip(selected = ui.filter == i, onClick = {
                    vm.onEvent(PartiesEvent.Filter(i))
                }, label = { Text(s) })
            }
            if (ui.groups.isNotEmpty()) GroupChip(ui.group, ui.groups) { vm.onEvent(PartiesEvent.Group(it)) }
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
            // Inside the list, so its button can be scrolled to on a small screen or with large text.
            if (ui.rows.isEmpty()) {
                item(key = "empty") {
                    PartyListEmpty(ui.noParties) {
                        vm.onEvent(PartiesEvent.Search(""))
                        vm.onEvent(PartiesEvent.Filter(0))
                        vm.onEvent(PartiesEvent.Group(""))
                    }
                }
            }
            items(ui.rows, key = {
                it.first.id
            }) { (p, b) -> PartyRow(p, b) { nav.navigate(Routes.partyDetail(p.id)) } }
        }
    }
    PartyImportWorkflow(importRequested) { importRequested = false }
}

@Composable
private fun PartyListEmpty(noParties: Boolean, clear: () -> Unit) {
    if (noParties) {
        EmptyState(Icons.Default.People, t("No parties yet"), t("Add customers and suppliers to see what each owes"))
    } else {
        EmptyState(
            Icons.Default.SearchOff,
            t("Nothing matches"),
            t("Try other words, or clear the search and filter"),
            t("Clear search and filter") to clear,
        )
    }
}

@Composable
private fun PartyImportWorkflow(requested: Boolean, onRequestHandled: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.container
    val scope = rememberCoroutineScope()
    var importFile by remember { mutableStateOf<ByteArray?>(null) }
    var preview by remember { mutableStateOf<PartyImport.Preview?>(null) }
    var reviewedParties by remember { mutableStateOf<List<Party>>(emptyList()) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val before = app.shop.parties.toList()
            scope.launch {
                try {
                    val bytes = readPartyImportFile(ctx, uri)
                    val result = withContext(Dispatchers.Default) { PartyImport.read(bytes, before) }
                    importFile = bytes
                    reviewedParties = before
                    preview = result
                } catch (e: IOException) {
                    toast(ctx, e.message ?: t("Could not read the file"))
                } catch (e: IllegalStateException) {
                    toast(ctx, e.message ?: t("Could not read the file"))
                } catch (e: SecurityException) {
                    toast(ctx, e.message ?: t("Could not read the file"))
                }
            }
        }
    }
    LaunchedEffect(requested) {
        if (requested) {
            importLauncher.launch(
                arrayOf(
                    "text/csv", "text/plain", "application/vnd.ms-excel",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "*/*",
                ),
            )
            onRequestHandled()
        }
    }
    preview?.let { result ->
        PartyImportPreview(result, onDismiss = {
            preview = null
            importFile = null
        }) {
            val current = app.shop.parties.toList()
            if (current != reviewedParties) {
                val bytes = importFile ?: return@PartyImportPreview
                reviewedParties = current
                preview = PartyImport.read(bytes, current)
            } else if (app.parties.saveAll(result.parties).ok) {
                preview = null
                importFile = null
                toast(ctx, t("{0} added, {1} updated", result.added, result.updated))
            } else {
                toast(ctx, t("Not allowed"))
            }
        }
    }
}

internal suspend fun readPartyImportFile(ctx: android.content.Context, uri: Uri): ByteArray =
    withContext(Dispatchers.IO) {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        (ctx.contentResolver.openInputStream(uri) ?: error("Could not open file")).use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > 10_000_000) error("Choose a file smaller than 10 MB")
                output.write(buffer, 0, count)
            }
        }
        output.toByteArray()
    }

@Composable
private fun PartyImportPreview(result: PartyImport.Preview, onDismiss: () -> Unit, onImport: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Preview")) },
        text = {
            Column {
                Text(
                    if (result.problem.isNotBlank()) {
                        result.problem
                    } else {
                        t("{0} added, {1} updated", result.added, result.updated)
                    },
                    color = if (result.problem.isNotBlank()) OutRed else Ink,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(result.rows) { row ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            val p = row.party
                            Text(
                                if (p == null) {
                                    "${row.line}. ${row.problem}"
                                } else {
                                    "${row.line}. ${row.action}: ${p.name} · ${p.type.label} · ${money(p.openingBalance.rupees())}"
                                },
                                color = if (row.problem.isNotBlank()) OutRed else Ink,
                            )
                            if (p != null) {
                                Text(
                                    listOf(p.phone, p.gstin, p.address).filter {
                                        it.isNotBlank()
                                    }.joinToString(" · "),
                                    color = TextMuted,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onImport, enabled = result.ready) { Text(t("Import")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

/** Shows one party group at a time (backlog 12); the totals above follow the group. */
@Composable
private fun GroupChip(group: String, groups: List<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = group.isNotEmpty(),
            onClick = { open = true },
            label = { Text(group.ifEmpty { t("Group") }) },
            leadingIcon = { Icon(Icons.Default.Groups, null, Modifier.size(16.dp)) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) },
        )
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text(t("All groups")) }, onClick = {
                open = false
                onPick("")
            })
            groups.forEach { g ->
                DropdownMenuItem(text = { Text(g) }, onClick = {
                    open = false
                    onPick(g)
                })
            }
        }
    }
}

@Composable
fun PartyRow(p: Party, balance: Double, onClick: () -> Unit) {
    val balColor = when {
        balance > 0.004 -> InGreen
        balance < -0.004 -> OutRed
        else -> TextMuted
    }
    Row(Modifier.listCard(onClick), verticalAlignment = Alignment.CenterVertically) {
        LetterChip(p.name, if (p.type == PartyType.SUPPLIER) Amber else Brand, CircleShape)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(p.type.label, p.group, p.phone).filter {
                    it.isNotBlank()
                }.joinToString(" • "),
                fontSize = 12.sp,
                color = TextMuted,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (LocalContext.current.container.policy().hidesBalance(p)) {
            Text(t("Hidden"), fontSize = 13.sp, color = TextMuted)
            return@Row
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(moneyAbs(balance), fontWeight = FontWeight.Bold, color = balColor)
            TagBadge(
                t(
                    when {
                        balance > 0.004 -> "To receive"
                        balance < -0.004 -> "To pay"
                        else -> "Settled"
                    },
                ),
                balColor,
            )
        }
    }
}
