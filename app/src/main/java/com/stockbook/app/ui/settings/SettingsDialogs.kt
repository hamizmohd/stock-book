@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun PrinterDialog(onDismiss: () -> Unit) {
    val vm = settingsViewModel()
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    LaunchedEffect(Unit) { ThermalPrinter.permission?.let { if (!ThermalPrinter.hasPermission(ctx)) perm.launch(it) } }
    val devices = remember(refresh) { ThermalPrinter.paired(ctx) }
    val s = vm.settings
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Thermal printer"), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    t(
                        "Pair the printer in your phone's Bluetooth settings first (PIN is often 0000 or 1234), then choose it here.",
                    ),
                    fontSize = 13.sp,
                    color = TextMuted,
                )
                if (!ThermalPrinter.hasPermission(ctx)) {
                    TextButton(onClick = {
                        ThermalPrinter.permission?.let { perm.launch(it) }
                    }) { Text(t("Allow Bluetooth access")) }
                } else if (devices.isEmpty()) {
                    Text(t("No paired Bluetooth devices found"), color = OutRed, fontSize = 13.sp)
                }
                devices.forEach { d ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            vm.update { it.copy(printerAddress = d.address, printerName = d.name) }
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(s.printerAddress == d.address, {
                            vm.update { it.copy(printerAddress = d.address, printerName = d.name) }
                        })
                        Column {
                            Text(d.name, fontWeight = FontWeight.Medium)
                            Text(d.address, fontSize = 11.sp, color = TextMuted)
                        }
                    }
                }
                Text(t("Paper width"), fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = s.printerChars < 48, onClick = {
                        vm.update { it.copy(printerChars = 32) }
                    }, label = { Text(t("58 mm (2 inch)")) })
                    FilterChip(selected = s.printerChars >= 48, onClick = {
                        vm.update { it.copy(printerChars = 48) }
                    }, label = { Text(t("80 mm (3 inch)")) })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = s.printerAddress.isNotBlank(), onClick = {
                toast(ctx, t("Printing test…"))
                ThermalPrinter.send(vm.shop, ctx, ThermalPrinter.test(vm.shop)) { err ->
                    toast(ctx, err ?: "Test printed")
                }
            }) { Text(t("Test print")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Done")) } },
    )
}

/** The backup password set now, asked before it is changed or removed. */
@Composable
private fun CurrentBackupPasswordField(value: String, wrong: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value,
        onChange,
        label = { Text(t("Current backup password")) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        isError = wrong,
        supportingText = { if (wrong) Text(t("Wrong backup password")) },
        colors = fieldColors(),
    )
}

/** The new backup password, typed twice; says so when the two differ. */
@Composable
private fun NewBackupPasswordFields(pw: String, onPw: (String) -> Unit, again: String, onAgain: (String) -> Unit) {
    val mismatch = again.isNotEmpty() && again != pw
    val easy = EasyGuess.password(pw)
    OutlinedTextField(
        pw,
        onPw,
        label = { Text(t("Password (at least 6 characters)")) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        isError = easy,
        supportingText = { if (easy) Text(t("This password is too easy to guess. Choose another.")) },
        colors = fieldColors(),
    )
    OutlinedTextField(
        again,
        onAgain,
        label = { Text(t("Type it again")) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        isError = mismatch,
        colors = fieldColors(),
    )
    if (mismatch) Text(t("Passwords don't match"), color = OutRed, fontSize = 12.sp)
}

/**
 * Changing or removing a backup password needs the current one: otherwise someone could set their own and the owner's
 * next backups (and this phone's data file) would be locked with a password the owner doesn't know. Returns null when
 * [typed] isn't the [stored] one, else the stored key for [newPassword] ("" for none). Checking and making a key are
 * deliberately slow (600,000 rounds each, nearly a second on a budget phone): both run off the screen's thread.
 */
private suspend fun checkedNewKey(stored: String, typed: String, newPassword: String?): String? =
    withContext(Dispatchers.Default) {
        if (stored.isNotBlank() && !BackupCrypto.matches(typed, stored)) {
            null
        } else {
            newPassword?.let(BackupCrypto::newStoredKey).orEmpty()
        }
    }

/** Sets, changes or removes the password that locks backup files (changing or removing needs the current one). */
@Composable
internal fun BackupPasswordDialog(onDismiss: () -> Unit) {
    val vm = settingsViewModel()
    val ctx = LocalContext.current
    val hasKey = vm.settings.backupKey.isNotBlank()
    var current by remember { mutableStateOf("") }
    var currentWrong by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Changing or removing a backup password needs the current one ([checkedNewKey]); [done] gets the new stored key.
    fun afterCurrentChecked(newPassword: String?, done: (String) -> Unit) {
        val stored = vm.settings.backupKey
        val typed = current
        working = true
        scope.launch {
            val newKey = checkedNewKey(stored, typed, newPassword)
            working = false
            currentWrong = newKey == null
            newKey?.let(done)
        }
    }
    AlertDialog(
        properties = SecureDialog,
        onDismissRequest = onDismiss,
        title = { Text(t("Backup password")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    t("New backups are locked with this password. Without it they can't be restored, so keep it safe."),
                    fontSize = 13.sp,
                )
                if (hasKey) {
                    CurrentBackupPasswordField(current, currentWrong) {
                        current = it
                        currentWrong = false
                    }
                }
                NewBackupPasswordFields(pw, { pw = it }, again, { again = it })
                if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(
                enabled = pw.length >= BackupCrypto.MIN_PASSWORD && !EasyGuess.password(pw) && pw == again &&
                    (!hasKey || current.isNotEmpty()) && !working,
                onClick = {
                    afterCurrentChecked(pw) { key ->
                        vm.update { it.copy(backupKey = key) }
                        // The data file on this phone is encrypted too, under the same password, off the main thread.
                        switchEncryptionInBackground(ctx, true)
                        toast(ctx, t("Backup password set"))
                        onDismiss()
                    }
                },
            ) { Text(t("Save")) }
        },
        dismissButton = {
            Row {
                if (hasKey) {
                    TextButton(enabled = current.isNotEmpty() && !working, onClick = {
                        afterCurrentChecked(null) {
                            vm.update { it.copy(backupKey = "") }
                            switchEncryptionInBackground(ctx, false)
                            toast(ctx, t("Backup password removed"))
                            onDismiss()
                        }
                    }) { Text(t("Remove password")) }
                }
                TextButton(onClick = onDismiss) { Text(t("Cancel")) }
            }
        },
    )
}

/** Restoring a backup locked with a backup password: asks for it, and says plainly when it is wrong. */
@Composable
internal fun LockedRestoreDialog(open: () -> java.io.InputStream, onRestored: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var pw by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        properties = SecureDialog,
        onDismissRequest = onDismiss,
        title = { Text(t("Restore backup?")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t("All current data on this phone will be replaced by the backup. Take a backup first if unsure."))
                Text(t("This backup is locked. Type its backup password."), fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    pw,
                    {
                        pw = it
                        wrong = false
                    },
                    label = { Text(t("Backup password")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    isError = wrong,
                    colors = fieldColors(),
                )
                if (wrong) Text(t("Wrong backup password"), color = OutRed, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = pw.isNotEmpty(), onClick = {
                restoreInBackground(ctx, open, pw) { r ->
                    r.onSuccess {
                        toast(ctx, t("Data restored"))
                        onRestored()
                        onDismiss()
                    }.onFailure { e ->
                        if (e is BackupCrypto.WrongPassword) {
                            wrong = true
                        } else {
                            toast(ctx, t("This is not a Stock Book backup file"))
                            onDismiss()
                        }
                    }
                }
            }) { Text(t("Restore")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

@Composable
internal fun PinSetupDialog(onDismiss: () -> Unit) {
    val vm = settingsViewModel()
    val hasPin = vm.settings.pin.isNotEmpty()
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val easy = EasyGuess.pin(pin)
    AlertDialog(
        properties = SecureDialog,
        onDismissRequest = onDismiss,
        title = { Text(t(if (hasPin) "App Lock" else "Set PIN Lock")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    t(
                        if (hasPin) {
                            "Enter a new 4-digit PIN to change it, or remove the lock."
                        } else {
                            "The app will ask for this PIN every time it opens."
                        },
                    ),
                )
                OutlinedTextField(
                    pin,
                    {
                        if (it.length <= 4 && it.all(Char::isDigit)) {
                            pin = it
                        }
                    },
                    label = { Text(t("New PIN")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    isError = easy,
                    supportingText = { if (easy) Text(t("This PIN is too easy to guess. Choose another.")) },
                    colors = fieldColors(),
                )
                OutlinedTextField(
                    confirm,
                    {
                        if (it.length <= 4 && it.all(Char::isDigit)) {
                            confirm = it
                        }
                    },
                    label = { Text(t("Confirm PIN")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = fieldColors(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = pin.length == 4 && pin == confirm && !easy,
                onClick = {
                    vm.update { it.copy(pin = Pins.hash(pin), easyPins = it.easyPins - OWNER_PIN) }
                    onDismiss()
                },
            ) { Text(t("Save PIN")) }
        },
        dismissButton = {
            Row {
                if (hasPin && vm.shop.staff.none { it.usesApp }) {
                    TextButton(onClick = {
                        vm.update {
                            it.copy(pin = "", bioUnlock = false, easyPins = it.easyPins - OWNER_PIN)
                        }
                        onDismiss()
                    }) { Text(t("Remove lock"), color = OutRed) }
                }
                TextButton(onClick = onDismiss) { Text(t("Cancel")) }
            }
        },
    )
}
