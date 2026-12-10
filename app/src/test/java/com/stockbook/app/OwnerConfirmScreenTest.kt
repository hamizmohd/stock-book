package com.stockbook.app

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.rememberOwnerGate
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.Pins
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * On the screen: a guarded action ("Confirm it's you") waits for the owner PIN, refuses a wrong one and then doesn't ask
 * again for two minutes; and a forgotten PIN can be replaced on the lock screen with the backup password.
 *
 * The guard is tried on a small screen of its own, at Robolectric's default screen size: with the w411dp-h891dp-xxhdpi
 * size other tests use, any dialog opened by a tap never lets Compose go idle under Robolectric (an old quirk of the
 * test setup, also before this change, e.g. the Currency picker in Settings; on phones these dialogs work).
 */
@RunWith(RobolectricTestRunner::class)
class OwnerConfirmScreenTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(
                    businessName = "Test Shop",
                    language = "en",
                    pin = Pins.hash("4821"),
                    backupKey = "",
                    pinFails = 0,
                )
            }
            testShop.session.user = null
            testShop.session.unlocked = true
            testShop.session.confirmedAt = null
        }
        rule.waitForIdle()
    }

    private fun idle() {
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    private fun tap(text: String) {
        rule.onAllNodesWithText(text).filter(hasClickAction()).onFirst().performClick()
        idle()
    }

    /** PINs and passwords are checked off the screen's thread: waits (up to 10 s) until [text] shows, or is gone. */
    private fun waitFor(text: String, shown: Boolean = true) =
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() == shown }

    private fun typeInDialog(text: String) {
        rule.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog())).onFirst().performTextInput(text)
        idle()
    }

    /** A screen with one guarded button that counts how often its action ran. */
    private fun guardedButton() {
        rule.runOnUiThread {
            rule.activity.setContent {
                AppTheme {
                    val gate = rememberOwnerGate()
                    var ran by remember { mutableIntStateOf(0) }
                    Column {
                        Text("Ran $ran")
                        TextButton(onClick = { gate.then { ran++ } }) { Text("Change lock") }
                    }
                }
            }
        }
        idle()
    }

    @Test fun aGuardedActionWaitsForTheOwnerPin() {
        guardedButton()
        tap("Change lock")
        rule.onNodeWithText("Confirm it's you").assertIsDisplayed()
        rule.onNodeWithText("Ran 0").assertExists()
        typeInDialog("1111")
        waitFor("Wrong PIN")
        rule.onNodeWithText("Wrong PIN").assertIsDisplayed()
        rule.onNodeWithText("Ran 0").assertExists()
        typeInDialog("4821")
        waitFor("Confirm it's you", shown = false)
        rule.onNodeWithText("Ran 1").assertExists()
        tap("Change lock")
        rule.onAllNodesWithText("Confirm it's you").assertCountEquals(0)
        rule.onNodeWithText("Ran 2").assertExists()
    }

    @Test fun cancellingDoesNotRunTheAction() {
        guardedButton()
        tap("Change lock")
        tap("Cancel")
        rule.onAllNodesWithText("Confirm it's you").assertCountEquals(0)
        rule.onNodeWithText("Ran 0").assertExists()
    }

    @Test fun withoutAnOwnerPinNothingIsAsked() {
        rule.runOnUiThread { testShop.updateSettings { it.copy(pin = "") } }
        guardedButton()
        tap("Change lock")
        rule.onAllNodesWithText("Confirm it's you").assertCountEquals(0)
        rule.onNodeWithText("Ran 1").assertExists()
    }

    @Test fun aForgottenPinIsReplacedWithTheBackupPassword() {
        rule.runOnUiThread {
            testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("shop-secret")) }
            testShop.session.lock()
        }
        idle()
        // Below the keypad: on a short screen the lock screen scrolls to it.
        rule.onNodeWithText("Forgot PIN?").performScrollTo().performClick()
        idle()
        typeInDialog("wrong-one")
        tap("Next")
        waitFor("Wrong backup password")
        rule.onNodeWithText("Wrong backup password").assertIsDisplayed()
        rule.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog())).onFirst().performTextClearance()
        typeInDialog("shop-secret")
        tap("Next")
        waitFor("Set a new PIN")
        rule.onNodeWithText("Set a new PIN").assertIsDisplayed()
        val fields = rule.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))
        // The PIN tried first is refused.
        fields[0].performTextInput("1234")
        fields[1].performTextInput("1234")
        idle()
        rule.onNodeWithText("This PIN is too easy to guess. Choose another.").assertExists()
        rule.onNodeWithText("Save PIN").assertIsNotEnabled()
        fields[0].performTextClearance()
        fields[1].performTextClearance()
        fields[0].performTextInput("2468")
        fields[1].performTextInput("2468")
        idle()
        tap("Save PIN")
        assertTrue("the new PIN opens the app", Pins.matches("2468", testShop.settings.pin))
        assertTrue("logged in as the owner", testShop.session.isOwner && testShop.session.unlocked)
        assertEquals(0, testShop.settings.pinFails)
    }

    @Test fun withoutABackupPasswordThereIsNoForgotPinButton() {
        rule.runOnUiThread { testShop.session.lock() }
        idle()
        rule.onNodeWithText("Enter your PIN").assertIsDisplayed()
        rule.onAllNodesWithText("Forgot PIN?").assertCountEquals(0)
    }
}
