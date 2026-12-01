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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.delay

// ======================= Lock screen (owner PIN, staff PIN, fingerprint) =======================

fun biometricAvailable(ctx: android.content.Context): Boolean = BiometricCheck.available(ctx)

/** Whether the phone can read a fingerprint; tests without a fingerprint reader put their own answer here. */
object BiometricCheck {
    @Volatile var available: (android.content.Context) -> Boolean = { ctx ->
        BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }
}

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

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? FragmentActivity
    val app = ctx.container
    val vm = viewModel { LockViewModel(app.shop, app.settings, app.staff, app::logIn) }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    // Too many wrong PINs: count down before the keypad works again.
    var waitSec by remember { mutableIntStateOf(vm.waitSeconds()) }
    LaunchedEffect(vm.lockedUntil) {
        while (true) {
            waitSec = vm.waitSeconds()
            if (waitSec <= 0) break
            delay(1000)
        }
    }
    val bio = vm.fingerprintOn && activity != null && biometricAvailable(ctx)
    fun ownerIn() {
        vm.ownerIn()
        onUnlock()
    }
    fun fingerprint(a: FragmentActivity) = askFingerprint(a, t("Unlock {0}", vm.businessName), t("Owner login")) {
        ownerIn()
    }
    LaunchedEffect(Unit) { if (bio) fingerprint(activity) }
    var forgot by remember { mutableStateOf(false) }
    var newPin by remember { mutableStateOf(false) }

    LightStatusBarIcons()
    // Scrolls on short screens so the keypad and "Forgot PIN?" are never cut off; centred when it fits.
    BoxWithConstraints(Modifier.fillMaxSize().background(Brand).systemBarsPadding()) {
        val screenHeight = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = screenHeight).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Default.Lock, null, tint = Color.White, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(12.dp))
                Text(vm.businessName, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    t(if (!vm.hasStaff || vm.isStaffPhone) "Enter your PIN" else "Owner or staff: enter your PIN"),
                    color = Color.White.copy(alpha = .8f),
                )
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    repeat(4) { i ->
                        Box(
                            Modifier.size(16.dp).background(
                                if (i < pin.length) {
                                    Color.White
                                } else {
                                    Color.White.copy(alpha = .3f)
                                },
                                CircleShape,
                            ),
                        )
                    }
                }
                if (waitSec > 0) {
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

                                            k == "☝" -> activity?.let { fingerprint(it) }

                                            pin.length < 4 -> {
                                                pin += k
                                                if (pin.length == 4) {
                                                    when (vm.check(pin)) {
                                                        Unlock.OWNER, Unlock.STAFF -> onUnlock()

                                                        Unlock.WRONG -> {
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
                                if (k == "☝") {
                                    Icon(
                                        Icons.Default.Fingerprint,
                                        t("Fingerprint"),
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
                if (vm.canResetPin) {
                    TextButton(onClick = { forgot = true }, modifier = Modifier.padding(top = 8.dp)) {
                        Text(t("Forgot PIN?"), color = Color.White)
                    }
                }
            }
        }
    }
    if (forgot) {
        ForgotPinDialog(app.ownerConfirm, onDismiss = { forgot = false }) {
            forgot = false
            newPin = true
        }
    }
    if (newPin) {
        NewPinDialog(onDismiss = { newPin = false }) { p ->
            vm.setNewPin(p)
            onUnlock()
        }
    }
}

/** Forgot PIN, step 1: the backup password proves it is the owner. Wrong passwords count towards the PIN wait. */
@Composable
private fun ForgotPinDialog(confirm: OwnerConfirm, onDismiss: () -> Unit, onOk: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var waitSec by remember { mutableIntStateOf(0) }
    LaunchedEffect(wrong) {
        while (true) {
            waitSec = ((confirm.waitMs() + 999) / 1000).toInt()
            if (waitSec <= 0) break
            delay(1000)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
        title = { Text(t("Forgot PIN?"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t("Type your backup password to set a new PIN."), fontSize = 13.sp)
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
                    enabled = waitSec <= 0,
                    isError = wrong || waitSec > 0,
                    supportingText = {
                        when {
                            waitSec > 0 -> Text(t("Too many wrong tries. Try again in {0} s", waitSec))
                            wrong -> Text(t("Wrong backup password"))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = pw.isNotEmpty() && waitSec <= 0, onClick = {
                if (confirm.checkBackupPassword(pw)) onOk() else wrong = true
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
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
        title = { Text(t("Set a new PIN"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(t("New PIN") to pin, t("Confirm PIN") to again).forEachIndexed { i, (label, v) ->
                    OutlinedTextField(
                        v,
                        { typed -> digits(typed) { if (i == 0) pin = it else again = it } },
                        label = { Text(label) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = pin.length == 4 && pin == again, onClick = { onSave(pin) }) { Text(t("Save PIN")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
