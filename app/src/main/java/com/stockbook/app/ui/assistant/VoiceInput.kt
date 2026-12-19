package com.stockbook.app.ui.assistant

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.stockbook.app.util.shownLanguage
import com.stockbook.app.util.t

/** The phone's speech screen returns editable text. It never submits a question or changes shop data. */
@Composable
internal fun rememberVoiceInput(onText: (String) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val available = remember(context) { voiceIntent("en").resolveActivity(context.packageManager) != null }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                ?.takeIf { it.isNotBlank() }?.let(onText)
        }
    }
    if (!available) return null
    return {
        try {
            launcher.launch(voiceIntent(shownLanguage()))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, t("Voice input unavailable. Please type your question."), Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, t("Voice input unavailable. Please type your question."), Toast.LENGTH_LONG).show()
        }
    }
}

/** No microphone permission in StockBook: the selected speech app owns its recording and consent. */
internal fun voiceIntent(language: String): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "$language-IN")
    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
}
