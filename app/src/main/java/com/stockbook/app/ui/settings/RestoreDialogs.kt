package com.stockbook.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.stockbook.app.container
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.dateTimeStr
import com.stockbook.app.util.makeBackupInBackground
import com.stockbook.app.util.t
import com.stockbook.app.util.tn
import com.stockbook.app.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/** The daily backups kept on this phone, and the shop as it was before each recent restore: newest first. */
@Composable
internal fun AutoBackupPicker(onDismiss: () -> Unit, onPick: (File) -> Unit) {
    val ctx = LocalContext.current
    val files = remember { AutoBackup.list(ctx) }
    val key = ctx.container.shop.settings.backupKey
    // What each one holds, read one by one in the background (a big shop's backup takes a moment).
    val held by produceState(emptyMap<File, String>(), files) {
        files.forEach { f -> value = value + (f to withContext(Dispatchers.IO) { heldIn({ f.inputStream() }, key) }) }
    }
    PickerDialog(
        t("Restore automatic backup"),
        files,
        { it.lastModified().dateTimeStr() },
        { f ->
            val what = if (AutoBackup.isBeforeRestore(f)) t("Your shop just before a restore") else null
            listOfNotNull(what, held[f] ?: t("Checking…")).joinToString(" · ")
        },
        onDismiss = onDismiss,
        onPick = onPick,
    )
}

/** "3 items · 12 bills" for a backup, or why it can't be read. Reads all of it: off the main thread. */
private fun heldIn(open: () -> InputStream, key: String): String =
    runCatching { sizeText(AutoBackup.contents(open, key)) }.getOrElse {
        if (it is BackupCrypto.WrongPassword || it is BackupCrypto.NeedsPassword) {
            t("Locked with another password")
        } else {
            t("Can't be read")
        }
    }

private fun sizeText(c: AutoBackup.Contents): String =
    tn(c.items, "{0} item", "{0} items") + " · " + tn(c.bills, "{0} bill", "{0} bills")

/** A backup read through before it is restored: what it holds, or that it needs a password, or isn't one. */
private sealed interface BackupCheck {
    data object Reading : BackupCheck

    data class Ready(val contents: AutoBackup.Contents) : BackupCheck

    /** Locked with a backup password this phone doesn't have. */
    data object Locked : BackupCheck

    data object Bad : BackupCheck
}

/**
 * Before a backup replaces the shop: reads it through (seconds for a big shop), then says what it holds next to what
 * the shop has now, and that the shop as it is will be kept so the restore can be undone. A backup locked with another
 * password asks for it ([LockedRestoreDialog]); this phone's own locked backups open with its key.
 */
@Composable
internal fun RestoreBackupDialog(open: () -> InputStream, onRestored: () -> Unit = {}, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val key = ctx.container.shop.settings.backupKey
    val check by produceState<BackupCheck>(BackupCheck.Reading, open) {
        value = withContext(Dispatchers.IO) {
            runCatching { BackupCheck.Ready(AutoBackup.contents(open, key)) }.getOrElse {
                val locked = it is BackupCrypto.WrongPassword || it is BackupCrypto.NeedsPassword
                if (locked) BackupCheck.Locked else BackupCheck.Bad
            }
        }
    }
    when (val c = check) {
        BackupCheck.Reading -> ReadingBackupDialog(onDismiss)

        BackupCheck.Locked -> LockedRestoreDialog(open, onRestored, onDismiss)

        BackupCheck.Bad -> LaunchedEffect(Unit) {
            toast(ctx, t("This is not a Stock Book backup file"))
            onDismiss()
        }

        is BackupCheck.Ready -> ConfirmRestoreDialog(c.contents, onDismiss) {
            restoreInBackground(ctx, open, null) { r -> afterRestore(ctx, r, onRestored) }
        }
    }
}

@Composable
private fun ReadingBackupDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Restore backup?"), fontWeight = FontWeight.Bold) },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.M), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(t("Checking the backup…"))
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text(t("Cancel")) } },
    )
}

/** What the backup holds against the shop now, and what happens to the shop as it is. */
@Composable
private fun ConfirmRestoreDialog(backup: AutoBackup.Contents, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val app = LocalContext.current.container
    val shop = app.shop
    val hasData = app.backup.hasData
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Restore backup?"), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Text(t("In the backup: {0}", sizeText(backup)), fontWeight = FontWeight.SemiBold)
                if (hasData) {
                    Text(t("Your shop now: {0}", sizeText(AutoBackup.Contents(shop.items.size, shop.entries.size))))
                }
                if (backup.isEmpty) Text(t("This backup is empty."), color = OutRed, fontWeight = FontWeight.SemiBold)
                Text(replacedText(hasData), color = TextMuted)
            }
        },
        confirmButton = {
            TextButton({
                onDismiss()
                onConfirm()
            }) { Text(t("Restore"), color = OutRed, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onDismiss) { Text(t("Cancel")) } },
    )
}

/** What a restore does to the shop on this phone: replaced, but kept first ([hasData]), or nothing there yet. */
internal fun replacedText(hasData: Boolean): String = if (hasData) {
    t("Your shop is replaced by the backup. It is saved first: to go back, use Restore automatic backup.")
} else {
    t("This backup will be put on this phone.")
}

/** Says how a restore went ([kept]: the shop as it was is in "Restore automatic backup"). */
internal fun afterRestore(ctx: android.content.Context, r: Result<Boolean>, onRestored: () -> Unit) {
    r.onSuccess { kept ->
        // Backups never carry the staff phones' secrets: on a new phone they are linked again.
        val st = ctx.container.shop.settings
        val relink = st.linkedDevices.any { it.linked && it.secret.isBlank() } ||
            st.staffLink?.secret?.isBlank() == true
        toast(
            ctx,
            when {
                relink -> t("Data restored. Link the staff phones again (Staff & roles → Staff phones).")
                kept -> t("Data restored. To undo, use Restore automatic backup.")
                else -> t("Data restored")
            },
        )
        onRestored()
    }.onFailure { toast(ctx, restoreProblem(it)) }
}

/** Why a restore didn't happen (the shop is unchanged either way). */
internal fun restoreProblem(e: Throwable): String = when (e) {
    is AutoBackup.NotKept ->
        t("Your shop as it is now couldn't be saved first, so nothing was changed. Is the phone's storage full?")

    is BackupCrypto.WrongPassword -> t("Wrong backup password")

    is AutoBackup.ShopChanged ->
        t("The shop changed while the backup was being read, so nothing was replaced. Try again.")

    is AutoBackup.NotFinished ->
        t("The restore couldn't be finished, so your shop is as it was. Free some storage and try again.")

    else -> t("This copy couldn't be read. Nothing was changed.")
}

/**
 * Once no other backup is running: reads and checks the backup off the main thread (a big shop's backup takes
 * seconds), saves the shop as it is now ([AutoBackup.saveBeforeRestore]), then replaces the shop. [done] gets the outcome (true: the shop
 * as it was was kept); nothing is changed unless the whole backup was read and checked and the shop was kept.
 */
internal fun restoreInBackground(
    ctx: android.content.Context,
    open: () -> InputStream,
    password: String?,
    done: (Result<Boolean>) -> Unit,
) {
    val app = ctx.container
    makeBackupInBackground(ctx, app::restorePoint, { point ->
        runCatching {
            val prepared = AutoBackup.prepareRestore(point.shop, open, password, point.shop.settings.backupKey)
            AutoBackup.keepBeforeRestore(point.shop, ctx, prepared, point.now)
            prepared to point
        }
    }) { r ->
        // Too little free memory says nothing about the backup: say so instead of calling it a bad file.
        val e = r.exceptionOrNull()
        if (e != null && AutoBackup.outOfMemory(e)) {
            toast(ctx, t("This phone doesn't have enough free memory for this backup. Close other apps and try again."))
            return@makeBackupInBackground
        }
        app.appScope.launch {
            val result = runCatching {
                val (prepared, point) = r.getOrThrow()
                app.restorePrepared(prepared, point)
                point.now != null
            }
            done(result)
        }
    }
}
