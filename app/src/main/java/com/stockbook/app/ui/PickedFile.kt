package com.stockbook.app.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.stockbook.app.util.t
import com.stockbook.app.util.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

// Files the owner picks to import. One kept in Drive is downloaded while it is read, so none is read on the main thread.

private const val MAX_PICKED_BYTES = 10_000_000

/** The picked file's bytes; an error says why it can't be used (not found, over 10 MB). */
internal suspend fun readPickedFile(ctx: Context, uri: Uri): ByteArray = withContext(Dispatchers.IO) {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8_192)
    (ctx.contentResolver.openInputStream(uri) ?: error("Could not open file")).use { input ->
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_PICKED_BYTES) error("Choose a file smaller than 10 MB")
            output.write(buffer, 0, count)
        }
    }
    output.toByteArray()
}

/** A file picker that hands back the chosen file, or says it could not be read. */
@Composable
internal fun rememberFilePicker(onFile: (ByteArray) -> Unit): ManagedActivityResultLauncher<Array<String>, Uri?> {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    return rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { readPickedFile(ctx, uri) }.onSuccess(onFile).onFailure {
                if (it is CancellationException) throw it
                toast(ctx, t("Could not read the file"))
            }
        }
    }
}

/** [rememberFilePicker] for a CSV file: hands back its text. */
@Composable
internal fun rememberCsvPicker(onText: (String) -> Unit): ManagedActivityResultLauncher<Array<String>, Uri?> =
    rememberFilePicker { onText(it.toString(Charsets.UTF_8)) }
