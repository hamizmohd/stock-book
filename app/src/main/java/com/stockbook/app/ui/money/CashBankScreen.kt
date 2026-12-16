@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.delay

// ======================= Cash & Bank =======================

@Composable
fun CashBankScreen(nav: NavController) {
    val app = LocalContext.current.container
    val vm = viewModel { CashBankViewModel(app.shop, app.accounts) }
    var edit by remember { mutableStateOf<Account?>(null) }
    val list = vm.moves
    val totalIn = list.sumOf { if (it.second > 0) it.second else 0.0 }
    val totalOut = list.sumOf { if (it.second < 0) -it.second else 0.0 }

    Scaffold(
        topBar = {
            BackBar(t("Cash & Bank"), { nav.back() }) {
                AddAccountMenu { type -> edit = Account(name = "", type = type) }
            }
        },
        containerColor = Surface2,
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = Space.Xxxl)) {
            item { AccountCards(vm, onEdit = { edit = it }) }
            // Below zero with no starting amount: the shop's first purchases were paid from cash the app never heard of.
            vm.accountsList.firstOrNull {
                it.type.isMoney && it.openingBalance == Paise.ZERO && vm.balance(it) < 0
            }?.let { a ->
                item { NoOpeningCashHint(t(a.name)) { edit = a } }
            }
            item { QuickMoneyButtons { type -> nav.navigate(Routes.entryEdit(type = type.name)) } }
            if (vm.loansAndAssets.isNotEmpty()) {
                item { SectionTitle(t("Loans & fixed assets")) }
                items(vm.loansAndAssets, key = { it.id }) { a ->
                    LoanOrAssetRow(a, vm.balance(a), onEdit = { edit = a }) { route -> nav.navigate(route) }
                }
            }
            item { BankMatchCard(vm.banksToReconcile()) { nav.navigate(Routes.bankReco(it.id)) } }
            item {
                Spacer(Modifier.height(Space.S))
                PeriodBar(vm.period, vm.from, vm.to, { p, f, t -> vm.onEvent(CashBankEvent.ChangePeriod(p, f, t)) })
                Row(Modifier.padding(Space.L), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                    StatBox(t("Money in"), money(totalIn), Modifier.weight(1f), InGreen)
                    StatBox(t("Money out"), money(totalOut), Modifier.weight(1f), OutRed)
                }
            }
            if (list.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Default.AccountBalanceWallet,
                        t("No money movement"),
                        t("Sales, purchases, payments and expenses appear here"),
                    )
                }
            }
            items(list, key = {
                it.first.id
            }) { (e, d) -> MoneyMoveRow(e, d, vm.shop) { nav.navigate(Routes.entryView(e.id)) } }
        }
    }
    edit?.let { a -> AccountDialog(a, vm) { edit = null } }
}

/** An account below zero that never had a starting amount: ask for the money that was in it on day one. */
@Composable
private fun NoOpeningCashHint(name: String, onSet: () -> Unit) {
    InfoCard(Modifier.padding(horizontal = Space.L, vertical = Space.Xs).fillMaxWidth()) {
        Text(t("{0} is below zero", name), fontWeight = FontWeight.SemiBold, color = OutRed)
        Text(
            t("Enter how much money it had when you started using Stock Book, and the balance will be right."),
            style = SbType.BodySmall,
            color = TextMuted,
        )
        TextButton(onClick = onSet) { Text(t("Set starting amount")) }
    }
}

/** The top bar's "+": a bank account, a loan or a fixed asset. */
@Composable
private fun AddAccountMenu(onPick: (AccountType) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.AddCard, t("Add account")) }
        DropdownMenu(open, { open = false }) {
            listOf(
                AccountType.BANK to "Bank account",
                AccountType.LOAN to "Loan taken",
                AccountType.ASSET to "Fixed asset",
            ).forEach { (type, label) ->
                DropdownMenuItem(
                    text = { Text(t(label)) },
                    leadingIcon = { Icon(accountIcon(type), null) },
                    onClick = {
                        open = false
                        onPick(type)
                    },
                )
            }
        }
    }
}

/**
 * A loan or fixed asset (backlog 13): what is still owed or what it is worth, and the two things done with it.
 * A loan is taken into the bank and repaid from it (transfers); an asset is bought (a transfer into it) and loses
 * value each year (depreciation, an expense paid from the asset).
 */
@Composable
private fun LoanOrAssetRow(a: Account, balance: Double, onEdit: () -> Unit, open: (String) -> Unit) {
    val loan = a.type == AccountType.LOAN
    Column(Modifier.listCard(onEdit)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip(accountIcon(a.type), if (loan) OutRed else Brand, size = 40)
            Spacer(Modifier.width(Space.M))
            Column(Modifier.weight(1f)) {
                Text(a.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(t(a.type.label), a.details).filter { it.isNotBlank() }.joinToString(" · "),
                    style = SbType.Caption,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(if (loan) t("To repay") else t("Value"), style = SbType.Caption, color = TextMuted)
                AmountText(
                    moneyAbs(balance),
                    style = SbType.Body,
                    color = if (loan && balance < -0.004) OutRed else Ink,
                )
            }
        }
        Spacer(Modifier.height(Space.S))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            val contra = EntryType.CONTRA.name
            if (loan) {
                OutlinedButton(onClick = { open(Routes.moneyEntry(contra, a.id, BANK_ACCOUNT)) }, Modifier.weight(1f)) {
                    Text(t("Loan received"))
                }
                OutlinedButton(onClick = { open(Routes.moneyEntry(contra, BANK_ACCOUNT, a.id)) }, Modifier.weight(1f)) {
                    Text(t("Repay"))
                }
            } else {
                OutlinedButton(onClick = { open(Routes.moneyEntry(contra, BANK_ACCOUNT, a.id)) }, Modifier.weight(1f)) {
                    Text(t("Bought / added"))
                }
                OutlinedButton(
                    onClick = { open(Routes.moneyEntry(EntryType.EXPENSE.name, a.id, category = DEPRECIATION)) },
                    Modifier.weight(1f),
                ) { Text(t("Depreciation")) }
            }
        }
    }
}

/** The expense category for a fixed asset's loss of value. */
const val DEPRECIATION = "Depreciation"

@Composable
private fun AccountCard(
    name: String,
    sub: String,
    balance: Double,
    selected: Boolean,
    icon: ImageVector,
    onEdit: (() -> Unit)?,
    onClick: () -> Unit,
) {
    Column(
        Modifier.width(170.dp).clip(Corners.Card).then(
            if (selected) {
                Modifier.background(Brand)
            } else {
                Modifier.background(Surface2).border(1.dp, Hairline, Corners.Card)
            },
        ).clickable(onClick = onClick).padding(Space.M),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (selected) OnBrand else Brand, modifier = Modifier.size(20.dp))
            Spacer(Modifier.weight(1f))
            if (onEdit != null) {
                Icon(
                    Icons.Default.Edit,
                    t("Edit"),
                    tint = if (selected) OnBrand else TextMuted,
                    modifier = Modifier.size(18.dp).clickable(onClick = onEdit),
                )
            }
        }
        Spacer(Modifier.height(Space.S))
        Text(
            name,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) OnBrand else Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(sub, style = SbType.Caption, color = if (selected) OnBrand.copy(alpha = .8f) else TextMuted)
        Spacer(Modifier.height(Space.Xs))
        Text(
            money(balance),
            fontWeight = FontWeight.Bold,
            style = SbType.Title,
            color = when {
                selected -> OnBrand
                balance < 0 -> OutRed
                else -> Ink
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun AccountDialog(a: Account, vm: CashBankViewModel, onDismiss: () -> Unit) {
    val isNew = vm.isNew(a)
    val loan = a.type == AccountType.LOAN
    var name by remember { mutableStateOf(a.name) }
    // A loan's opening balance is typed as the amount still to repay (stored below zero: money owed).
    var opening by remember {
        mutableStateOf((if (loan) -a.openingBalance.rupees() else a.openingBalance.rupees()).field())
    }
    var details by remember { mutableStateOf(a.details) }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(accountDialogTitle(a.type, isNew), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Field(name, { name = it }, t(if (loan) "Lender (bank or person) *" else "Account name *"))
                Field(opening, { opening = it }, t(openingLabel(a.type)), number = true, prefix = vm.currency)
                accountDetailsHint(a.type)?.let { hint ->
                    Field(details, { details = it }, t(hint), singleLine = false)
                }
                if (isNew && !a.type.isMoney) {
                    Text(
                        t(
                            if (loan) {
                                "Money taken or repaid later: use Loan received and Repay."
                            } else {
                                "Buy it with Bought / added; record its loss of value each year with Depreciation."
                            },
                        ),
                        style = SbType.Caption,
                        color = TextMuted,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                val amount = num(opening).let { if (loan) -it else it }
                vm.save(a.copy(name = name.trim(), openingBalance = Paise.of(amount), details = details.trim()))
                onDismiss()
            }) { Text(t("Save")) }
        },
        dismissButton = {
            Row {
                if (!isNew && a.id != CASH_ACCOUNT && a.id != BANK_ACCOUNT) {
                    TextButton(onClick = { confirmDelete = true }) { Text(t("Delete"), color = OutRed) }
                }
                TextButton(onClick = onDismiss) { Text(t("Cancel")) }
            }
        },
    )
    if (confirmDelete) {
        ConfirmDialog(t("Delete {0}?", a.name), t("Its entries will move to Cash in Hand."), onDismiss = {
            confirmDelete = false
        }) {
            vm.delete(a)
            onDismiss()
        }
    }
}

private fun accountDialogTitle(type: AccountType, isNew: Boolean): String = t(
    when (type) {
        AccountType.LOAN -> if (isNew) "Add a loan" else "Edit loan"
        AccountType.ASSET -> if (isNew) "Add a fixed asset" else "Edit fixed asset"
        AccountType.CASH -> "Edit cash account"
        AccountType.BANK -> if (isNew) "Add bank account" else "Edit bank account"
    },
)

private fun openingLabel(type: AccountType): String = when (type) {
    AccountType.LOAN -> "Still to repay today"
    AccountType.ASSET -> "Value today"
    else -> "Opening balance"
}

/** What the notes field of an account of [type] asks for (none for cash). */
private fun accountDetailsHint(type: AccountType): String? = when (type) {
    AccountType.BANK -> "Bank, A/c no., IFSC (optional)"
    AccountType.LOAN -> "Interest rate, EMI, loan no. (optional)"
    AccountType.ASSET -> "Bought on, bill no., notes (optional)"
    AccountType.CASH -> null
}

/** "All accounts" then one card per cash or bank account; tap to filter, pencil to edit. */
@Composable
private fun AccountCards(vm: CashBankViewModel, onEdit: (Account) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.L, vertical = Space.S),
        horizontalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        val total = vm.total
        AccountCard(
            t("All accounts"),
            t("Cash + bank"),
            total,
            vm.selected == null,
            Icons.Default.AccountBalanceWallet,
            onEdit = null,
        ) {
            vm.onEvent(CashBankEvent.Select(null))
        }
        vm.accountsList.forEach { a ->
            AccountCard(
                t(a.name),
                t(a.type.label),
                vm.balance(a),
                vm.selected == a.id,
                accountIcon(a.type),
                onEdit = { onEdit(a) },
            ) { vm.onEvent(CashBankEvent.Select(a.id)) }
        }
    }
}

/** New expense, income or transfer in one tap. */
@Composable
private fun QuickMoneyButtons(onNew: (EntryType) -> Unit) {
    Row(
        Modifier.padding(horizontal = Space.L, vertical = Space.Xs),
        horizontalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        listOf(
            EntryType.EXPENSE to "Expense",
            EntryType.INCOME to "Income",
            EntryType.CONTRA to "Transfer",
        ).forEach { (t, l) ->
            OutlinedButton(onClick = { onNew(t) }, Modifier.weight(1f), contentPadding = PaddingValues(Space.Xs)) {
                Icon(typeIcon(t), null, Modifier.size(16.dp), tint = typeColor(t))
                Spacer(Modifier.width(Space.Xs))
                Text(t(l), color = Ink)
            }
        }
    }
}

/** Bank accounts whose statement can be matched, each with the lines still to check. */
@Composable
private fun BankMatchCard(banks: List<Pair<Account, Int>>, onOpen: (Account) -> Unit) {
    if (banks.isNotEmpty()) {
        Column(
            Modifier.padding(horizontal = Space.L, vertical = Space.Xs).banner(BrandSoft).bannerPadding(),
        ) {
            Text(t("Match with bank statement"), fontWeight = FontWeight.SemiBold)
            Text(
                t("Import your bank statement (PDF, Excel or CSV) and tick off entries automatically"),
                style = SbType.Caption,
                color = TextMuted,
            )
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(top = Space.Xs),
                horizontalArrangement = Arrangement.spacedBy(Space.S),
            ) {
                banks.forEach { (b, open) ->
                    Button(onClick = { onOpen(b) }) {
                        Icon(Icons.Default.AccountBalance, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(Space.Xs))
                        Text(t("Match {0} statement", t(b.name)) + if (open > 0) " ($open)" else "")
                    }
                }
            }
        }
    }
}

/** One entry that moved money: who or what, its number and date, and the amount in or out. */
@Composable
private fun MoneyMoveRow(e: Entry, d: Double, shop: com.stockbook.app.data.ledger.ShopQueries, onClick: () -> Unit) {
    Row(
        Modifier.listCard(onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconChip(typeIcon(e.type), typeColor(e.type), size = 40)
        Spacer(Modifier.width(Space.M))
        Column(Modifier.weight(1f)) {
            Text(
                shop.party(e.partyId)?.name ?: e.category.ifBlank { null }?.let(::t)
                    ?: if (e.type == EntryType.SALE) {
                        t("Walk-in sale")
                    } else if (e.type == EntryType.CONTRA) {
                        "${shop.account(e.accountId)?.name?.let(::t)} → ${shop.account(e.toAccountId)?.name?.let(::t)}"
                    } else {
                        e.type.label
                    },
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${e.type.label} · ${e.numberStr}",
                style = SbType.Caption,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(e.date.dateStr(), style = SbType.Caption, color = TextMuted)
        }
        Spacer(Modifier.width(Space.S))
        AmountText(
            if (d == 0.0) {
                money(e.paid.rupees())
            } else {
                (
                    if (d > 0) {
                        "+ "
                    } else {
                        "- "
                    }
                    ) + moneyAbs(d)
            },
            Modifier.widthIn(max = 140.dp),
            style = SbType.Body,
            color = when {
                d > 0 -> InGreen
                d < 0 -> OutRed
                else -> Ink
            },
        )
    }
}
