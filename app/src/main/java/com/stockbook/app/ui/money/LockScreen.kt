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
    var waitSec by remember { mutableIntStateOf(((Pins.waitMs(Db.settingsRepo) + 999) / 1000).toInt()) }
    LaunchedEffect(Db.settings.pinLockUntil) {
        while (true) {
            waitSec = ((Pins.waitMs(Db.settingsRepo) + 999) / 1000).toInt()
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

                                    k == "☝" -> activity?.let { askFingerprint(it) { ownerIn() } }

                                    pin.length < 4 -> {
                                        pin += k
                                        if (pin.length == 4) {
                                            val typed = pin
                                            val staff = Db.staff.firstOrNull { Pins.matches(typed, it.pin) }
                                            when {
                                                Pins.matches(typed, Db.settings.pin) -> {
                                                    Pins.recordSuccess(Db.settingsRepo)
                                                    // An older, weaker hash is replaced now that the PIN is known to be right.
                                                    Pins.strengthened(typed, Db.settings.pin)?.let { h ->
                                                        Db.updateSettings { it.copy(pin = h) }
                                                    }
                                                    ownerIn()
                                                }

                                                staff != null -> {
                                                    Pins.recordSuccess(Db.settingsRepo)
                                                    Pins.strengthened(typed, staff.pin)?.let { h ->
                                                        Db.saveStaff(staff.copy(pin = h))
                                                    }
                                                    Session.user = Db.staff.firstOrNull { it.id == staff.id } ?: staff
                                                    onUnlock()
                                                }

                                                else -> {
                                                    Pins.recordFailure(Db.settingsRepo)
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
