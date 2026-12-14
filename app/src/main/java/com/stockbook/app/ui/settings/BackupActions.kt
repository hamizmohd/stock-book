package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockbook.app.container
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.CapturedBackup
import com.stockbook.app.util.fileStamp
import com.stockbook.app.util.t
import com.stockbook.app.util.tn
import com.stockbook.app.util.toast
import com.stockbook.app.util.makeBackupInBackground as makeInBackground

/**
 * The two ways a copy of the shop leaves this phone: saving a full backup where the owner picks (Google Drive, a pen
 * drive…) and choosing a folder that daily backups also go to. Used by the Settings tab and the reminder on Home.
 */
class BackupActions(val saveNow: () -> Unit, val chooseFolder: () -> Unit)

@Composable
fun rememberBackupActions(): BackupActions {
    val ctx = LocalContext.current
    val vm = settingsViewModel()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val permission = runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        if (permission.isFailure) {
            toast(ctx, t("Backup failed: {0}", permission.exceptionOrNull()?.message ?: ""))
            return@rememberLauncherForActivityResult
        }
        // Debug builds log which app holds the folder, to grow the list of places known to be off the phone (T7).
        val debuggable = ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable) android.util.Log.d("StockBook", "Backup folder in ${uri.authority}")
        vm.update { it.copy(backupFolder = uri.toString(), autoBackup = true) }
        val captured = CapturedBackup.capture(ctx.container.backup, ctx)
        makeInBackground(ctx, { AutoBackup.runNow(captured, ctx) }) { err ->
            toast(ctx, err ?: t("Backup folder set. Backed up now."))
        }
    }
    val saveLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            val captured = CapturedBackup.capture(ctx.container.backup, ctx)
            // Zipping a year of data takes a while: off the main thread. The file is read back and opened like a
            // restore would, so a backup that could never be restored is noticed now. A failure says what went wrong.
            makeInBackground(ctx, {
                runCatching {
                    // Written straight into the file and read back from it as streams: a big shop's backup is
                    // never all in memory.
                    val shop = captured
                    val out = ctx.contentResolver.openOutputStream(uri) ?: error("could not open the file")
                    AutoBackup.fullZip(shop, out)
                    AutoBackup.verify(
                        { ctx.contentResolver.openInputStream(uri) ?: error("could not read the saved copy") },
                        shop.settings.backupKey,
                    )
                }
            }) { r ->
                r.onSuccess { bills ->
                    AutoBackup.markChecked(captured, uri)
                    toast(ctx, tn(bills, "Backup saved and checked: {0} bill", "Backup saved and checked: {0} bills"))
                }.onFailure { toast(ctx, t("Backup failed: {0}", it.message ?: "")) }
            }
        }
    return BackupActions(
        saveNow = { saveLauncher.launch("StockBook_backup_${fileStamp()}.zip") },
        chooseFolder = { folderPicker.launch(null) },
    )
}

/** From the reminder on Home: why a copy off the phone matters, and the ways to make one ([drive] first). */
@Composable
fun KeepShopSafeDialog(backup: BackupActions, gate: OwnerGate, drive: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Keep your shop safe"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    t(
                        "Your bills and stock are kept on this phone. If it is lost or broken they go with it, so keep a copy somewhere else.",
                    ),
                    fontSize = 13.sp,
                )
                Button(onClick = {
                    onDismiss()
                    gate.then(drive)
                }, Modifier.fillMaxWidth()) { Text(t("Back up to Google Drive")) }
                Text(
                    t("A copy goes to your Google Drive by itself, with the photos, ready for a new phone."),
                    fontSize = 12.sp,
                    color = TextMuted,
                )
                OutlinedButton(onClick = {
                    onDismiss()
                    gate.then(backup.chooseFolder)
                }, Modifier.fillMaxWidth()) { Text(t("Choose a backup folder")) }
                OutlinedButton(onClick = {
                    onDismiss()
                    gate.then(backup.saveNow)
                }, Modifier.fillMaxWidth()) { Text(t("Save a full backup now")) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Later")) } },
    )
}
