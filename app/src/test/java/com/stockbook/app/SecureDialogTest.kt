package com.stockbook.app

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.OwnerConfirm
import com.stockbook.app.ui.BackupPasswordDialog
import com.stockbook.app.ui.ConfirmOwnerDialog
import com.stockbook.app.ui.PinSetupDialog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

/**
 * SEC5: dialogs that take a PIN or a password can't be captured by screenshots or screen recordings (their own window
 * gets FLAG_SECURE). Tried at Robolectric's default screen size: at the larger size other tests use, a dialog never
 * lets Compose go idle under Robolectric (see OwnerConfirmScreenTest).
 */
@RunWith(RobolectricTestRunner::class)
class SecureDialogTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(businessName = "Test Shop", language = "en") }
            testShop.session.user = null
            testShop.session.unlocked = true
        }
    }

    private fun blocksScreenshots(content: @Composable () -> Unit) {
        rule.setContent { content() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull("a dialog is open", dialog)
        assertEquals(
            "the dialog's window blocks screenshots",
            true,
            dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0,
        )
    }

    @Test fun theBackupPasswordDialog() = blocksScreenshots { BackupPasswordDialog(onDismiss = {}) }

    @Test fun thePinLockDialog() = blocksScreenshots { PinSetupDialog(onDismiss = {}) }

    @Test fun confirmItsYou() = blocksScreenshots {
        ConfirmOwnerDialog(OwnerConfirm(testShop.settingsRepo, testShop.session), onDismiss = {}, onConfirmed = {})
    }
}
