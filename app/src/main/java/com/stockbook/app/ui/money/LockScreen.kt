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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import com.stockbook.app.util.Pins
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ======================= Lock screen (owner PIN, staff PIN, fingerprint) =======================

fun biometricAvailable(ctx: android.content.Context): Boolean = ctx.container.fingerprintReader(ctx)

/** Whether the phone can read a fingerprint; tests without a fingerprint reader put their own answer here. */
fun askFingerprint(activity: FragmentActivity, title: String, subtitle: String, onOk: () -> Unit) {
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
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText(t("Use PIN"))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .build(),
    )
}

/**
 * The PIN asked again after the app was out of sight a while ([com.stockbook.app.data.Session.awayLocked]): over the
 * open screens, so a half-made bill is still there after it. A window of its own, so it also covers any dialog that
 * was open. Back sends the app away rather than past the lock.
 */
@Composable
fun AwayLock(onUnlock: () -> Unit) {
    val activity = LocalContext.current.findActivity()
    Dialog(
        onDismissRequest = { activity?.moveTaskToBack(true) },
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
    ) { LockScreen(onUnlock) }
}

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    SecureScreen()
    val ctx = LocalContext.current
    // Inside AwayLock's window the context wraps the activity.
    val activity = ctx.findActivity() as? FragmentActivity
    val app = ctx.container
    val vm = viewModel { LockViewModel(app.shop, app.settings, app.staff, app::logIn) }
    val entry = remember { PinEntry() }
    val waitSec by rememberPinWait(vm)
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { withContext(Dispatchers.Default) { Pins.warmUp() } }
    val bio = vm.fingerprintOn && activity != null && biometricAvailable(ctx)
    fun fingerprint(a: FragmentActivity) = askFingerprint(a, t("Unlock {0}", vm.businessName), t("Owner login")) {
        vm.ownerIn()
        onUnlock()
    }
    LaunchedEffect(Unit) { if (bio) fingerprint(activity) }
    var forgot by remember { mutableStateOf(false) }

    LightStatusBarIcons()
    // Scrolls on short screens so the keypad and "Forgot PIN?" are never cut off; centred when it fits.
    BoxWithConstraints(Modifier.fillMaxSize().background(HeroBlue).systemBarsPadding()) {
        val screenHeight = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = screenHeight).padding(Space.Xxxl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                LockHeader(vm.businessName, askWho = vm.hasStaff && !vm.isStaffPhone)
                Spacer(Modifier.height(Space.Xl))
                PinDots(entry)
                PinMessage(waitSec, entry, vm)
                Spacer(Modifier.height(Space.Xxl))
                PinKeypad(bio, waitSec, vm) { k ->
                    entry.wrong = false
                    when (k) {
                        "⌫" -> entry.back()
                        "☝" -> activity?.let { fingerprint(it) }
                        else -> entry.type(k)?.let { pin -> entry.check(pin, scope, vm, onUnlock) }
                    }
                }
                if (vm.canResetPin) {
                    TextButton(onClick = { forgot = true }, modifier = Modifier.padding(top = Space.S)) {
                        Text(t("Forgot PIN?"), color = Color.White)
                    }
                }
            }
        }
    }
    if (forgot) {
        ForgotPinFlow(app.ownerConfirm, onDismiss = { forgot = false }) { p ->
            vm.setNewPin(p)
            onUnlock()
        }
    }
}

/** The PIN being typed, and whether the last full PIN was wrong. */
private class PinEntry {
    var pin by mutableStateOf("")
    var wrong by mutableStateOf(false)

    /** Adds digit [k]; the whole PIN once it is the fourth digit, else null. */
    fun type(k: String): String? {
        if (pin.length >= 4) return null
        pin += k
        return pin.takeIf { it.length == 4 }
    }

    fun back() {
        pin = pin.dropLast(1)
    }

    fun reject() {
        wrong = true
        pin = ""
    }

    fun clear() {
        pin = ""
    }

    /** Checks the full [typed] PIN off the screen's thread; [onUnlock] once it opens the app. */
    fun check(typed: String, scope: CoroutineScope, vm: LockViewModel, onUnlock: () -> Unit) {
        scope.launch {
            when (vm.check(typed)) {
                Unlock.OWNER, Unlock.STAFF -> onUnlock()
                Unlock.WRONG -> reject()
                Unlock.NOT_CHECKED -> clear()
            }
        }
    }
}

/** Seconds left before the keypad works again after too many wrong PINs, counting down. */
@Composable
private fun rememberPinWait(vm: LockViewModel): State<Int> {
    val waitSec = remember { mutableIntStateOf(vm.waitSeconds()) }
    LaunchedEffect(vm.lockedUntil) {
        while (true) {
            waitSec.intValue = vm.waitSeconds()
            if (waitSec.intValue <= 0) break
            delay(1000)
        }
    }
    return waitSec
}

/** Lock icon, the shop's name and what to type; [askWho] when owner and staff share this phone. */
@Composable
private fun LockHeader(businessName: String, askWho: Boolean) {
    Icon(Icons.Default.Lock, null, tint = Color.White, modifier = Modifier.size(48.dp))
    Spacer(Modifier.height(Space.M))
    Text(businessName, color = Color.White, style = SbType.H2, fontWeight = FontWeight.Bold)
    Text(
        t(if (askWho) "Owner or staff: enter your PIN" else "Enter your PIN"),
        color = Color.White.copy(alpha = .8f),
    )
}

/** Forgot PIN: the backup password first, then a new PIN, which [onNewPin] gets. */
@Composable
private fun ForgotPinFlow(confirm: OwnerConfirm, onDismiss: () -> Unit, onNewPin: (String) -> Unit) {
    var newPin by remember { mutableStateOf(false) }
    if (newPin) {
        NewPinDialog(onDismiss = onDismiss, onSave = onNewPin)
    } else {
        ForgotPinDialog(confirm, onDismiss = onDismiss) { newPin = true }
    }
}

/** Four dots, filled for each digit typed. */
@Composable
private fun PinDots(entry: PinEntry) {
    val typed = entry.pin.length
    Row(horizontalArrangement = Arrangement.spacedBy(Space.M)) {
        repeat(4) { i ->
            Box(Modifier.size(16.dp).background(Color.White.copy(alpha = if (i < typed) 1f else .3f), CircleShape))
        }
    }
}

/** A spinner while the PIN is checked, the wait after too many wrong PINs, or "Wrong PIN" after one. */
@Composable
private fun PinMessage(waitSec: Int, entry: PinEntry, vm: LockViewModel) {
    val wrong = entry.wrong
    val checking = vm.checking
    if (checking) {
        CircularProgressIndicator(
            color = Color.White,
            strokeWidth = 2.dp,
            modifier = Modifier.padding(top = Space.S).size(20.dp).semantics { contentDescription = t("Opening…") },
        )
    } else if (waitSec > 0) {
        Text(
            t("Too many wrong PINs. Try again in {0} s", waitSec),
            color = OnBrandError,
            modifier = Modifier.padding(top = Space.S),
        )
    } else if (wrong) {
        Text(t("Wrong PIN"), color = OnBrandError, modifier = Modifier.padding(top = Space.S))
    }
}

/**
 * Digits 0-9, backspace and (when [bio]) the fingerprint key; only the fingerprint key works while [waitSec] runs or
 * a PIN is being checked ([busy]).
 */
@Composable
private fun PinKeypad(bio: Boolean, waitSec: Int, vm: LockViewModel, onKey: (String) -> Unit) {
    val busy = vm.checking
    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", if (bio) "☝" else "", "0", "⌫")
    keys.chunked(3).forEach { row ->
        Row {
            row.forEach { k ->
                Box(
                    Modifier.size(78.dp).padding(Space.Xs).clip(CircleShape)
                        .background(if (k.isEmpty()) Color.Transparent else Color.White.copy(alpha = .12f))
                        .clickable(enabled = k.isNotEmpty() && ((waitSec <= 0 && !busy) || k == "☝")) { onKey(k) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (k == "☝") {
                        Icon(
                            Icons.Default.Fingerprint,
                            t("Fingerprint"),
                            tint = Color.White,
                            modifier = Modifier.size(30.dp),
                        )
                    } else {
                        Text(k, color = Color.White, style = SbType.H1)
                    }
                }
            }
        }
    }
}

/** Forgot PIN, step 1: the backup password proves it is the owner. Wrong passwords count towards the PIN wait. */
@Composable
private fun ForgotPinDialog(confirm: OwnerConfirm, onDismiss: () -> Unit, onOk: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var waitSec by remember { mutableIntStateOf(0) }
    LaunchedEffect(wrong) {
        while (true) {
            waitSec = ((confirm.waitMs() + 999) / 1000).toInt()
            if (waitSec <= 0) break
            delay(1000)
        }
    }
    AlertDialog(
        properties = SecureDialog,
        onDismissRequest = onDismiss,
        title = { Text(t("Forgot PIN?"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Text(t("Type your backup password to set a new PIN."), style = SbType.BodySmall)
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
                    enabled = waitSec <= 0 && !checking,
                    isError = wrong || waitSec > 0,
                    supportingText = {
                        when {
                            checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
                            waitSec > 0 -> Text(t("Too many wrong tries. Try again in {0} s", waitSec))
                            wrong -> Text(t("Wrong backup password"))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = pw.isNotEmpty() && waitSec <= 0 && !checking, onClick = {
                checking = true
                scope.launch {
                    if (confirm.checkBackupPassword(pw)) onOk() else wrong = true
                    checking = false
                }
            }) { Text(t("Next")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

/** Forgot PIN, step 2: the new owner PIN, typed twice. */
@Composable
private fun NewPinDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    fun digits(v: String, set: (String) -> Unit) {
        if (v.length <= 4 && v.all(Char::isDigit)) set(v)
    }
    val easy = EasyGuess.pin(pin)
    AlertDialog(
        properties = SecureDialog,
        onDismissRequest = onDismiss,
        title = { Text(t("Set a new PIN"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                listOf(t("New PIN") to pin, t("Confirm PIN") to again).forEachIndexed { i, (label, v) ->
                    OutlinedTextField(
                        v,
                        { typed -> digits(typed) { if (i == 0) pin = it else again = it } },
                        label = { Text(label) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        isError = i == 0 && easy,
                        supportingText = if (i == 0 && easy) {
                            { Text(t("This PIN is too easy to guess. Choose another.")) }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = pin.length == 4 && pin == again && !easy, onClick = { onSave(pin) }) {
                Text(t("Save PIN"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
