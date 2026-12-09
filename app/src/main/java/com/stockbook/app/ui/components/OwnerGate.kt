package com.stockbook.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.stockbook.app.container
import com.stockbook.app.data.OwnerConfirm
import com.stockbook.app.util.t
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Puts "Confirm it's you" in front of an action: `gate.then { … }` runs it straight away when no confirmation is
 * needed ([OwnerConfirm.needed]), otherwise after the owner types their PIN (or uses their fingerprint).
 */
class OwnerGate internal constructor(private val confirm: OwnerConfirm, private val pending: MutableState<Pending?>) {
    /** An action waiting for the owner; [pinOnly] when only the PIN will do. */
    internal class Pending(val action: () -> Unit, val pinOnly: Boolean)

    fun then(action: () -> Unit) {
        if (confirm.needed) pending.value = Pending(action, pinOnly = false) else action()
    }

    /**
     * The most sensitive actions (T8): restoring or sharing a backup, linking a staff phone, changing or removing the
     * App Lock. The owner PIN is asked every time, never a fingerprint: any fingerprint saved on the phone (a staff
     * member's too) would pass.
     */
    fun thenWithPin(action: () -> Unit) {
        if (confirm.hasPin) pending.value = Pending(action, pinOnly = true) else action()
    }
}

/** An [OwnerGate] for this screen; it shows the PIN box itself when an action waits for it. */
@Composable
fun rememberOwnerGate(): OwnerGate {
    val confirm = LocalContext.current.container.ownerConfirm
    val pending = remember { mutableStateOf<OwnerGate.Pending?>(null) }
    pending.value?.let { p ->
        ConfirmOwnerDialog(confirm, pinOnly = p.pinOnly, onDismiss = { pending.value = null }) {
            pending.value = null
            p.action()
        }
    }
    return remember(confirm) { OwnerGate(confirm, pending) }
}

/** Asks for the owner PIN (or fingerprint, when it is turned on); wrong PINs count towards the lock screen's wait. */
@Composable
fun ConfirmOwnerDialog(
    confirm: OwnerConfirm,
    pinOnly: Boolean = false,
    onDismiss: () -> Unit,
    onConfirmed: () -> Unit,
) {
    val ctx = LocalContext.current
    val activity = ctx as? FragmentActivity
    val settings = ctx.container.settings.current
    var pin by remember { mutableStateOf("") }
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
    val bio = !pinOnly && fingerprintOffered(settings.bioUnlock, activity, ctx)
    AlertDialog(
        properties = SecureDialog,
        onDismissRequest = onDismiss,
        title = { Text(t("Confirm it's you"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t("Enter your owner PIN to continue."), fontSize = 13.sp)
                OutlinedTextField(
                    pin,
                    { typed ->
                        if (typed.length <= 4 && typed.all(Char::isDigit)) {
                            pin = typed
                            wrong = false
                            if (typed.length == 4) {
                                checking = true
                                scope.launch {
                                    if (confirm.checkPin(typed)) {
                                        onConfirmed()
                                    } else {
                                        wrong = true
                                        pin = ""
                                    }
                                    checking = false
                                }
                            }
                        }
                    },
                    label = { Text(t("Owner PIN")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    enabled = waitSec <= 0 && !checking,
                    isError = wrong || waitSec > 0,
                    supportingText = { PinFieldMessage(checking, waitSec, wrong) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors(),
                )
                if (bio && activity != null) {
                    TextButton(onClick = {
                        askFingerprint(activity, t("Confirm it's you"), t("Owner")) {
                            confirm.confirmed()
                            onConfirmed()
                        }
                    }) {
                        Icon(Icons.Default.Fingerprint, null)
                        Spacer(Modifier.width(6.dp))
                        Text(t("Use fingerprint"))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

/** Fingerprint unlock is on and the phone can read one. */
private fun fingerprintOffered(on: Boolean, activity: FragmentActivity?, ctx: android.content.Context) =
    on && activity != null && biometricAvailable(ctx)

/** Under the owner PIN: a progress bar while it is checked, the wait after wrong PINs, or "Wrong PIN". */
@Composable
private fun PinFieldMessage(checking: Boolean, waitSec: Int, wrong: Boolean) {
    when {
        checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
        waitSec > 0 -> Text(t("Too many wrong PINs. Try again in {0} s", waitSec))
        wrong -> Text(t("Wrong PIN"))
    }
}
