@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.stockbook.app.container
import com.stockbook.app.data.cloud.CloudBackup
import com.stockbook.app.data.cloud.CloudCopy
import com.stockbook.app.data.cloud.CloudError
import com.stockbook.app.data.cloud.GoogleTokens
import com.stockbook.app.util.dateTimeStr
import com.stockbook.app.util.t
import com.stockbook.app.util.tn

/** Settings → Google Drive backup: see [CloudBackupViewModel]. */
@Composable
fun CloudBackupScreen(nav: NavController) {
    val ctx = LocalContext.current
    val vm = viewModel { CloudBackupViewModel(ctx.container, ctx.applicationContext) }
    val gate = rememberOwnerGate()
    val signIn = rememberGoogleSignIn(vm::connected, vm::notConnected)
    var askPassword by remember { mutableStateOf(false) }
    // "Turn on" asked for a password first: once one is saved, carry straight on to choosing the Google account.
    var signInAfterPassword by remember { mutableStateOf(false) }
    if (askPassword) {
        BackupPasswordDialog {
            askPassword = false
            signInAfterPassword = true
        }
    }
    LaunchedEffect(signInAfterPassword, vm.hasPassword) {
        if (signInAfterPassword && vm.hasPassword) {
            signInAfterPassword = false
            gate.then { signIn(null) }
        }
    }
    CloudDialogs(vm, gate)
    Scaffold(topBar = { BackBar(t("Google Drive backup"), { nav.back() }) }) { pad ->
        LazyColumn(
            Modifier.padding(pad).padding(horizontal = Space.L),
            verticalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            item {
                HowItWorks(
                    "cloud-backup",
                    "A locked copy of your shop goes to your own Google Drive by itself, with the item photos.",
                    "On a new phone, install Stock Book and choose “Get my shop back”: sign in with the same Google account.",
                    modifier = Modifier.padding(top = Space.S),
                )
            }
            if (!vm.on) {
                item {
                    TurnOnCard(vm) {
                        // Copies are locked with the backup password: without one there is nothing to lock them with.
                        // Setting it takes the owner PIN, as in Settings (it can stand in for the PIN).
                        if (!vm.hasPassword) gate.thenWithPin { askPassword = true } else gate.then { signIn(null) }
                    }
                }
            } else {
                item { StatusCard(vm) { signIn(vm.account) } }
                onRows(vm, gate)
            }
        }
    }
}

/**
 * Google's account chooser and consent for the app's Drive folder: [connected] gets a token, or [failed] why not
 * (null: cancelled). With an account, it is asked for that account again (Google shows a screen only if it must).
 */
@Composable
internal fun rememberGoogleSignIn(connected: (String) -> Unit, failed: (String?) -> Unit): (String?) -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val token = if (res.resultCode == Activity.RESULT_OK) {
            runCatching { Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data).accessToken }
                .getOrNull()
        } else {
            null
        }
        if (token != null) connected(token) else failed(null)
    }
    return { account ->
        Identity.getAuthorizationClient(ctx).authorize(GoogleTokens.request(account))
            .addOnSuccessListener { r ->
                val pending = r.pendingIntent
                val token = r.accessToken
                when {
                    r.hasResolution() && pending != null ->
                        launcher.launch(IntentSenderRequest.Builder(pending.intentSender).build())

                    token != null -> connected(token)

                    else -> failed(null)
                }
            }
            .addOnFailureListener { e ->
                failed((e as? ApiException)?.statusCode?.toString() ?: e.javaClass.simpleName)
            }
    }
}

@Composable
private fun TurnOnCard(vm: CloudBackupViewModel, onTurnOn: () -> Unit) {
    InfoCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.CloudOff, null, tint = TextMuted)
            Spacer(Modifier.width(Space.M))
            Text(t("Off"), fontWeight = FontWeight.Bold, style = SbType.Title)
        }
        Text(
            t(
                "Keep a copy in your Google Drive, ready for a new phone. Only Stock Book can see it, and it is locked with your backup password.",
            ),
            style = SbType.BodySmall,
            color = TextMuted,
            modifier = Modifier.padding(vertical = Space.S),
        )
        if (!vm.hasPassword) {
            Text(t("First you'll set a backup password."), style = SbType.BodySmall, color = Marigold)
        }
        Button(onClick = onTurnOn, enabled = !vm.busy, modifier = Modifier.fillMaxWidth().padding(top = Space.S)) {
            if (vm.busy) CircularProgressIndicator(Modifier.width(18.dp), strokeWidth = 2.dp) else Text(t("Turn on"))
        }
    }
}

@Composable
private fun StatusCard(vm: CloudBackupViewModel, signInAgain: () -> Unit) {
    val state = vm.state
    val problem = state?.problem.orEmpty()
    val last = state?.lastCopy ?: 0L
    val seen = maxOf(last, state?.lastSeen ?: 0L)
    val checked = last > 0 && problem.isEmpty() && !isCloudCopyOld(seen)
    InfoCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (checked) Icons.Default.CloudDone else Icons.Default.ErrorOutline,
                null,
                tint = if (checked) InGreen else Marigold,
            )
            Spacer(Modifier.width(Space.M))
            Column(Modifier.weight(1f)) {
                Text(t("On"), fontWeight = FontWeight.Bold, style = SbType.Title)
                Text(vm.account, style = SbType.BodySmall, color = TextMuted)
            }
        }
        Text(
            if (last > 0) t("Last checked upload: {0}", last.dateTimeStr()) else t("No checked upload yet"),
            style = SbType.BodySmall,
            modifier = Modifier.padding(top = Space.S),
        )
        if (isCloudCopyOld(seen)) {
            Text(t("Backup needs updating. Back up now when online."), style = SbType.BodySmall, color = Marigold)
        }
        if (problem.isNotEmpty()) Text(problemText(problem), style = SbType.BodySmall, color = OutRed)
        vm.progress?.let { p ->
            Text(
                progressText(p, restoring = false),
                style = SbType.BodySmall,
                color = TextMuted,
                modifier = Modifier.padding(top = Space.Xs),
            )
            ProgressLine(p)
        }
        Row(Modifier.padding(top = Space.S), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            if (problem == CloudError.Kind.SIGN_IN.name) {
                Button(onClick = signInAgain, enabled = !vm.busy) { Text(t("Sign in again")) }
            }
            OutlinedButton(onClick = { vm.backUpNow() }, enabled = vm.progress == null) { Text(t("Back up now")) }
        }
    }
}

@Composable
private fun ProgressLine(p: CloudBackup.Progress) {
    if (p.total > 0) {
        LinearProgressIndicator(
            progress = { (p.done.toFloat() / p.total).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(top = Space.Xs),
        )
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = Space.Xs))
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.onRows(vm: CloudBackupViewModel, gate: OwnerGate) {
    item {
        SettingRow(
            Icons.Default.History,
            t("Older copies"),
            t("Get back the shop as it was on an earlier day"),
            { gate.thenWithPin { vm.showCopies() } },
        )
    }
    item {
        SettingRow(
            Icons.Default.Key,
            t("Recovery code"),
            // An earlier code (made on another phone) still works until the password changes: one text fits both.
            t("Opens your copies if the backup password is forgotten. Make a new one if it was lost."),
            { gate.then { vm.newCode() } },
        )
    }
    item {
        SettingRow(Icons.Default.CloudOff, t("Turn off"), t("No more copies from this phone"), {
            gate.then { vm.step = CloudBackupViewModel.Step.TurnOff }
        })
    }
}

@Composable
private fun CloudDialogs(vm: CloudBackupViewModel, gate: OwnerGate) {
    when (val s = vm.step) {
        is CloudBackupViewModel.Step.ShowCode -> RecoveryCodeDialog(s.code, first = s.account != null) {
            vm.codeWritten(s)
        }

        is CloudBackupViewModel.Step.Copies -> CopiesDialog(s, {
            vm.step = CloudBackupViewModel.Step.None
        }) { copy ->
            gate.thenWithPin { vm.restore(copy) }
        }

        is CloudBackupViewModel.Step.Password -> CopyPasswordDialog(s, { vm.step = CloudBackupViewModel.Step.None }) {
            vm.restore(s.copy, it)
        }

        is CloudBackupViewModel.Step.Restoring -> RestoringDialog(s.progress)

        CloudBackupViewModel.Step.TurnOff -> TurnOffDialog({ vm.step = CloudBackupViewModel.Step.None }) { delete ->
            if (delete) vm.step = CloudBackupViewModel.Step.DeleteCopies else vm.turnOff(false)
        }

        CloudBackupViewModel.Step.DeleteCopies -> ConfirmDialog(
            t("Delete all Drive backups?"),
            t("Deletes backups for every business in this Google account. This cannot be undone."),
            t("Delete"),
            onDismiss = { vm.step = CloudBackupViewModel.Step.None },
            onConfirm = { vm.turnOff(true) },
        )

        CloudBackupViewModel.Step.None -> Unit
    }
}

/** The recovery code, shown once: written down or shared to the owner's own chat. */
@Composable
private fun RecoveryCodeDialog(code: String, first: Boolean, onDone: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        properties = SecureDialog,
        onDismissRequest = {},
        title = { Text(t("Your recovery code"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Text(
                    t(
                        "If the backup password is ever forgotten, this code gets your shop back. Write it down and keep it safe: it is shown only now.",
                    ),
                    style = SbType.BodySmall,
                )
                SelectionContainer {
                    Text(
                        code,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        style = SbType.H2,
                        color = Brand,
                    )
                }
                if (!first) {
                    Text(
                        t("The old code stops working after the next copy."),
                        style = SbType.Caption,
                        color = TextMuted,
                    )
                }
                TextButton(onClick = {
                    shareText(ctx, t("Stock Book recovery code: {0}", code), t("Share to myself"))
                }) {
                    Text(t("Share to myself"))
                }
            }
        },
        confirmButton = { Button(onClick = onDone) { Text(t("I wrote it down")) } },
    )
}

@Composable
private fun CopiesDialog(s: CloudBackupViewModel.Step.Copies, onDismiss: () -> Unit, onPick: (CloudCopy) -> Unit) {
    val list = s.list
    var picked by remember { mutableStateOf<CloudCopy?>(null) }
    val hasData = LocalContext.current.container.backup.hasData
    picked?.let { c ->
        ConfirmDialog(
            t("Restore the copy of {0}?", c.at.dateTimeStr()),
            replacedText(hasData),
            t("Restore"),
            onDismiss = { picked = null },
        ) { onPick(c) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Older copies"), fontWeight = FontWeight.Bold) },
        text = {
            when {
                list == null -> CircularProgressIndicator()

                list.isEmpty() -> Text(t("No copies in Google Drive yet."))

                else -> LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(list, key = { it.file.id }) { c ->
                        Column(Modifier.fillMaxWidth().clickable { picked = c }.padding(vertical = Space.S)) {
                            Text(c.at.dateTimeStr(), fontWeight = FontWeight.SemiBold)
                            val bills = tn(c.bills, "{0} bill", "{0} bills")
                            Text(
                                if (c.biz == s.biz) bills else t("Another business") + " · " + bills,
                                style = SbType.BodySmall,
                                color = if (c.biz == s.biz) TextMuted else Marigold,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t("Close")) } },
    )
}

@Composable
private fun CopyPasswordDialog(s: CloudBackupViewModel.Step.Password, onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        properties = SecureDialog,
        onDismissRequest = onDismiss,
        title = { Text(t("Backup password"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Text(
                    t("This copy was made with another backup password. Type that password."),
                    style = SbType.BodySmall,
                )
                OutlinedTextField(
                    password,
                    { password = it },
                    label = { Text(t("Backup password")) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors(),
                )
                if (s.wrong) Text(t("Wrong backup password"), color = OutRed, style = SbType.BodySmall)
            }
        },
        confirmButton = { Button(onClick = { onOpen(password) }, enabled = password.isNotEmpty()) { Text(t("Open")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}

@Composable
private fun RestoringDialog(p: CloudBackup.Progress?) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(t("Getting the copy back"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Text(
                    p?.let {
                        progressText(it, restoring = true)
                    } ?: t("Downloading the copy…"),
                    style = SbType.BodySmall,
                )
                ProgressLine(p ?: CloudBackup.Progress(CloudBackup.Stage.DATA))
            }
        },
        confirmButton = {},
    )
}

@Composable
private fun TurnOffDialog(onDismiss: () -> Unit, onTurnOff: (deleteCopies: Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Turn off Google Drive backup?"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Text(t("No more copies from this phone"), style = SbType.BodySmall)
                Button(onClick = { onTurnOff(false) }, Modifier.fillMaxWidth()) { Text(t("Turn off, keep the copies")) }
                OutlinedButton(onClick = { onTurnOff(true) }, Modifier.fillMaxWidth()) {
                    Text(t("Turn off and delete the copies"), color = OutRed)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
