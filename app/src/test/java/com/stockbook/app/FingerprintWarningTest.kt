package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.SettingsTab
import com.stockbook.app.ui.rememberOwnerGate
import com.stockbook.app.util.Pins
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * T8 (docs/PLAN_PROGRESS.md): Android accepts any fingerprint saved on the phone. Turning fingerprint unlock on says
 * so first, and the most sensitive actions ask for the PIN, never a fingerprint.
 */
@RunWith(RobolectricTestRunner::class)
class FingerprintWarningTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = Pins.hash("1234"), bioUnlock = false) }
            testShop.session.user = null
            testShop.session.unlocked = true
            // Confirmed a moment ago: ordinary owner changes don't ask again.
            testShop.session.confirmedAt = Pins.uptime()
        }
        val app = ApplicationProvider.getApplicationContext<android.content.Context>().container
        real = app.fingerprintReader
        app.fingerprintReader = { true } // a phone with a fingerprint reader
    }

    private var real: (android.content.Context) -> Boolean = { false }

    @After fun noReader() {
        ApplicationProvider.getApplicationContext<android.content.Context>().container.fingerprintReader = real
    }

    @Test fun turningItOnWarnsFirst() {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { SettingsTab(nav) } }
            }
        }
        rule.waitForIdle()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Unlock with fingerprint"))
        rule.onNodeWithText("Unlock with fingerprint").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Every fingerprint saved on this phone", substring = true).assertExists()
        assertFalse("not on until the owner agrees", testShop.settings.bioUnlock)
        rule.onNodeWithText("Turn on").performClick()
        rule.waitForIdle()
        assertTrue(testShop.settings.bioUnlock)
    }

    @Test fun theMostSensitiveActionsAlwaysAskForThePin() {
        rule.runOnUiThread { testShop.updateSettings { it.copy(bioUnlock = true) } }
        var ran = 0
        rule.setContent {
            AppTheme {
                val gate = rememberOwnerGate()
                androidx.compose.foundation.layout.Column {
                    Button(onClick = { gate.then { ran++ } }) { Text("Ordinary") }
                    Button(onClick = { gate.thenWithPin { ran += 10 } }) { Text("Sensitive") }
                }
            }
        }
        rule.onNodeWithText("Ordinary").performClick()
        rule.waitForIdle()
        assertEquals("confirmed a moment ago: runs at once", 1, ran)
        rule.onNodeWithText("Sensitive").performClick()
        rule.waitForIdle()
        assertEquals("waits for the PIN", 1, ran)
        rule.onNodeWithText("Use fingerprint").assertDoesNotExist()
        rule.onNode(hasSetTextAction()).performTextInput("1234")
        rule.waitForIdle()
        assertEquals(11, ran)
    }
}
