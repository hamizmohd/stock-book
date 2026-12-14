package com.stockbook.app.util

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.widget.Toast
import androidx.core.content.FileProvider
import com.stockbook.app.container
import com.stockbook.app.data.Entry
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.FieldKind
import com.stockbook.app.data.Paise
import com.stockbook.app.data.PriceKind
import com.stockbook.app.data.Settings
import com.stockbook.app.data.fieldLines
import com.stockbook.app.data.gstHalves
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.sumOfPaise
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

// Opening and sharing finished files, messages and work in the background (H2: was part of Pdf.kt).

fun shareFile(ctx: Context, f: File, mime: String, title: String = "Share") {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", f)
    val i = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(i, title))
}

fun shareFiles(ctx: Context, files: List<File>, mime: String, title: String = "Share") {
    val uris = ArrayList(files.map { FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", it) })
    val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = mime
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(i, title))
}

fun openFile(ctx: Context, f: File, mime: String) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", f)
    val i = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { ctx.startActivity(i) }.onFailure { shareFile(ctx, f, mime) }
}

/** A short message: in the app's message bar when the app is in front, else the phone's pop-up. */
fun toast(ctx: Context, msg: String) {
    if (!ctx.container.notices.show(msg)) Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
}

/**
 * Runs [block] (making a PDF / Excel / backup file); if it fails (phone storage full, out of memory, bad data)
 * the user sees a short message instead of the app closing. Returns null on failure.
 */
fun <T> runSafely(ctx: Context, block: () -> T): T? = runCatching(block).onFailure { couldNotMake(ctx, it) }.getOrNull()

/**
 * Tells the user a file couldn't be made. Running out of memory on a big file is one of those; a fault in the phone's
 * Java machine itself (a stack overflow, an internal error) is not something a message can cover, so it still closes.
 */
private fun couldNotMake(ctx: Context, e: Throwable) {
    if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
    toast(ctx, t("Couldn't make the file: {0}", e.message ?: e.javaClass.simpleName))
}

/** Hands a finished file to another app; if that fails (no app can take it, the file can't be shared) the user is told. */
private fun handOver(ctx: Context, block: () -> Unit) {
    runCatching(block).onFailure {
        if (it !is Exception) throw it
        toast(ctx, t("Couldn't share the file: {0}", it.message ?: it.javaClass.simpleName))
    }
}

/**
 * Runs [make] (a PDF, Excel or backup file: seconds for a year of bills on a cheap phone) on the container's worker,
 * off the main thread, then [then] with its result on the main thread. A failure in either shows a short message
 * instead of closing the app.
 */
fun <T> makeInBackground(ctx: Context, make: () -> T, then: (T) -> Unit) {
    val app = ctx.container
    app.appScope.launch {
        app.filesInProgress++
        try {
            val r = withContext(app.worker) { runCatching(make) }
            r.onSuccess { handOver(ctx) { then(it) } }.onFailure { couldNotMake(ctx, it) }
        } finally {
            app.filesInProgress--
        }
    }
}

/** File backup operations share a reservation with Drive and restore, acquired without blocking Main. */
fun <T> makeBackupInBackground(ctx: Context, make: () -> T, then: (T) -> Unit) =
    makeBackupInBackground(ctx, {}, { make() }, then)

/** As above; [capture] takes what [make] needs from the shop on the main thread, once it is this backup's turn. */
fun <C, T> makeBackupInBackground(ctx: Context, capture: () -> C, make: (C) -> T, then: (T) -> Unit) {
    val app = ctx.container
    app.appScope.launch {
        app.filesInProgress++
        try {
            val result = app.backupOperations.withLock {
                runCatching(capture).mapCatching { captured -> withContext(app.worker) { make(captured) } }
            }
            result.onSuccess { handOver(ctx) { then(it) } }.onFailure { couldNotMake(ctx, it) }
        } finally {
            app.filesInProgress--
        }
    }
}

/** Makes a file in the background, then opens it. */
fun openFile(ctx: Context, mime: String, make: () -> File) {
    makeInBackground(ctx, make) { f -> openFile(ctx, f, mime) }
}

/** Makes a file in the background, then shows the share sheet. */
fun shareFile(ctx: Context, mime: String, title: String = "Share", make: () -> File) {
    makeInBackground(ctx, make) { f -> shareFile(ctx, f, mime, title) }
}
