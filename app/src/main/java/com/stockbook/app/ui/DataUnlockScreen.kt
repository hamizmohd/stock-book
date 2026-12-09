package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockbook.app.container
import com.stockbook.app.loadShop
import com.stockbook.app.util.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shown when this phone's data is encrypted with a key locked to another phone: the shop came over by Google
 * restore or phone transfer. The backup password opens it once; after that it opens without asking.
 */
@Composable
fun DataUnlockScreen(dir: File) {
    SecureScreen()
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    var giveUp by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Surface2).padding(24.dp), contentAlignment = Alignment.Center) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t("Your shop's data is locked"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                t("It was copied from another phone. Type the backup password to open it on this phone."),
                fontSize = 14.sp,
            )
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
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors(),
            )
            if (wrong) Text(t("Wrong backup password"), color = OutRed, fontSize = 12.sp)
            Button(
                enabled = pw.isNotEmpty() && !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        // Stretching the password takes about a second: not on the screen thread.
                        val storage = withContext(Dispatchers.Default) { app.container.unlockData(dir, pw) }
                        if (storage == null) {
                            busy = false
                            wrong = true
                        } else {
                            app.container.lockedDir = null
                            loadShop(app, storage)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (busy) t("Opening…") else t("Open")) }
            TextButton(onClick = { giveUp = true }) { Text(t("Forgot the password?")) }
        }
    }
    if (giveUp) {
        ConfirmDialog(
            t("Start without this data?"),
            t(
                "The locked data is kept on this phone, not deleted. You can start with an empty shop and restore a Stock Book backup file from Settings.",
            ),
            t("Start empty"),
            onDismiss = { giveUp = false },
        ) {
            app.container.startWithoutLockedData(dir)
        }
    }
}
