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
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.delay

// ======================= Cash & Bank =======================

@Composable
fun CashBankScreen(nav: NavController) {
    var selected by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<Account?>(null) }
    var period by remember { mutableStateOf(Period.MONTH) }
    var from by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var to by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val range = period.range(from, to)
    val list = remember(Db.revision, range.first, range.last, selected) {
        Db.entries.filter { it.date in range }
            .mapNotNull { e ->
                val d = selected?.let { Db.accountDelta(e, it) } ?: Db.accounts.sumOf { Db.accountDelta(e, it.id) }
                val moved = e.type == EntryType.CONTRA && selected == null
                if (d != 0.0 || moved) e to d else null
            }
            .sortedByDescending { it.first.date }
    }
    val totalIn = list.sumOf { if (it.second > 0) it.second else 0.0 }
    val totalOut = list.sumOf { if (it.second < 0) -it.second else 0.0 }

    Scaffold(
        topBar = {
            BackBar(t("Cash & Bank"), { nav.back() }) {
                IconButton(onClick = {
                    edit = Account(name = "", type = AccountType.BANK)
                }) { Icon(Icons.Default.AddCard, "Add bank account") }
            }
        },
        containerColor = Color.White,
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val total = Db.accounts.sumOf { Db.accountBalance(it) }
                    AccountCard(
                        t("All Accounts"),
                        t("Cash + Bank"),
                        total,
                        selected == null,
                        Icons.Default.AccountBalanceWallet,
                        onEdit = null,
                    ) {
                        selected =
                            null
                    }
                    Db.accounts.forEach { a ->
                        AccountCard(
                            t(a.name),
                            t(a.type.label),
                            Db.accountBalance(a),
                            selected == a.id,
                            if (a.type == AccountType.CASH) Icons.Default.Payments else Icons.Default.AccountBalance,
                            onEdit = { edit = a },
                        ) { selected = a.id }
                    }
                }
            }
            item {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        EntryType.EXPENSE to "Expense",
                        EntryType.INCOME to "Income",
                        EntryType.CONTRA to "Transfer",
                    ).forEach { (t, l) ->
                        OutlinedButton(onClick = {
                            nav.navigate(Routes.entryEdit(type = t.name))
                        }, Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) {
                            Icon(typeIcon(t), null, Modifier.size(16.dp), tint = typeColor(t))
                            Spacer(Modifier.width(4.dp))
                            Text(t(l), color = Ink)
                        }
                    }
                }
            }
            item {
                val banks = Db.accounts.filter {
                    it.type == AccountType.BANK && (selected == null || it.id == selected)
                }
                if (banks.isNotEmpty()) {
                    Column(
                        Modifier.padding(
                            horizontal = 16.dp,
                            vertical = 6.dp,
                        ).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(BrandSoft).padding(12.dp),
                    ) {
                        Text(t("Match with bank statement"), fontWeight = FontWeight.SemiBold)
                        Text(
                            t("Import your bank statement (PDF, Excel or CSV) and tick off entries automatically"),
                            fontSize = 12.sp,
                            color = TextMuted,
                        )
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            banks.forEach { b ->
                                val open = Db.bankLines.count { it.accountId == b.id && !it.matched && !it.ignored }
                                Button(onClick = {
                                    nav.navigate(Routes.bankReco(b.id))
                                }, shape = CircleShape, colors = ButtonDefaults.buttonColors(containerColor = Brand)) {
                                    Icon(Icons.Default.AccountBalance, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(t("Reconcile {0}", t(b.name)) + if (open > 0) " ($open)" else "")
                                }
                            }
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(8.dp))
                PeriodBar(period, from, to, { p, f, t ->
                    period = p
                    from = f
                    to = t
                })
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatBox(t("Money In"), money(totalIn), Modifier.weight(1f), InGreen)
                    StatBox(t("Money Out"), money(totalOut), Modifier.weight(1f), OutRed)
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
            items(list, key = { it.first.id }) { (e, d) ->
                Row(
                    Modifier.listCard {
                        nav.navigate(Routes.entryView(e.id))
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconChip(typeIcon(e.type), typeColor(e.type), size = 40)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            Db.party(e.partyId)?.name ?: e.category.ifBlank { null }
                                ?: if (e.type ==
                                    EntryType.CONTRA
                                ) {
                                    "${Db.account(e.accountId)?.name} → ${Db.account(e.toAccountId)?.name}"
                                } else {
                                    e.type.label
                                },
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${e.type.label} · ${e.numberStr}",
                            fontSize = 12.sp,
                            color = TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(e.date.dateStr(), fontSize = 12.sp, color = TextMuted)
                    }
                    Spacer(Modifier.width(8.dp))
                    AmountText(
                        if (d ==
                            0.0
                        ) {
                            money(e.paid)
                        } else {
                            (
                                if (d >
                                    0
                                ) {
                                    "+ "
                                } else {
                                    "- "
                                }
                                ) + moneyAbs(d)
                        },
                        Modifier.widthIn(max = 140.dp),
                        fontSize = 16.sp,
                        color = when {
                            d > 0 -> InGreen
                            d < 0 -> OutRed
                            else -> Ink
                        },
                    )
                }
            }
        }
    }
    edit?.let { a -> AccountDialog(a) { edit = null } }
}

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
        Modifier.width(
            170.dp,
        ).clip(
            RoundedCornerShape(16.dp),
        ).then(
            if (selected) {
                Modifier.background(
                    Brand,
                )
            } else {
                Modifier.background(Color.White).border(1.dp, Hairline, RoundedCornerShape(16.dp))
            },
        ).clickable(onClick = onClick).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (selected) Color.White else Brand, modifier = Modifier.size(20.dp))
            Spacer(Modifier.weight(1f))
            if (onEdit != null) {
                Icon(
                    Icons.Default.Edit,
                    "Edit",
                    tint = if (selected) Color.White else TextMuted,
                    modifier = Modifier.size(18.dp).clickable(onClick = onEdit),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            name,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.White else Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(sub, fontSize = 12.sp, color = if (selected) Color.White.copy(alpha = .8f) else TextMuted)
        Spacer(Modifier.height(6.dp))
        Text(
            money(balance),
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            color = if (selected) {
                Color.White
            } else if (balance <
                0
            ) {
                OutRed
            } else {
                Ink
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun AccountDialog(a: Account, onDismiss: () -> Unit) {
    val isNew = Db.account(a.id) == null
    var name by remember { mutableStateOf(a.name) }
    var opening by remember { mutableStateOf(a.openingBalance.field()) }
    var details by remember { mutableStateOf(a.details) }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(if (isNew) "Add Bank Account" else "Edit ${a.type.label} Account", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(name, { name = it }, t("Account name *"))
                Field(opening, { opening = it }, t("Opening balance"), number = true, prefix = Db.settings.currency)
                if (a.type ==
                    AccountType.BANK
                ) {
                    Field(details, { details = it }, t("Bank, A/c no., IFSC (optional)"), singleLine = false)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                Db.saveAccount(
                    a.copy(
                        name = name.trim(),
                        openingBalance = num(opening),
                        details = details.trim(),
                    ),
                )
                onDismiss()
            }) { Text(t("Save")) }
        },
        dismissButton = {
            Row {
                if (!isNew && a.id != CASH_ACCOUNT &&
                    a.id != BANK_ACCOUNT
                ) {
                    TextButton(onClick = { confirmDelete = true }) { Text(t("Delete"), color = OutRed) }
                }
                TextButton(onClick = onDismiss) { Text(t("Cancel")) }
            }
        },
    )
    if (confirmDelete) {
        ConfirmDialog("Delete ${a.name}?", "Its entries will move to Cash in Hand.", onDismiss = {
            confirmDelete =
                false
        }) {
            Db.deleteAccount(a.id)
            onDismiss()
        }
    }
}

// ======================= Staff & roles =======================

@Composable
fun StaffScreen(nav: NavController) {
    var edit by remember { mutableStateOf<Staff?>(null) }
    var del by remember { mutableStateOf<Staff?>(null) }
    val hasOwnerPin = Db.settings.pin.isNotEmpty()
    Scaffold(
        topBar = { BackBar(t("Staff & Roles"), { nav.back() }) },
        floatingActionButton = {
            if (hasOwnerPin) {
                ExtendedFloatingActionButton(
                    onClick = {
                        edit = Staff()
                    },
                    icon = { Icon(Icons.Default.PersonAdd, null) },
                    text = { Text(t("Add Staff")) },
                    containerColor = Brand,
                    contentColor = Color.White,
                    shape = CircleShape,
                )
            }
        },
        containerColor = Color.White,
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                InfoCard(Modifier.padding(16.dp).fillMaxWidth()) {
                    Text(t("Staff share this phone"), fontWeight = FontWeight.Bold)
                    Text(
                        "Each staff member gets a 4-digit PIN. When the app opens they enter their PIN and only see " +
                            "what their role allows. " +
                            "Entries show who added them.",
                        fontSize = 13.sp,
                        color = TextMuted,
                    )
                    if (!hasOwnerPin) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            t(
                                "First set your own Owner PIN in Settings → App Lock, so staff can't open the owner account.",
                            ),
                            color = OutRed,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
            item { SectionTitle(t("Roles")) }
            items(Role.entries.filter { it != Role.OWNER }) { r ->
                Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    Text(r.label, fontWeight = FontWeight.SemiBold)
                    Text(r.description, fontSize = 13.sp, color = TextMuted)
                }
            }
            item { SectionTitle("Staff (${Db.staff.size})") }
            if (Db.staff.isEmpty()) {
                item {
                    EmptyState(Icons.Default.Group, t("No staff added"), if (hasOwnerPin) "Tap Add Staff" else "")
                }
            }
            items(Db.staff, key = { it.id }) { s ->
                Row(Modifier.listCard { edit = s }, verticalAlignment = Alignment.CenterVertically) {
                    LetterChip(s.name)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name, fontWeight = FontWeight.SemiBold)
                        Text(s.role.label, fontSize = 13.sp, color = TextMuted)
                    }
                    IconButton(onClick = { del = s }) { Icon(Icons.Default.Delete, "Remove", tint = TextMuted) }
                }
            }
        }
    }
    edit?.let { s -> StaffDialog(s) { edit = null } }
    del?.let { s ->
        ConfirmDialog("Remove ${s.name}?", "They will no longer be able to open the app.", "Remove", onDismiss = {
            del =
                null
        }) { Db.deleteStaff(s.id) }
    }
}

@Composable
private fun StaffDialog(s: Staff, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(s.name) }
    // A stored PIN is a hash: start empty when editing; leaving it empty keeps the old PIN.
    var pin by remember { mutableStateOf(if (Pins.isHashed(s.pin)) "" else s.pin) }
    var role by remember { mutableStateOf(s.role) }
    val pinTaken = remember(pin) {
        pin.length == 4 &&
            (Pins.matches(pin, Db.settings.pin) || Db.staff.any { it.id != s.id && Pins.matches(pin, it.pin) })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
        title = { Text(if (s.name.isEmpty()) "Add Staff" else "Edit Staff", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(name, { name = it }, t("Staff name *"))
                OutlinedTextField(
                    pin, {
                        if (it.length <= 4 &&
                            it.all(Char::isDigit)
                        ) {
                            pin = it
                        }
                    }, label = {
                        Text(if (Pins.isHashed(s.pin)) t("New 4-digit PIN (empty = keep)") else t("4-digit PIN *"))
                    }, singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                    ),
                    visualTransformation = PasswordVisualTransformation(),
                    isError = pinTaken, supportingText = {
                        if (pinTaken) Text(t("This PIN is already used"))
                    }, modifier = Modifier.fillMaxWidth(),
                )
                Text(t("Role"), fontWeight = FontWeight.SemiBold)
                Role.entries.filter { it != Role.OWNER }.forEach { r ->
                    Row(
                        Modifier.fillMaxWidth().selectable(role == r) {
                            role = r
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(role == r, { role = r })
                        Column {
                            Text(r.label, fontWeight = FontWeight.Medium)
                            Text(r.description, fontSize = 12.sp, color = TextMuted)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled =
                name.isNotBlank() && (pin.length == 4 || (pin.isEmpty() && Pins.isHashed(s.pin))) && !pinTaken,
                onClick = {
                    Db.saveStaff(
                        s.copy(
                            name = name.trim(),
                            pin = if (pin.isEmpty() ||
                                pin == s.pin
                            ) {
                                s.pin.ifEmpty { pin }
                            } else {
                                Pins.hash(pin)
                            },
                            role = role,
                        ),
                    )
                    onDismiss()
                },
            ) { Text(t("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

// ======================= Lock screen (owner PIN, staff PIN, fingerprint) =======================

fun biometricAvailable(ctx: android.content.Context): Boolean =
    BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
        BiometricManager.BIOMETRIC_SUCCESS

fun askFingerprint(activity: FragmentActivity, onOk: () -> Unit) {
    val prompt =
        BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()
            },
        )
    prompt.authenticate(
        BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock ${Db.settings.businessName.ifBlank { "Stock Book" }}")
            .setSubtitle("Owner login")
            .setNegativeButtonText("Use PIN")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .build(),
    )
}

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? FragmentActivity
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    // Too many wrong PINs: count down before the keypad works again.
    var waitSec by remember { mutableIntStateOf(((Pins.waitMs() + 999) / 1000).toInt()) }
    LaunchedEffect(Db.settings.pinLockUntil) {
        while (true) {
            waitSec = ((Pins.waitMs() + 999) / 1000).toInt()
            if (waitSec <= 0) break
            delay(1000)
        }
    }
    val bio = Db.settings.bioUnlock && Db.settings.pin.isNotEmpty() && activity != null && biometricAvailable(ctx)
    fun ownerIn() {
        Session.user = null
        onUnlock()
    }
    LaunchedEffect(Unit) { if (bio) askFingerprint(activity) { ownerIn() } }

    Column(
        Modifier.fillMaxSize().background(Brand).systemBarsPadding().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Default.Lock, null, tint = Color.White, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text(
            Db.settings.businessName.ifBlank {
                "Stock Book"
            },
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            t(if (Db.staff.isEmpty()) "Enter your PIN" else "Owner or staff: enter your PIN"),
            color = Color.White.copy(alpha = .8f),
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(4) { i ->
                Box(
                    Modifier.size(16.dp).background(
                        if (i <
                            pin.length
                        ) {
                            Color.White
                        } else {
                            Color.White.copy(alpha = .3f)
                        },
                        CircleShape,
                    ),
                )
            }
        }
        if (waitSec >
            0
        ) {
            Text(
                t("Too many wrong PINs. Try again in {0} s", waitSec),
                color = OnBrandError,
                modifier = Modifier.padding(top = 10.dp),
            )
        } else if (error) {
            Text(t("Wrong PIN"), color = OnBrandError, modifier = Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(24.dp))
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", if (bio) "☝" else "", "0", "⌫")
        keys.chunked(3).forEach { row ->
            Row {
                row.forEach { k ->
                    Box(
                        Modifier.size(78.dp).padding(6.dp).clip(CircleShape)
                            .background(if (k.isEmpty()) Color.Transparent else Color.White.copy(alpha = .12f))
                            .clickable(enabled = k.isNotEmpty() && (waitSec <= 0 || k == "☝")) {
                                error = false
                                when {
                                    k == "⌫" -> pin = pin.dropLast(1)

                                    k == "☝" -> activity?.let { askFingerprint(it) { ownerIn() } }

                                    pin.length < 4 -> {
                                        pin += k
                                        if (pin.length == 4) {
                                            val typed = pin
                                            val staff = Db.staff.firstOrNull { Pins.matches(typed, it.pin) }
                                            when {
                                                Pins.matches(typed, Db.settings.pin) -> {
                                                    Pins.recordSuccess()
                                                    // An older, weaker hash is replaced now that the PIN is known to be right.
                                                    Pins.strengthened(typed, Db.settings.pin)?.let { h ->
                                                        Db.updateSettings { it.copy(pin = h) }
                                                    }
                                                    ownerIn()
                                                }

                                                staff != null -> {
                                                    Pins.recordSuccess()
                                                    Pins.strengthened(typed, staff.pin)?.let { h ->
                                                        Db.saveStaff(staff.copy(pin = h))
                                                    }
                                                    Session.user = Db.staff.firstOrNull { it.id == staff.id } ?: staff
                                                    onUnlock()
                                                }

                                                else -> {
                                                    Pins.recordFailure()
                                                    error = true
                                                    pin = ""
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (k ==
                            "☝"
                        ) {
                            Icon(
                                Icons.Default.Fingerprint,
                                "Fingerprint",
                                tint = Color.White,
                                modifier = Modifier.size(30.dp),
                            )
                        } else {
                            Text(k, color = Color.White, fontSize = 24.sp)
                        }
                    }
                }
            }
        }
    }
}
