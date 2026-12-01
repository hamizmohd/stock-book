package com.stockbook.app.ui

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.core.net.toUri
import com.stockbook.app.container
import com.stockbook.app.util.t
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date

/**
 * Saves the error when the app crashes, so the shop owner can send it to you on the next start; on Android 11 and
 * later, a freeze ("app not responding") since the last start is offered the same way. Nothing is sent unless the
 * owner chooses to, and a report says where in the code it happened, never the error's message (which could hold an
 * item, a party or an amount). Play Console's vitals count crashes and freezes of Play installs on their own.
 */
object CrashLog {
    private var installed = false
    fun file(ctx: Context) = File(ctx.filesDir, "last_crash.txt")

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                file(app).writeText(deviceInfo(app) + "\nTime: " + Date() + "\n\n" + scrub(sw.toString()).take(20_000))
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /**
     * The report without the errors' messages: "IllegalStateException: Rice Bag has no unit" becomes
     * "IllegalStateException: (message left out)". The class names and the lines in the code stay.
     */
    fun scrub(trace: String): String = trace.lines().joinToString("\n") { line ->
        val m = errorLine.find(line)
        if (m == null || m.groupValues[3].isEmpty()) line else "${m.groupValues[1]}${m.groupValues[2]}: $LEFT_OUT"
    }

    private const val LEFT_OUT = "(message left out)"

    private val errorLine =
        Regex("""^(\s*(?:Caused by: |Suppressed: )?)([\w.$]+(?:Exception|Error|Throwable)[\w$]*)(: .*)?$""")

    /**
     * Android 11 and later: the latest freeze ("app not responding") since the last one offered, as a report like a
     * crash's (the main thread's place in the code, messages left out), or null. Each freeze is offered once.
     */
    fun lastFreeze(ctx: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val prefs = ctx.getSharedPreferences("crash_log", Context.MODE_PRIVATE)
        val seen = prefs.getLong("freeze_seen", 0L)
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return null
        val freeze = runCatching { am.getHistoricalProcessExitReasons(null, 0, 5) }.getOrNull()
            ?.firstOrNull { it.reason == ApplicationExitInfo.REASON_ANR && it.timestamp > seen } ?: return null
        prefs.edit().putLong("freeze_seen", freeze.timestamp).apply()
        val trace = runCatching {
            freeze.traceInputStream?.bufferedReader()?.use { it.readText() }
        }.getOrNull().orEmpty()
        // The thread dump holds every thread; the main thread is the one that froze.
        val main = Regex("""(?s)"main".*?(?=\n\n|$)""").find(trace)?.value ?: trace
        return deviceInfo(ctx) + "\nStopped responding: " + Date(freeze.timestamp) + "\n\n" + scrub(main).take(20_000)
    }

    fun deviceInfo(ctx: Context): String {
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        return "Stock Book $v · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK " +
            "${Build.VERSION.SDK_INT})"
    }
}

fun shareText(ctx: Context, text: String, title: String) {
    val i = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "Stock Book")
        putExtra(Intent.EXTRA_TEXT, text)
    }
    ctx.startActivity(Intent.createChooser(i, title))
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
    shareText(ctx, problemReportText(ctx), t("Send a problem report"))
}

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
    var report by remember { mutableStateOf(CrashLog.file(ctx).takeIf { it.exists() }?.readText()) }
    LaunchedEffect(Unit) {
        if (report == null) {
            report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                CrashLog.lastFreeze(ctx)
            }
        }
    }
    report?.let { r ->
        AlertDialog(
            onDismissRequest = {
                CrashLog.file(ctx).delete()
                report = null
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(20.dp),
            title = { Text(t("Sorry, Stock Book closed unexpectedly"), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    t("An error report was saved. Sending it helps fix the problem. It contains no business data."),
                    fontSize = 14.sp,
                    color = TextMuted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    shareText(ctx, r, t("Send error report"))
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
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp),
        title = { Text(t("Your data is not being saved"), fontWeight = FontWeight.Bold, color = OutRed) },
        text = {
            Column {
                Text(
                    t(
                        "The phone's storage is full or can't be written. New bills are kept only until the app closes. Free up space on the phone, then tap Try again.",
                    ),
                    fontSize = 14.sp,
                )
                Text(error, fontSize = 12.sp, color = TextMuted)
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
    var shown by rememberSaveable { mutableIntStateOf(refusal?.seq ?: 0) }
    LaunchedEffect(refusal?.seq) {
        if (refusal != null && refusal.seq > shown) {
            shown = refusal.seq
            com.stockbook.app.util.toast(ctx, refusal.reason)
        }
    }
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
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF263238),
            shadowElevation = 6.dp,
            modifier = Modifier.padding(bottom = 96.dp),
        ) {
            Row(
                Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(t("Making the file…"), color = Color.White, fontSize = 14.sp)
            }
        }
    }
}

private val Int.dp get() = Dp(this.toFloat())

/** The installed app's version name, e.g. "3.0". */
fun appVersion(ctx: Context): String =
    runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
