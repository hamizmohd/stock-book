package com.stockbook.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Popup
import androidx.core.net.toUri
import com.stockbook.app.container
import com.stockbook.app.util.GenuineApp
import com.stockbook.app.util.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

fun shareText(ctx: Context, text: String, title: String) {
    val i = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "Stock Book")
        putExtra(Intent.EXTRA_TEXT, text)
    }
    ctx.startActivity(Intent.createChooser(i, title))
}

/**
 * Where problem and crash reports go (E7). With an address, "Send report" opens an email to it with the report
 * filled in, and the owner only taps Send; empty, the owner picks the app and the person. Set before release
 * (publish/PUBLISHING.md). Every shop can see it when they send a report.
 */
internal const val SUPPORT_EMAIL = ""

/**
 * Hands a report to the support email when there is one (and the phone has an email app), else to the share list.
 * Nothing is sent until the owner taps Send in the app that opens.
 */
fun sendReport(ctx: Context, text: String, chooserTitle: String, to: String = SUPPORT_EMAIL) {
    if (to.isNotBlank()) {
        val mail = Intent(Intent.ACTION_SENDTO, "mailto:".toUri()).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
            putExtra(Intent.EXTRA_SUBJECT, "Stock Book problem report")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        if (runCatching { ctx.startActivity(mail) }.isSuccess) return
    }
    shareText(ctx, text, chooserTitle)
}

/** Feedback message the shop owner sends over WhatsApp / email (they pick the app and the recipient). */
fun problemReportText(ctx: Context): String {
    val saved = runCatching { CrashLog.file(ctx).takeIf(File::exists)?.readText() }.getOrNull()
        ?: CrashLog.lastFreeze(ctx)?.also { runCatching { CrashLog.file(ctx).writeText(it) } }
    return "Stock Book problem report\n\nWhat happened:\n\nSteps to repeat it:\n\n---\n" +
        CrashLog.deviceInfo(ctx) + "\n\n" +
        (saved?.let(CrashLog::scrub) ?: "No saved crash or freeze trace.")
}

fun sendProblemReport(ctx: Context) {
    sendReport(ctx, problemReportText(ctx), t("Send a problem report"))
}

/**
 * This copy came from the Play Store, so its page there exists and can be rated. A copy installed another way (a
 * shared file, a test build) may have no page yet: rating isn't offered. Android 10 and older only say who installed
 * an app through a call that is being removed, so they aren't offered it either.
 */
fun fromPlayStore(ctx: Context): Boolean = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
    runCatching { ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName == PLAY_STORE }
        .getOrDefault(false)

private const val PLAY_STORE = "com.android.vending"

fun rateApp(ctx: Context) {
    val id = ctx.packageName
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=$id".toUri())) }
        .onFailure {
            runCatching {
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$id".toUri()),
                )
            }
        }
}

/** Shown once after a crash or a freeze: offers to send the saved error report. */
@Composable
fun CrashReportDialog() {
    val ctx = LocalContext.current
    var report by remember { mutableStateOf<String?>(null) }
    // Read off the main thread: this runs while the first screen is being drawn.
    LaunchedEffect(Unit) {
        report = withContext(Dispatchers.IO) {
            CrashLog.file(ctx).takeIf { it.exists() }?.readText() ?: CrashLog.lastFreeze(ctx)
        }
    }
    report?.let { r ->
        AlertDialog(
            onDismissRequest = {
                CrashLog.file(ctx).delete()
                report = null
            },
            title = { Text(t("Sorry, Stock Book closed unexpectedly"), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    t("An error report was saved. Sending it helps fix the problem. It contains no business data."),
                    style = SbType.BodySmall,
                    color = TextMuted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    sendReport(ctx, r, t("Send error report"))
                    CrashLog.file(ctx).delete()
                    report = null
                }) { Text(t("Send report")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    CrashLog.file(ctx).delete()
                    report = null
                }) { Text(t("Not now")) }
            },
        )
    }
}

/**
 * Shown while the app can't write to the phone's storage (usually: storage full). Until saving works again new bills
 * live only in memory, so the owner must know at once. It goes away by itself as soon as a save succeeds.
 */
@Composable
fun SaveErrorDialog() {
    val app = LocalContext.current.container
    val error = app.saveError ?: return
    // Closing hides it only until the next failed save.
    var closedAt by remember { mutableIntStateOf(-1) }
    if (closedAt == app.saveFailures) return
    AlertDialog(
        onDismissRequest = { closedAt = app.saveFailures },
        title = { Text(t("Your data is not being saved"), fontWeight = FontWeight.Bold, color = OutRed) },
        text = {
            Column {
                Text(
                    t(
                        "The phone's storage is full or can't be written. New bills are kept only until the app closes. Free up space on the phone, then tap Try again.",
                    ),
                    style = SbType.BodySmall,
                )
                Text(error, style = SbType.Caption, color = TextMuted)
            }
        },
        confirmButton = { TextButton(onClick = { app.retrySave() }) { Text(t("Try again")) } },
        dismissButton = { TextButton(onClick = { closedAt = app.saveFailures }) { Text(t("Close")) } },
    )
}

/**
 * Shows every refused save or delete (a staff role that may not do it, the last store, …) as a short message,
 * whichever screen asked for it, so a refusal is never silent.
 */
@Composable
fun RefusalNotice() {
    val ctx = LocalContext.current
    val refusal = ctx.container.lastRefusal
    val haptics = rememberHaptics()
    var shown by rememberSaveable { mutableIntStateOf(refusal?.seq ?: 0) }
    LaunchedEffect(refusal?.seq) {
        if (refusal != null && refusal.seq > shown) {
            shown = refusal.seq
            haptics.reject()
            com.stockbook.app.util.toast(ctx, refusal.reason)
        }
    }
}

/** Says so at each start when this isn't the maker's own app ([GenuineApp]); everything keeps working. */
@Composable
fun ChangedCopyNotice() {
    val ctx = LocalContext.current
    var changed by rememberSaveable { mutableStateOf(false) }
    var checked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!checked) {
            changed = !withContext(Dispatchers.Default) { GenuineApp.check(ctx) }
            checked = true
        }
    }
    if (!changed) return
    AlertDialog(
        onDismissRequest = { changed = false },
        title = { Text(t("This is not the original Stock Book"), fontWeight = FontWeight.Bold) },
        text = {
            // A new copy has no shop to move yet: only the advice to install the original.
            val shop = ctx.container.shop
            val advice = if (shop.items.isNotEmpty() || shop.parties.isNotEmpty() || shop.entries.isNotEmpty()) {
                "Someone has changed this app or copied it under another name, so it may not be safe. Your " +
                    "shop's records are still here: make a backup, then install the original Stock Book and " +
                    "restore it."
            } else {
                "Someone has changed this app or copied it under another name, so it may not be safe. Install the " +
                    "original Stock Book instead."
            }
            Text(
                t(advice),
                style = SbType.BodySmall,
                color = TextMuted,
            )
        },
        confirmButton = { TextButton(onClick = { changed = false }) { Text(t("OK")) } },
    )
}

/** Tells the owner once when the data opened from the previous copy or with damaged records left out. */
@Composable
fun LoadNoticeDialog() {
    val app = LocalContext.current.container
    val text = app.loadNotice ?: return
    AlertDialog(
        onDismissRequest = { app.dismissLoadNotice() },
        title = { Text(t("Your data was repaired")) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { app.dismissLoadNotice() }) { Text(t("OK")) } },
    )
}

/** While a PDF, Excel or backup file is being made in the background: a small note at the bottom; taps go through. */
@Composable
fun MakingFileNotice() {
    if (LocalContext.current.container.filesInProgress <= 0) return
    Popup(alignment = Alignment.BottomCenter) {
        Surface(
            shape = Corners.Panel,
            color = NoticeDark,
            shadowElevation = 6.dp,
            modifier = Modifier.padding(bottom = Space.UnderFab),
        ) {
            Row(
                Modifier.padding(horizontal = Space.L, vertical = Space.M),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(Space.M))
                Text(t("Making the file…"), color = Color.White, style = SbType.BodySmall)
            }
        }
    }
}

private val Int.dp get() = Dp(this.toFloat())

/** The installed app's version name, e.g. "3.0". */
fun appVersion(ctx: Context): String =
    runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
