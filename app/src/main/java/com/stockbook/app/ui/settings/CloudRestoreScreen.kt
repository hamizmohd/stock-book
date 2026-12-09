@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.cloud.CloudCopy
import com.stockbook.app.data.cloud.RecoveryCode
import com.stockbook.app.util.Businesses
import com.stockbook.app.util.dateTimeStr
import com.stockbook.app.util.t
import com.stockbook.app.util.tn

@Composable
fun CloudRestoreScreen(nav: NavController) {
    SecureScreen()
    val ctx = LocalContext.current
    val vm = viewModel { CloudRestoreViewModel(ctx.container, ctx.applicationContext) }
    val signIn = rememberGoogleSignIn(vm::connected, vm::notConnected)
    Scaffold(topBar = { BackBar(t("Get my shop back"), { nav.back() }) }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            vm.error?.let { Text(it, color = OutRed, fontSize = 14.sp) }
            when (val p = vm.phase) {
                CloudRestoreViewModel.Phase.SignIn -> SignInStep { signIn(null) }

                CloudRestoreViewModel.Phase.Looking -> Busy(t("Looking in your Google Drive…"))

                is CloudRestoreViewModel.Phase.Nothing -> NothingFound(p.account, vm::again)

                is CloudRestoreViewModel.Phase.Found -> FoundStep(p) { copy, secret, recovery ->
                    vm.restore(p, copy, secret, recovery)
                }

                is CloudRestoreViewModel.Phase.Restoring ->
                    Busy(p.progress?.let { progressText(it, restoring = true) } ?: t("Downloading the copy…"))

                is CloudRestoreViewModel.Phase.Done -> DoneStep(p) {
                    nav.navigate("home") { popUpTo(Routes.SETUP) { inclusive = true } }
                }
            }
        }
    }
}

@Composable
private fun SignInStep(signIn: () -> Unit) {
    Text(t("Sign in with the Google account your old phone backed up to."), fontSize = 15.sp)
    Text(
        t(
            "Stock Book looks only in its own folder in that Google Drive. You'll need the backup password (or the recovery code).",
        ),
        fontSize = 13.sp,
        color = TextMuted,
    )
    Button(onClick = signIn, modifier = Modifier.fillMaxWidth()) { Text(t("Choose Google account")) }
}

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator()
        Text(text)
    }
}

@Composable
private fun NothingFound(account: String, again: () -> Unit) {
    Text(t("No Stock Book copies in the Google Drive of {0}.", account), fontWeight = FontWeight.SemiBold)
    Text(
        t("Try the Google account the old phone used (Settings → Google Drive backup showed it), or start a new shop."),
        fontSize = 13.sp,
        color = TextMuted,
    )
    Button(onClick = again, modifier = Modifier.fillMaxWidth()) { Text(t("Try another Google account")) }
}

@Composable
private fun ColumnScope.FoundStep(p: CloudRestoreViewModel.Phase.Found, restore: (CloudCopy, String, Boolean) -> Unit) {
    var chosen by remember(p) { mutableStateOf(p.copies.first()) }
    var secret by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf(false) }
    Text(t("Found in {0}:", p.account), fontSize = 13.sp, color = TextMuted)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f, fill = false)) {
        items(p.copies, key = { it.file.id }) { c ->
            Row(
                Modifier.fillMaxWidth().clickable { chosen = c }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = c == chosen, onClick = { chosen = c })
                Column {
                    Text(
                        if (c.biz == Businesses.MAIN) t("Your shop") else t("Another business"),
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        t("Copy of {0}", c.at.dateTimeStr()) + " · " + tn(c.bills, "{0} bill", "{0} bills"),
                        fontSize = 13.sp,
                        color = TextMuted,
                    )
                }
            }
        }
    }
    OutlinedTextField(
        secret,
        { secret = it },
        label = { Text(if (recovery) t("Recovery code") else t("Backup password")) },
        singleLine = true,
        visualTransformation = if (recovery) VisualTransformation.None else PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
        colors = fieldColors(),
    )
    TextButton(onClick = {
        recovery = !recovery
        secret = ""
    }) { Text(if (recovery) t("Use the backup password") else t("Forgot the password? Use the recovery code")) }
    val ready = if (recovery) RecoveryCode.looksValid(secret) else secret.isNotEmpty()
    Button(onClick = { restore(chosen, secret, recovery) }, enabled = ready, modifier = Modifier.fillMaxWidth()) {
        Text(t("Get my shop back"))
    }
}

@Composable
private fun DoneStep(p: CloudRestoreViewModel.Phase.Done, open: () -> Unit) {
    Text(t("Your shop is back"), fontWeight = FontWeight.Bold, fontSize = 20.sp, color = InGreen)
    Text(t("Copy of {0}", p.copy.at.dateTimeStr()))
    Text(t("Google Drive backup goes on from this phone."), fontSize = 13.sp, color = TextMuted)
    if (p.missingPhotos > 0) {
        val missing = tn(p.missingPhotos, "{0} photo was missing", "{0} photos were missing")
        Text(missing, fontSize = 13.sp, color = Marigold)
    }
    if (p.others > 0) {
        Text(
            tn(
                p.others,
                "{0} more business is in Google Drive: add a business in Settings → Businesses, open it, then get it back from Google Drive backup → Older copies.",
                "{0} more businesses are in Google Drive: add a business in Settings → Businesses, open it, then get it back from Google Drive backup → Older copies.",
            ),
            fontSize = 13.sp,
        )
    }
    Button(onClick = open, modifier = Modifier.fillMaxWidth()) { Text(t("Open my shop")) }
}
