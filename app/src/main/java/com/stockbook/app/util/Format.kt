package com.stockbook.app.util

import java.text.SimpleDateFormat
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

fun Double.q(): String {
    if (isNaN() || isInfinite()) return "0"
    val r = Math.round(this * 1000.0) / 1000.0
    return if (r == Math.floor(r)) {
        String.format(Locale.US, "%.0f", r)
    } else {
        String.format(Locale.US, "%.3f", r).trimEnd('0').trimEnd('.')
    }
}

/**
 * Amount with 2 decimals. Rupees use Indian grouping (1,23,45,678.90 – lakh / crore);
 * other currencies use 12,345,678.90.
 */
fun inr(v: Double): String {
    val sign = if (v < -0.004) "-" else ""
    if (Display.settings().currency.trim() !in
        setOf("₹", "Rs", "Rs.", "INR", "")
    ) {
        return sign + String.format(Locale.US, "%,.2f", abs(v))
    }
    val s = String.format(Locale.US, "%.2f", abs(v))
    val whole = s.substringBefore('.')
    val dec = s.substringAfter('.')
    val grouped = if (whole.length <= 3) {
        whole
    } else {
        whole.dropLast(3).reversed().chunked(2).joinToString(",").reversed() + "," + whole.takeLast(3)
    }
    return "$sign$grouped.$dec"
}

fun money(v: Double): String = (if (v < -0.004) "-" else "") + Display.settings().currency + inr(abs(v))
fun moneyAbs(v: Double): String = money(abs(v))

// Dates follow the app's language (month names in Hindi, Tamil…), with 0-9 digits like the rest of the numbers;
// bills and other files made inside inEnglish() get English dates. One formatter per language is kept (lists format
// thousands of dates); java.time formatters are safe to share between threads.
private val formatters = java.util.concurrent.ConcurrentHashMap<String, Pair<DateTimeFormatter, DateTimeFormatter>>()
private val fileFmt = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US)

private fun formats(): Pair<DateTimeFormatter, DateTimeFormatter> = formatters.getOrPut(shownLanguage()) {
    val locale = Locale.Builder().setLanguage(shownLanguage()).setRegion("IN")
        .setUnicodeLocaleKeyword("nu", "latn").build()
    DateTimeFormatter.ofPattern("dd MMM yyyy", locale) to DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", locale)
}

private fun Long.local() = java.time.Instant.ofEpochMilli(this).atZone(java.time.ZoneId.systemDefault())

fun Long.dateStr(): String = formats().first.format(local())
fun Long.dateTimeStr(): String = formats().second.format(local())
fun fileStamp(): String = fileFmt.format(Date())

/**
 * Reads a typed number: "1,00,000" → 100000. Anything that isn't a plain finite number ("abc", "NaN", "Infinity",
 * "1e400") counts as 0 so it can never poison totals; values are kept within ±1 lakh crore.
 */
fun num(s: String): Double {
    // Regional keyboards type their own digits (९९, ૯૯, ௯௯…): read them as 0-9.
    val t = s.trim().replace(",", "").replace(" ", "").map {
        if (it.isDigit()) '0' + Character.digit(it, 10) else it
    }.joinToString("")
    // Letters other than an exponent's e ("1e5") mean it isn't a number.
    if (t.isEmpty() || t.any { it.isLetter() && it !in "eE" }) return 0.0
    val v = t.toDoubleOrNull() ?: return 0.0
    return if (v.isFinite()) v.coerceIn(-1e12, 1e12) else 0.0
}
fun Double.field(): String = if (this == 0.0) "" else q()

fun startOfDay(t: Long): Long = Calendar.getInstance().apply {
    timeInMillis = t
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

fun endOfDay(t: Long): Long = startOfDay(t) + 24L * 3600 * 1000 - 1

enum class Period(val en: String) {
    TODAY("Today"),
    YESTERDAY("Yesterday"),
    WEEK("This Week"),
    MONTH("This Month"),
    LAST_MONTH("Last Month"),
    YEAR("This Year"),
    ALL("All Time"),
    CUSTOM("Custom"),
    ;

    val label: String get() = t(en)

    fun range(customFrom: Long = 0, customTo: Long = 0): LongRange {
        val now = System.currentTimeMillis()
        val c = Calendar.getInstance().apply { timeInMillis = startOfDay(now) }
        return when (this) {
            TODAY -> startOfDay(now)..endOfDay(now)

            YESTERDAY -> {
                c.add(Calendar.DAY_OF_MONTH, -1)
                c.timeInMillis..endOfDay(c.timeInMillis)
            }

            WEEK -> {
                c.set(Calendar.DAY_OF_WEEK, c.firstDayOfWeek)
                c.timeInMillis..endOfDay(now)
            }

            MONTH -> {
                c.set(Calendar.DAY_OF_MONTH, 1)
                c.timeInMillis..endOfDay(now)
            }

            LAST_MONTH -> {
                c.set(Calendar.DAY_OF_MONTH, 1)
                val end = c.timeInMillis - 1
                c.add(Calendar.MONTH, -1)
                c.timeInMillis..end
            }

            YEAR -> {
                c.set(Calendar.DAY_OF_YEAR, 1)
                c.timeInMillis..endOfDay(now)
            }

            ALL -> 0L..Long.MAX_VALUE

            CUSTOM -> startOfDay(minOf(customFrom, customTo))..endOfDay(maxOf(customFrom, customTo))
        }
    }

    fun describe(from: Long, to: Long): String = when (this) {
        ALL -> "All time"
        CUSTOM -> "${from.dateStr()} - ${to.dateStr()}"
        else -> range().let { "${it.first.dateStr()} - ${it.last.dateStr()}" }
    }
}

/** Converts a date picked in a Material DatePicker (UTC midnight) into local noon of that day. */
fun utcPickToLocal(utc: Long, keepTimeOf: Long = System.currentTimeMillis()): Long {
    val u = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utc }
    val t = Calendar.getInstance().apply { timeInMillis = keepTimeOf }
    return Calendar.getInstance().apply {
        set(
            u.get(Calendar.YEAR),
            u.get(Calendar.MONTH),
            u.get(Calendar.DAY_OF_MONTH),
            t.get(Calendar.HOUR_OF_DAY),
            t.get(Calendar.MINUTE),
            0,
        )
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}

/** Local date -> UTC midnight millis for initialising a DatePicker. */
fun localToUtcPick(local: Long): Long {
    val l = Calendar.getInstance().apply { timeInMillis = local }
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(l.get(Calendar.YEAR), l.get(Calendar.MONTH), l.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}

/**
 * Opens a WhatsApp chat with [phone] (a 10-digit Indian number gets 91 in front) with [text] typed in. Says so when
 * WhatsApp isn't installed.
 */
fun openWhatsApp(ctx: android.content.Context, phone: String, text: String): Boolean {
    val digits = phone.filter { it.isDigit() }.let { if (it.length == 10) "91$it" else it }
    val uri = android.net.Uri.parse("https://wa.me/$digits?text=" + android.net.Uri.encode(text))
    val opened = listOf("com.whatsapp", "com.whatsapp.w4b").any { packageName ->
        runCatching {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri).setPackage(packageName))
        }.isSuccess
    }
    if (!opened) toast(ctx, t("WhatsApp is not installed"))
    return opened
}
