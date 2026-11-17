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

/** Import a bank statement and match it against the book entries of one bank account. */
@Composable
fun BankRecoScreen(nav: NavController, accountId: String) {
    val ctx = LocalContext.current
    val account = Db.account(accountId) ?: run {
        LaunchedEffect(Unit) { nav.back() }
        return
    }
    var filter by remember { mutableIntStateOf(0) }
    var parsed by remember { mutableStateOf<BankImport.Parsed?>(null) }
    var createFor by remember { mutableStateOf<BankLine?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var lockedPdf by remember { mutableStateOf<ByteArray?>(null) }
    var reading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun handle(bytes: ByteArray, password: String?) {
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
                        tn(
                            r.parsed.rows.size,
                            "Read {1} statement: {0} row",
                            "Read {1} statement: {0} rows",
                            r.format,
                        ),
                    )
                }

                StatementReader.Result.NeedsPassword -> {
                    if (password !=
                        null
                    ) {
                        toast(ctx, t("Wrong password, try again"))
                    }
                    lockedPdf = bytes
                }

                is StatementReader.Result.Error -> {
                    lockedPdf = null
                    toast(ctx, r.message)
                }
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (bytes == null) toast(ctx, t("Couldn't open the file")) else handle(bytes, null)
    }

    val lines = Db.bankLines.filter { it.accountId == accountId }.sortedByDescending { it.date }
    val toCheck = lines.filter { !it.matched && !it.ignored }
    val matched = lines.filter { it.matched }
    val ignored = lines.filter { it.ignored }
    val from = lines.minOfOrNull { it.date } ?: 0L
    val to = lines.maxOfOrNull { it.date } ?: 0L
    val reconciled = Db.reconciledIds()
    val booksOnly = if (lines.isEmpty()) {
        emptyList()
    } else {
        Db.entries.filter { e ->
            e.id !in reconciled && e.date in (startOfDay(from)..endOfDay(to)) && Db.accountDelta(e, accountId) != 0.0
        }.sortedByDescending { it.date }
    }
    val bankBalance = lines.filter { it.balance != null }.maxByOrNull { it.date }?.balance
    val bookBalance = Db.accountBalance(account)

    fun share() {
        val rows = mutableListOf<List<String>>()
        rows += listOf("", "", "Balance as per books", "", inr(bookBalance))
        toCheck.forEach {
            rows +=
                listOf(
                    it.date.dateStr(),
                    it.ref,
                    "In bank, not in books: ${it.desc}",
                    if (it.amount >
                        0
                    ) {
                        "+"
                    } else {
                        "-"
                    },
                    inr(abs(it.amount)),
                )
        }
        booksOnly.forEach {
            rows += listOf(
                it.date.dateStr(),
                it.numberStr,
                "In books, not in bank: ${it.type.label} ${Db.party(it.partyId)?.name ?: it.category}",
                if (Db.accountDelta(it, accountId) >
                    0
                ) {
                    "+"
                } else {
                    "-"
                },
                inr(abs(Db.accountDelta(it, accountId))),
            )
        }
        val adjusted = bookBalance + toCheck.sumOf { it.amount } - booksOnly.sumOf { Db.accountDelta(it, accountId) }
        val r = Report(
            "Bank Reconciliation – ${account.name}",
            "Statement ${from.dateStr()} to ${to.dateStr()}  •  ${matched.size} matched",
            listOf("Date", "Ref / No.", "Particulars", "+/-", "Amount"),
            listOf(1.3f, 1.2f, 4f, 0.5f, 1.4f),
            3,
            rows,
            listOf(
                "",
                "",
                "Expected bank balance" + (
                    bankBalance?.let {
                        "  (statement shows ${inr(it)})"
                    } ?: ""
                    ),
                "",
                inr(adjusted),
            ),
        )
        openFile(ctx, "application/pdf") { reportPdf(ctx, r) }
    }

    Scaffold(
        topBar = {
            BackBar(t("Bank Reconciliation"), { nav.back() }, subtitle = account.name) {
                if (lines.isNotEmpty()) {
                    IconButton(onClick = {
                        share()
                    }) { Icon(Icons.Default.PictureAsPdf, "Reconciliation PDF") }
                }
                if (lines.isNotEmpty()) {
                    MenuButton { close ->
                        DropdownMenuItem(text = {
                            Text(t("Run auto-match again"))
                        }, leadingIcon = { Icon(Icons.Default.AutoFixHigh, null) }, onClick = {
                            close()
                            toast(
                                ctx,
                                tn(BankImport.autoMatch(accountId), "{0} more line matched", "{0} more lines matched"),
                            )
                        })
                        DropdownMenuItem(text = { Text(t("Remove imported statement")) }, leadingIcon = {
                            Icon(
                                Icons.Default.Delete,
                                null,
                            )
                        }, onClick = {
                            close()
                            confirmClear = true
                        })
                    }
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (!reading) picker.launch(arrayOf("*/*")) },
                icon = {
                    if (reading) {
                        CircularProgressIndicator(
                            Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(Icons.Default.UploadFile, null)
                    }
                },
                text = { Text(if (reading) "Reading…" else "Import statement") },
                containerColor = Brand,
                contentColor = Color.White,
                shape = RoundedCornerShape(50),
            )
        },
        containerColor = Color.White,
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 96.dp)) {
            if (lines.isEmpty()) {
                item {
                    InfoCard(Modifier.padding(16.dp).fillMaxWidth()) {
                        Text(
                            t("Match your bank statement with your books"),
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                        listOf(
                            "1. In net banking, download the statement for ${account.name}: PDF, Excel (.xls / .xlsx) or CSV all work.",
                            "2. Tap Import statement and pick the file. Check the columns once; the app remembers them for this bank.",
                            "3. Lines that match your entries (same amount, within 7 days) are ticked automatically.",
                            "4. For the rest, tap a suggestion, or create the missing Payment / Expense / Transfer in one tap.",
                        ).forEach {
                            Text(it, fontSize = 14.sp, color = TextMuted, modifier = Modifier.padding(vertical = 2.dp))
                        }
                    }
                }
            } else {
                item {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatBox(t("Balance in books"), money(bookBalance), Modifier.weight(1f))
                        StatBox(
                            t("Balance in bank"),
                            bankBalance?.let {
                                money(it)
                            } ?: "Not in file",
                            Modifier.weight(1f),
                            if (bankBalance != null &&
                                abs(bankBalance - bookBalance) > 0.01
                            ) {
                                Amber
                            } else {
                                Color.Unspecified
                            },
                        )
                    }
                    Text(
                        "Statement ${from.dateStr()} – ${to.dateStr()} · ${lines.size} lines · ${matched.size} matched",
                        fontSize = 13.sp,
                        color = TextMuted,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                    if (toCheck.isEmpty() && booksOnly.isEmpty()) {
                        Text(
                            t("Everything is matched ✓"),
                            color = InGreen,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(20.dp, 8.dp),
                        )
                    }
                }
                item {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            "To check (${toCheck.size})",
                            "Not in bank (${booksOnly.size})",
                            "Matched (${matched.size})",
                            "Ignored (${ignored.size})",
                        )
                            .forEachIndexed { i, l ->
                                FilterChip(selected = filter == i, onClick = { filter = i }, label = { Text(l) })
                            }
                    }
                }
                when (filter) {
                    0 -> {
                        if (toCheck.isEmpty()) {
                            item {
                                EmptyState(
                                    Icons.Default.DoneAll,
                                    t("Nothing to check"),
                                    t("Every statement line is matched or ignored"),
                                )
                            }
                        }
                        items(toCheck, key = { it.id }) { l -> UnmatchedCard(l, nav, onCreate = { createFor = l }) }
                    }

                    1 -> {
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
                        items(booksOnly, key = {
                            "b" + it.id
                        }) { e -> EntryRow(e) { nav.navigate(Routes.entryView(e.id)) } }
                    }

                    2 -> items(matched, key = { it.id }) { l -> MatchedCard(l, nav) }

                    else -> items(ignored, key = { it.id }) { l ->
                        LineHeader(l, Modifier.listCard {}) {
                            TextButton(onClick = { Db.updateBankLine(l.copy(ignored = false)) }) { Text(t("Undo")) }
                        }
                    }
                }
            }
        }
    }

    parsed?.let { p -> MappingDialog(p, account, onDismiss = { parsed = null }) }
    lockedPdf?.let { bytes ->
        var pw by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { lockedPdf = null },
            containerColor = Color.White,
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
                TextButton(enabled = pw.isNotEmpty(), onClick = { handle(bytes, pw) }) { Text(t("Open")) }
            },
            dismissButton = { TextButton(onClick = { lockedPdf = null }) { Text(t("Cancel")) } },
        )
    }
    createFor?.let { l ->
        AlertDialog(
            onDismissRequest = { createFor = null },
            containerColor = Color.White,
            shape = RoundedCornerShape(20.dp),
            title = { Text(t("Add to books"), fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        t(
                            if (l.amount >
                                0
                            ) {
                                "Money in {0} on {1}"
                            } else {
                                "Money out {0} on {1}"
                            },
                            moneyAbs(l.amount),
                            l.date.dateStr(),
                        ),
                        color = TextMuted,
                    )
                    Text(l.desc, fontSize = 13.sp, color = TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    BankImport.typesFor(l).filter { Session.canCreate(it) }.forEach { t ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                createFor = null
                                nav.navigate(
                                    Routes.entryEdit(
                                        type = t.name,
                                        party = if (t.usesParty) BankImport.guessParty(l.desc).orEmpty() else "",
                                        bank = l.id,
                                    ),
                                )
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconChip(typeIcon(t), typeColor(t), size = 36)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    if (t ==
                                        EntryType.CONTRA
                                    ) {
                                        (
                                            if (l.amount >
                                                0
                                            ) {
                                                "Cash deposited / transfer in"
                                            } else {
                                                "Cash withdrawn / transfer out"
                                            }
                                            )
                                    } else {
                                        t.label
                                    },
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    when (t) {
                                        EntryType.PAYMENT_IN -> "Customer paid you"
                                        EntryType.PAYMENT_OUT -> "You paid a supplier"
                                        EntryType.EXPENSE -> "Bank charges, rent, salary…"
                                        EntryType.INCOME -> "Interest, commission…"
                                        EntryType.SALE -> "A sale paid straight to the bank"
                                        EntryType.PURCHASE -> "A purchase paid from the bank"
                                        else -> "Between cash and this bank"
                                    },
                                    fontSize = 12.sp,
                                    color = TextMuted,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { createFor = null }) { Text(t("Cancel")) } },
        )
    }
    if (confirmClear) {
        ConfirmDialog(
            t("Remove imported statement?"),
            "All imported lines and matches for ${account.name} are removed. Your entries are not touched.",
            "Remove",
            onDismiss = { confirmClear = false },
        ) { Db.clearBankLines(accountId) }
    }
}

@Composable
private fun LineHeader(l: BankLine, modifier: Modifier, trailing: @Composable () -> Unit = {}) {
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
                    if (l.amount >
                        0
                    ) {
                        "+ "
                    } else {
                        "- "
                    }
                    ) + moneyAbs(l.amount),
                fontWeight = FontWeight.Bold,
                color = if (l.amount >
                    0
                ) {
                    InGreen
                } else {
                    OutRed
                },
            )
            trailing()
        }
    }
}

@Composable
private fun UnmatchedCard(l: BankLine, nav: NavController, onCreate: () -> Unit) {
    val cands = remember(l, Db.entries.size, Db.bankLines.size) { BankImport.candidates(l).take(3) }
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
private fun MatchedCard(l: BankLine, nav: NavController) {
    val e = Db.entry(l.entryId)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).softCard(16).padding(14.dp)) {
        LineHeader(l, Modifier.fillMaxWidth())
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.CheckCircle, null, tint = InGreen, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                if (e ==
                    null
                ) {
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

/** Shows how the statement columns were read; lets the user fix them before importing. */
@Composable
private fun MappingDialog(p: BankImport.Parsed, account: Account, onDismiss: () -> Unit) {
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
                                if (l.amount >
                                    0
                                ) {
                                    "+"
                                } else {
                                    ""
                                }
                                ) + inr(l.amount),
                            fontSize = 12.sp,
                            color = if (l.amount >
                                0
                            ) {
                                InGreen
                            } else {
                                OutRed
                            },
                        )
                    }
                }
                if (skipped >
                    0
                ) {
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
                val auto = BankImport.autoMatch(account.id)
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
                    debit = if (i >=
                        0
                    ) {
                        -1
                    } else {
                        m.debit
                    },
                    credit = if (i >= 0) -1 else m.credit,
                )

                "Dr / Cr column" -> m.copy(drcr = i)

                else -> m.copy(balance = i)
            }
        }
    }
}
