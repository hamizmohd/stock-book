@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Import a bank statement and match it against the book entries of one bank account. */
@Composable
fun BankRecoScreen(nav: NavController, accountId: String) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel(key = "bank-$accountId") {
        BankRecoViewModel(app.shop, app.bank, app.accounts, app.policy, accountId)
    }
    val ui = vm.state ?: run {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    val account = ui.account
    var filter by remember { mutableIntStateOf(0) }
    var createFor by remember { mutableStateOf<BankLine?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val loader = remember { StatementLoader(ctx, scope) }
    val picker = rememberStatementPicker(loader)

    Scaffold(
        topBar = {
            BackBar(t("Bank reconciliation"), { nav.back() }, subtitle = account.name) {
                if (ui.lines.isNotEmpty()) {
                    IconButton(onClick = {
                        vm.report()?.let { r -> openFile(ctx, "application/pdf") { reportPdf(app.shop, ctx, r) } }
                    }) { Icon(Icons.Default.PictureAsPdf, t("Reconciliation PDF")) }
                    RecoMenu(onAutoMatch = vm::autoMatch) { confirmClear = true }
                }
            }
        },
        floatingActionButton = {
            ImportStatementFab(loader.reading) { if (!loader.reading) picker.launch(arrayOf("*/*")) }
        },
        containerColor = Surface2,
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 96.dp)) {
            if (ui.lines.isEmpty()) {
                item { RecoHowTo(account.name) }
            } else {
                item {
                    RecoSummary(
                        bookBalance = ui.bookBalance,
                        bankBalance = ui.bankBalance,
                        period = "${ui.from.dateStr()} – ${ui.to.dateStr()}",
                        lineCount = ui.lines.size,
                        matchedCount = ui.matched.size,
                        allMatched = ui.toCheck.isEmpty() && ui.booksOnly.isEmpty(),
                    )
                }
                item { RecoFilterChips(ui, filter) { filter = it } }
                recoTab(filter, ui, vm, nav) { createFor = it }
            }
        }
    }

    loader.parsed?.let { p ->
        MappingDialog(p, account, onImport = { json, ls -> vm.import(json, ls) }, onDismiss = { loader.parsed = null })
    }
    loader.lockedPdf?.let { bytes ->
        PdfPasswordDialog(onDismiss = { loader.lockedPdf = null }) { pw -> loader.read(bytes, pw) }
    }
    createFor?.let { l ->
        AddToBooksDialog(l, vm.typesFor(l), onDismiss = { createFor = null }) { type ->
            createFor = null
            val party = if (type.usesParty) vm.guessParty(l.desc).orEmpty() else ""
            nav.navigate(Routes.entryEdit(type = type.name, party = party, bank = l.id))
        }
    }
    if (confirmClear) {
        ConfirmDialog(
            t("Remove imported statement?"),
            "All imported lines and matches for ${account.name} are removed. Your entries are not touched.",
            "Remove",
            onDismiss = { confirmClear = false },
        ) { vm.clear() }
    }
}

/**
 * Reads a statement file off the main thread. A locked PDF waits in [lockedPdf] for its password; a statement read
 * waits in [parsed] for the owner to check its columns.
 */
private class StatementLoader(private val ctx: Context, private val scope: CoroutineScope) {
    var reading by mutableStateOf(false)
    var parsed by mutableStateOf<BankImport.Parsed?>(null)
    var lockedPdf by mutableStateOf<ByteArray?>(null)

    fun read(bytes: ByteArray, password: String?) {
        reading = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { StatementReader.read(bytes, password) }
            reading = false
            when (r) {
                is StatementReader.Result.Ok -> {
                    lockedPdf = null
                    parsed = r.parsed
                    toast(
                        ctx,
                        tn(r.parsed.rows.size, "Read {1} statement: {0} row", "Read {1} statement: {0} rows", r.format),
                    )
                }

                StatementReader.Result.NeedsPassword -> {
                    if (password != null) toast(ctx, t("Wrong password, try again"))
                    lockedPdf = bytes
                }

                is StatementReader.Result.Error -> {
                    lockedPdf = null
                    toast(ctx, r.message)
                }
            }
        }
    }
}

/** A file picker whose file goes to [loader] to be read. */
@Composable
private fun rememberStatementPicker(loader: StatementLoader): ManagedActivityResultLauncher<Array<String>, Uri?> {
    val ctx = LocalContext.current
    return rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (bytes == null) toast(ctx, t("Couldn't open the file")) else loader.read(bytes, null)
    }
}

/** Run auto-match again, or remove the imported statement. */
@Composable
private fun RecoMenu(onAutoMatch: () -> Int, onClear: () -> Unit) {
    val ctx = LocalContext.current
    MenuButton { close ->
        DropdownMenuItem(text = {
            Text(t("Run auto-match again"))
        }, leadingIcon = { Icon(Icons.Default.AutoFixHigh, null) }, onClick = {
            close()
            toast(ctx, tn(onAutoMatch(), "{0} more line matched", "{0} more lines matched"))
        })
        DropdownMenuItem(text = { Text(t("Remove imported statement")) }, leadingIcon = {
            Icon(Icons.Default.Delete, null)
        }, onClick = {
            close()
            onClear()
        })
    }
}

/** "Import statement", or a spinner while one is being read. */
@Composable
private fun ImportStatementFab(reading: Boolean, onClick: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        icon = {
            if (reading) {
                CircularProgressIndicator(Modifier.size(18.dp), color = OnBrand, strokeWidth = 2.dp)
            } else {
                Icon(Icons.Default.UploadFile, null)
            }
        },
        text = { Text(if (reading) t("Reading…") else t("Import statement")) },
        containerColor = Brand,
        contentColor = OnBrand,
        shape = RoundedCornerShape(50),
    )
}

/** To check, not in bank, matched and ignored, each with its count. */
@Composable
private fun RecoFilterChips(ui: BankRecoUiState, filter: Int, onFilter: (Int) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf(
            "To check (${ui.toCheck.size})",
            "Not in bank (${ui.booksOnly.size})",
            "Matched (${ui.matched.size})",
            "Ignored (${ui.ignored.size})",
        ).forEachIndexed { i, l ->
            FilterChip(selected = filter == i, onClick = { onFilter(i) }, label = { Text(l) })
        }
    }
}

/** The chosen tab's lines: to check, not in bank, matched or ignored. */
private fun LazyListScope.recoTab(
    filter: Int,
    ui: BankRecoUiState,
    vm: BankRecoViewModel,
    nav: NavController,
    onCreate: (BankLine) -> Unit,
) {
    when (filter) {
        0 -> toCheckItems(ui.toCheck, vm, onCreate)

        1 -> booksOnlyItems(ui.booksOnly) { nav.navigate(Routes.entryView(it.id)) }

        2 -> items(ui.matched, key = { it.id }) { l ->
            MatchedCard(
                l,
                vm.entry(l.entryId),
                vm::partyName,
                onUnmatch = { vm.update(l.copy(entryId = null, auto = false)) },
                nav,
            )
        }

        else -> items(ui.ignored, key = { it.id }) { l ->
            LineHeader(l, Modifier.listCard {}) {
                TextButton(onClick = { vm.update(l.copy(ignored = false)) }) { Text(t("Undo")) }
            }
        }
    }
}

/** Statement lines not yet matched or ignored, each with the entries that could match it. */
private fun LazyListScope.toCheckItems(toCheck: List<BankLine>, vm: BankRecoViewModel, onCreate: (BankLine) -> Unit) {
    if (toCheck.isEmpty()) {
        item {
            EmptyState(
                Icons.Default.DoneAll,
                t("Nothing to check"),
                t("Every statement line is matched or ignored"),
            )
        }
    }
    items(toCheck, key = { it.id }) { l ->
        UnmatchedCard(
            l,
            cands = vm.candidates(l),
            partyName = vm::partyName,
            onMatch = { e -> vm.match(l.id, e.id) },
            onIgnore = { vm.update(l.copy(ignored = true)) },
            onCreate = { onCreate(l) },
        )
    }
}

/** Book entries for this account that the statement does not have. */
private fun LazyListScope.booksOnlyItems(booksOnly: List<Entry>, onOpen: (Entry) -> Unit) {
    item {
        Text(
            t(
                "Entries in your books for this account that are not on the statement (e.g. cheques not yet cleared, or wrong account chosen).",
            ),
            fontSize = 13.sp,
            color = TextMuted,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
    }
    if (booksOnly.isEmpty()) {
        item {
            EmptyState(Icons.Default.DoneAll, t("All entries are in the statement"))
        }
    }
    items(booksOnly, key = { "b" + it.id }) { e -> EntryRow(e) { onOpen(e) } }
}

/** The password of a locked PDF statement. */
@Composable
private fun PdfPasswordDialog(onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp),
        title = { Text(t("PDF is password protected"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    t(
                        "Banks usually lock statements with your customer ID, date of birth (DDMMYYYY) or part of your name and mobile number. The bank's email says which.",
                    ),
                    fontSize = 13.sp,
                    color = TextMuted,
                )
                OutlinedTextField(
                    pw,
                    { pw = it },
                    label = { Text(t("PDF password")) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = pw.isNotEmpty(), onClick = { onOpen(pw) }) { Text(t("Open")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

/** A statement line not in the books: which kind of entry to make for it. */
@Composable
private fun AddToBooksDialog(l: BankLine, types: List<EntryType>, onDismiss: () -> Unit, onPick: (EntryType) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp),
        title = { Text(t("Add to books"), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    t(
                        if (l.amount.isPositive) "Money in {0} on {1}" else "Money out {0} on {1}",
                        moneyAbs(l.amount.rupees()),
                        l.date.dateStr(),
                    ),
                    color = TextMuted,
                )
                Text(l.desc, fontSize = 13.sp, color = TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                types.forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(t) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconChip(typeIcon(t), typeColor(t), size = 36)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(bankEntryLabel(t, l.amount.isPositive), fontWeight = FontWeight.SemiBold)
                            Text(bankEntryHint(t), fontSize = 12.sp, color = TextMuted)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

/** The kind of entry, said the way a bank line reads (a transfer says which way the money went). */
private fun bankEntryLabel(t: EntryType, moneyIn: Boolean): String = when {
    t != EntryType.CONTRA -> t.label
    moneyIn -> "Cash deposited / transfer in"
    else -> "Cash withdrawn / transfer out"
}

/** When to choose this kind of entry for a bank line. */
private fun bankEntryHint(t: EntryType): String = when (t) {
    EntryType.PAYMENT_IN -> "Customer paid you"
    EntryType.PAYMENT_OUT -> "You paid a supplier"
    EntryType.EXPENSE -> "Bank charges, rent, salary…"
    EntryType.INCOME -> "Interest, commission…"
    EntryType.SALE -> "A sale paid straight to the bank"
    EntryType.PURCHASE -> "A purchase paid from the bank"
    else -> "Between cash and this bank"
}
