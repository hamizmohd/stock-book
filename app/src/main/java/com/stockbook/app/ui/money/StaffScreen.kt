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

// ======================= Staff & roles =======================

/** What staff PINs and roles are for, and a warning while the owner has no PIN of their own. */
@Composable
private fun StaffIntro(hasOwnerPin: Boolean) {
    InfoCard(Modifier.padding(Space.L).fillMaxWidth()) {
        Text(t("Staff share this phone"), fontWeight = FontWeight.Bold)
        Text(
            t(
                "Each staff member gets a 4-digit PIN. When the app opens they enter their PIN and only see what their role allows. Entries show who added them.",
            ),
            style = SbType.BodySmall,
            color = TextMuted,
        )
        if (!hasOwnerPin) {
            Spacer(Modifier.height(Space.S))
            Text(
                t("First set your own Owner PIN in Settings → App Lock, so staff can't open the owner account."),
                color = OutRed,
                style = SbType.BodySmall,
            )
        }
    }
}

@Composable
private fun StaffRow(s: Staff, onOpen: () -> Unit, onRemove: () -> Unit) {
    Row(Modifier.listCard(onOpen), verticalAlignment = Alignment.CenterVertically) {
        LetterChip(s.name)
        Spacer(Modifier.width(Space.M))
        Column(Modifier.weight(1f)) {
            Text(s.name, fontWeight = FontWeight.SemiBold)
            Text(s.role.label, style = SbType.BodySmall, color = TextMuted)
        }
        IconButton(onClick = onRemove) { Icon(Icons.Default.Delete, t("Remove"), tint = TextMuted) }
    }
}

@Composable
fun StaffScreen(nav: NavController) {
    val app = LocalContext.current.container
    val vm = viewModel { StaffViewModel(app.shop, app.staff, app.settings) }
    var edit by remember { mutableStateOf<Staff?>(null) }
    var del by remember { mutableStateOf<Staff?>(null) }
    val hasOwnerPin = vm.hasOwnerPin
    Scaffold(
        topBar = { BackBar(t("Staff & roles"), { nav.back() }) },
        floatingActionButton = {
            if (hasOwnerPin) {
                AddFab(t("Add staff"), Icons.Default.PersonAdd) {
                    edit = Staff(joinedOn = com.stockbook.app.data.Payroll.dayOf(System.currentTimeMillis()))
                }
            }
        },
        containerColor = Surface2,
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = Space.UnderFab)) {
            item { StaffIntro(hasOwnerPin) }
            item { SectionTitle(t("Roles")) }
            item {
                Row(Modifier.padding(Space.L), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                    Button(onClick = { nav.navigate("staffDevices") }) { Text(t("Staff phones")) }
                    OutlinedButton(onClick = { nav.navigate(Routes.ATTENDANCE) }) { Text(t("Attendance & salary")) }
                }
            }
            items(Role.entries.filter { it != Role.OWNER }) { r ->
                Column(Modifier.padding(horizontal = Space.Xl, vertical = Space.Xs)) {
                    Text(r.label, fontWeight = FontWeight.SemiBold)
                    Text(r.description, style = SbType.BodySmall, color = TextMuted)
                }
            }
            item { SectionTitle(t("Staff ({0})", vm.list.size)) }
            if (vm.list.isEmpty()) {
                item {
                    EmptyState(Icons.Default.Group, t("No staff added"), if (hasOwnerPin) t("Tap Add staff") else "")
                }
            }
            items(vm.list, key = { it.id }) { s -> StaffRow(s, onOpen = { edit = s }, onRemove = { del = s }) }
        }
    }
    val gate = rememberOwnerGate()
    edit?.let { s -> StaffDialog(s, vm, gate) { edit = null } }
    del?.let { s ->
        ConfirmDialog(
            t("Remove {0}?", s.name),
            t("They will no longer be able to open the app."),
            t("Remove"),
            onDismiss = { del = null },
        ) { gate.then { vm.delete(s) } }
    }
}

/**
 * A staff member's 4-digit PIN; when [keeps], one is set already and leaving this empty keeps it. Says so when the
 * PIN is [taken] by someone else or too [easy] to guess.
 */
@Composable
private fun StaffPinField(pin: String, onPin: (String) -> Unit, keeps: Boolean, taken: Boolean, easy: Boolean) {
    OutlinedTextField(
        pin,
        { if (it.length <= 4 && it.all(Char::isDigit)) onPin(it) },
        label = { Text(if (keeps) t("New 4-digit PIN (empty = keep)") else t("4-digit PIN *")) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        visualTransformation = PasswordVisualTransformation(),
        isError = taken || easy,
        supportingText = {
            when {
                taken -> Text(t("This PIN is already used"))
                easy -> Text(t("This PIN is too easy to guess. Choose another."))
            }
        },
        modifier = Modifier.fillMaxWidth(),
        colors = fieldColors(),
    )
}

@Composable
private fun StaffDialog(s: Staff, vm: StaffViewModel, gate: OwnerGate, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(s.name) }
    // A stored PIN is a hash: start empty when editing; leaving it empty keeps the old PIN.
    var pin by remember { mutableStateOf(if (Pins.isHashed(s.pin)) "" else s.pin) }
    var role by remember { mutableStateOf(s.role) }
    var salary by remember { mutableStateOf(if (s.salary > 0) s.salary.field() else "") }
    var daily by remember { mutableStateOf(s.dailyWage) }
    val taken = rememberPinTaken(vm, pin, s.id)
    val pinTaken = taken == true
    val easy = EasyGuess.pin(pin)
    AlertDialog(
        properties = SecureDialog,
        onDismissRequest = onDismiss,
        title = { Text(t(if (s.name.isEmpty()) "Add Staff" else "Edit Staff"), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Space.S),
            ) {
                Field(name, { name = it }, t("Staff name *"))
                StaffPinField(pin, { pin = it }, keeps = Pins.isHashed(s.pin), taken = pinTaken, easy = easy)
                Field(
                    salary,
                    { salary = it },
                    if (daily) t("Wage per day (optional)") else t("Salary per month (optional)"),
                    number = true,
                )
                CheckRow(daily, { daily = it }, t("Paid per day worked"))
                Text(t("Role"), fontWeight = FontWeight.SemiBold)
                Role.entries.filter { it != Role.OWNER }.forEach { r ->
                    Row(
                        Modifier.fillMaxWidth().selectable(role == r) {
                            role = r
                        }.padding(vertical = Space.Xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(role == r, { role = r })
                        Column {
                            Text(r.label, fontWeight = FontWeight.Medium)
                            Text(r.description, style = SbType.Caption, color = TextMuted)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled =
                name.isNotBlank() && (pin.length == 4 || (pin.isEmpty() && Pins.isHashed(s.pin))) && taken == false &&
                    !easy,
                onClick = {
                    onDismiss()
                    gate.then { vm.save(s, name, pin, role, num(salary).coerceAtLeast(0.0), daily) }
                },
            ) { Text(t("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

/**
 * Whether [pin] is already the owner's or another staff member's, checked off the screen's thread: null until the
 * answer for exactly the PIN now typed is in, so Save (which waits for false) can never take a PIN still being checked.
 */
@Composable
private fun rememberPinTaken(vm: StaffViewModel, pin: String, staffId: String): Boolean? {
    var answer by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    LaunchedEffect(pin) { if (pin.length == 4) answer = pin to vm.pinTaken(pin, staffId) }
    return if (pin.length != 4) false else answer?.takeIf { it.first == pin }?.second
}
