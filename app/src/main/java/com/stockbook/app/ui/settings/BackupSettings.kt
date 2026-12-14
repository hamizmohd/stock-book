package com.stockbook.app.ui

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.stockbook.app.container
import com.stockbook.app.data.Settings
import com.stockbook.app.util.*
import java.io.File

/** Google backup, daily backups, backup folder and password, sharing and restoring. */
internal fun LazyListScope.backupSection(vm: SettingsViewModel, ctx: Context, a: SettingsActions) {
    val s = vm.settings
    item {
        HorizontalDivider()
        SectionTitle(t("Data backup"))
    }
    item { DriveBackupRow(a.backup.drive) }
    backupFileItems(s, a)
    item {
        var expanded by rememberSaveable { mutableStateOf(false) }
        val query = LocalSettingsSearch.current
        val searching = query.isNotBlank()
        val parentMatches = searching &&
            (
                t("More backup options").contains(query, true) ||
                    t("Local recovery, sharing and Android backup").contains(query, true)
                )
        SettingRow(
            Icons.Default.Tune,
            t("More backup options"),
            t("Local recovery, sharing and Android backup"),
            { expanded = !expanded },
        ) {
            if (!searching) Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
        }
        // Search still finds every tool, including a collapsed one. Failed local copies remain visible too.
        val failed = s.phoneBackupFailedAt > 0 || s.backupProblemAt > 0
        if (expanded || searching || failed) {
            CompositionLocalProvider(LocalSettingsSearch provides if (parentMatches) "" else query) {
                LocalBackupOptions(vm, ctx, a)
            }
        }
    }
}

/** These copies help with mistakes on this phone; they do not replace a copy away from it. */
@Composable
private fun LocalBackupOptions(vm: SettingsViewModel, ctx: Context, a: SettingsActions) {
    val s = vm.settings
    if (LocalSettingsSearch.current.isBlank()) {
        Text(
            t("Copies on this phone are lost with it. Keep a checked backup elsewhere."),
            color = TextMuted,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
    }
    SettingRow(
        Icons.Default.PhoneAndroid,
        t("Automatic daily backup"),
        when {
            s.phoneBackupFailedAt > 0 ->
                t("Failed {0}: is the phone's storage full?", s.phoneBackupFailedAt.dateTimeStr())

            s.lastAutoBackup > 0 -> t("Last: {0}", s.lastAutoBackup.dateTimeStr())

            else -> t("Runs once a day when you open the app")
        } + " · " + t("Shop data only; photos are not included.") +
            if (s.backupFolder.isNotBlank()) " · " + t("also to your folder") else "",
        { vm.update { it.copy(autoBackup = !it.autoBackup) } },
    ) {
        Switch(s.autoBackup, { v -> vm.update { it.copy(autoBackup = v) } })
    }
    SettingRow(
        Icons.Default.Folder,
        t("Choose backup folder"),
        if (s.backupFolder.isBlank()) {
            t("Pick e.g. Download/StockBook so backups survive uninstall")
        } else {
            folderSummary(s.backupFolder.toUri())
        } + if (s.backupProblemAt > 0) {
            " · " + t("Daily backup to your folder failed")
        } else {
            ""
        },
        a.backup.chooseFolder,
    )
    SettingRow(
        Icons.Default.History,
        t("Restore automatic backup"),
        t("Last 7 daily backups on this phone"),
        a.backup.auto,
    )
    ShareBackupRow(ctx, a)
    SettingRow(
        Icons.Default.PhoneAndroid,
        t("Android's phone backup"),
        t(
            "Android controls this backup; Stock Book cannot confirm it. Photos are not included.",
        ),
        { openPhoneBackup(ctx) },
    )
}

/** Android's own backup page (Google's on most phones), or the phone's settings with a hint if it has none known. */
private fun openPhoneBackup(ctx: Context) {
    // The phone's settings app's backup page, then Google's: both open the same page on the Vivo test phone.
    val pages = listOf("com.android.settings.BACKUP_SETTINGS", "com.google.android.gms.backup.ACTION_BACKUP_SETTINGS")
    if (pages.any { runCatching { ctx.startActivity(android.content.Intent(it)) }.isSuccess }) return
    runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS)) }
    toast(ctx, t("Search for Backup in the phone's settings"))
}

/** Settings' first backup row: Google Drive backup, on or off, and how the last copy went. */
@Composable
private fun DriveBackupRow(open: () -> Unit) {
    val cloud = LocalContext.current.container.cloud
    val problem = cloud.state?.problem.orEmpty()
    val last = cloud.state?.lastCopy ?: 0L
    val seen = maxOf(last, cloud.state?.lastSeen ?: 0L)
    val progress = cloud.progress
    val sub = when {
        progress != null -> progressText(progress, restoring = false)

        cloud.account.isBlank() -> t("Off: keep a copy in your Google Drive, ready for a new phone")

        problem.isNotEmpty() -> problemText(problem)

        last > 0 -> t("Last checked upload: {0}", last.dateTimeStr()) +
            if (isCloudCopyOld(seen)) " · " + t("Backup needs updating. Back up now when online.") else ""

        else -> t("No checked upload yet")
    }
    SettingRow(Icons.Default.Cloud, t("Google Drive backup"), sub, open)
}

internal fun isCloudCopyOld(last: Long, now: Long = System.currentTimeMillis()): Boolean =
    last > 0 && (now < last || now - last > 24 * 60 * 60 * 1000L)

/** Backing up now, sharing a backup, the backup password and restoring from a file. */
private fun LazyListScope.backupFileItems(s: Settings, a: SettingsActions) {
    item {
        SettingRow(
            Icons.Default.Backup,
            t("Save a backup file now"),
            t("Full backup with photos, to Drive or any folder you choose in the save screen"),
            a.backup.saveNow,
        )
    }
    item {
        SettingRow(
            Icons.Default.Restore,
            t("Restore from backup"),
            t("From Google Drive, Downloads or WhatsApp (.zip or .json)"),
            a.backup.restore,
        )
    }
    item {
        SettingRow(
            Icons.Default.Lock,
            t("Backup password"),
            if (s.backupKey.isNotBlank()) {
                t("On: a backup can be restored only with the password")
            } else {
                t("Off: anyone with a backup file can read it")
            },
            a.backup.password,
        )
    }
}

@Composable
private fun ShareBackupRow(ctx: Context, a: SettingsActions) {
    SettingRow(
        Icons.Default.Share,
        t("Share backup"),
        t("Send the full backup to WhatsApp, Gmail, Drive…"),
        {
            a.gate.thenWithPin {
                val captured = com.stockbook.app.util.CapturedBackup.capture(ctx.container.backup, ctx)
                com.stockbook.app.util.makeBackupInBackground(ctx, {
                    File(BackupLeftovers.newShareFolder(ctx), "StockBook_backup_${fileStamp()}.zip").apply {
                        AutoBackup.fullZip(captured, outputStream())
                        AutoBackup.verify({ inputStream() }, captured.settings.backupKey)
                    }
                }) { file -> shareFile(ctx, file, "application/zip", t("Share backup")) }
            }
        },
    )
}

/**
 * The provider's location is only a hint: writing through a cloud provider does not confirm an upload.
 */
private fun folderSummary(uri: android.net.Uri): String {
    val name = uri.lastPathSegment ?: t("Folder chosen")
    return name + " · " + t(
        when (AutoBackup.placeOf(uri)) {
            AutoBackup.Place.OFF_PHONE -> "Saved to provider; cloud upload is not confirmed"
            AutoBackup.Place.ON_PHONE -> "On this phone: lost if the phone is lost"
            AutoBackup.Place.UNKNOWN -> "We can't tell whether this folder is off the phone"
        },
    )
}
