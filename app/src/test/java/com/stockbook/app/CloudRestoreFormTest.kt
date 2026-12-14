package com.stockbook.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.stockbook.app.data.cloud.CloudCopy
import com.stockbook.app.data.cloud.CloudFile
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.CloudRestoreChoices
import com.stockbook.app.ui.CloudRestoreViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Retrying a failed recovery must not silently switch the business or interpret a code as a password. */
@RunWith(RobolectricTestRunner::class)
class CloudRestoreFormTest {
    @get:Rule val rule = createComposeRule()

    @Test fun retryKeepsTheCopyAndRecoveryModeButClearsTheSecret() {
        val first = copy("main", 1)
        val second = copy("other", 9)
        val found = CloudRestoreViewModel.Phase.Found("shop@example.com", listOf(first, second))
        val showing = mutableStateOf(true)
        var submitted: Triple<CloudCopy, String, Boolean>? = null
        rule.setContent {
            AppTheme {
                Column(Modifier.fillMaxSize()) {
                    if (showing.value) {
                        CloudRestoreChoices(found) { copy, secret, recovery ->
                            submitted = Triple(copy, secret, recovery)
                            showing.value = false
                        }
                    }
                }
            }
        }
        rule.onNodeWithText("Another business").performClick()
        rule.onNodeWithText("Forgot the password? Use the recovery code").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("AAAAA-AAAAA-AAAAA-AAAAA")
        rule.onNodeWithText("Get my shop back").performClick()
        rule.waitForIdle()
        assertEquals(second, submitted?.first)
        assertTrue(submitted?.third == true)
        // Downloading removes the form from composition; failure brings the same found-copies phase back.
        rule.runOnUiThread { showing.value = true }
        rule.waitForIdle()
        rule.onNodeWithText("Recovery code").assertExists()
        assertEquals(second, found.chosen)
        rule.onAllNodesWithText("AAAAA-AAAAA-AAAAA-AAAAA").assertCountEquals(0)
        rule.onNodeWithText("Get my shop back").assertIsNotEnabled()
    }

    private fun copy(biz: String, bills: Int) = CloudCopy(
        CloudFile(biz, "copy", 1, null, 1, emptyMap()), biz, 1, bills, "key",
    )
}
