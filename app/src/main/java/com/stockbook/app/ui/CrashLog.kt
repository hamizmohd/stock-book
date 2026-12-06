package com.stockbook.app.ui

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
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
