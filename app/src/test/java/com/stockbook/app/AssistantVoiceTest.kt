package com.stockbook.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.stockbook.app.ui.assistant.rememberVoiceInput
import com.stockbook.app.ui.assistant.voiceIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** System dictation can be cancelled without losing text and returns text without submitting a shop action. */
@RunWith(RobolectricTestRunner::class)
class AssistantVoiceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun cancelledSpeechKeepsTheDraftAndSuccessfulSpeechReturnsEditableText() {
        val info = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = "qa.speech"
                name = "qa.speech.Recognizer"
                enabled = true
                exported = true
            }
        }
        shadowOf(rule.activity.packageManager).addResolveInfoForIntent(voiceIntent("en"), info)
        var text = "my existing draft"
        var callbacks = 0
        rule.setContent {
            val speak = rememberVoiceInput {
                text = it
                callbacks++
            }
            if (speak != null) Button(onClick = speak) { Text("Speak") }
        }
        rule.onNodeWithText("Speak").performClick()
        val first = shadowOf(rule.activity).nextStartedActivityForResult
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, first.intent.action)
        assertEquals("en-IN", first.intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        assertTrue(first.intent.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false))
        rule.runOnUiThread {
            rule.activity.activityResultRegistry.dispatchResult(first.requestCode, Activity.RESULT_CANCELED, null)
        }
        rule.waitForIdle()
        assertEquals("my existing draft", text)
        assertEquals(0, callbacks)

        rule.onNodeWithText("Speak").performClick()
        val second = shadowOf(rule.activity).nextStartedActivityForResult
        val result = Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf("aaj kitna becha"))
        rule.runOnUiThread {
            rule.activity.activityResultRegistry.dispatchResult(second.requestCode, Activity.RESULT_OK, result)
        }
        rule.waitForIdle()
        assertEquals("aaj kitna becha", text)
        assertEquals("one text callback, no automatic second action", 1, callbacks)
    }

    @Test fun typingRemainsAvailableWhenNoSpeechProviderExistsAndNoMicrophonePermissionIsRequested() {
        var available = true
        rule.setContent { available = rememberVoiceInput {} != null }
        rule.waitForIdle()
        assertFalse(available)
        val packageInfo = rule.activity.packageManager.getPackageInfo(
            rule.activity.packageName,
            PackageManager.GET_PERMISSIONS,
        )
        assertFalse(packageInfo.requestedPermissions.orEmpty().contains(Manifest.permission.RECORD_AUDIO))
    }
}
