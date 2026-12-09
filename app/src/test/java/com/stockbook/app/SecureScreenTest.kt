package com.stockbook.app

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.ui.CloudRestoreScreen
import com.stockbook.app.ui.DataUnlockScreen
import com.stockbook.app.ui.LockScreen
import com.stockbook.app.ui.StaffDevicesScreen
import com.stockbook.app.ui.StaffJoinScreen
import com.stockbook.app.ui.SyncScreen
import com.stockbook.app.ui.holdSecure
import com.stockbook.app.ui.releaseSecure
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.io.path.createTempDirectory

/**
 * SEC5: screens and dialogs that show or take a PIN, a password or a secret code can't be captured by screenshots,
 * screen recordings or the recent-apps preview (FLAG_SECURE), and ordinary screens still can. The dialogs are checked
 * in [SecureDialogTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class SecureScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var screen by mutableStateOf<(@Composable (NavController) -> Unit)?>(null)
    private var started = false

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(businessName = "Test Shop") }
            testShop.session.user = null
            testShop.session.unlocked = true
        }
    }

    private fun show(content: @Composable (NavController) -> Unit) {
        rule.runOnUiThread { screen = content }
        if (!started) {
            started = true
            rule.setContent {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { screen?.invoke(nav) } }
            }
        }
        rule.waitForIdle()
    }

    private fun activitySecure(): Boolean =
        rule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test fun everySecretScreenBlocksScreenshotsAndOrdinaryScreensDoNot() {
        val locked = createTempDirectory("locked").toFile()
        val secret: List<Pair<String, @Composable (NavController) -> Unit>> = listOf(
            "lock screen" to { LockScreen(onUnlock = {}) },
            "locked data" to { DataUnlockScreen(locked) },
            "full shop sync" to { SyncScreen(it) },
            "staff phones" to { StaffDevicesScreen(it) },
            "staff phone joining" to { StaffJoinScreen(onExit = {}) },
            "Drive restore" to { CloudRestoreScreen(it) },
        )
        for ((name, content) in secret) {
            show { Text("Bills") }
            assertEquals("an ordinary screen before the $name", false, activitySecure())
            show(content)
            assertEquals("the $name", true, activitySecure())
        }
        show { Text("Bills") }
        assertEquals("protection ends when the screen closes", false, activitySecure())
    }

    /** Two screens can overlap (one opening while the last closes): the protection lasts until the last one closes. */
    @Test fun overlappingScreensKeepTheProtectionUntilTheLastCloses() {
        rule.runOnUiThread {
            val window = rule.activity.window
            holdSecure(window)
            holdSecure(window)
            releaseSecure(window)
            assertEquals(true, activitySecure())
            releaseSecure(window)
            assertEquals(false, activitySecure())
            releaseSecure(window)
            holdSecure(window)
            assertEquals("an extra release can't leave a later screen unprotected", true, activitySecure())
            releaseSecure(window)
        }
    }
}
