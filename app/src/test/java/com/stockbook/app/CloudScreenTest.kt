package com.stockbook.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import com.stockbook.app.data.Item
import com.stockbook.app.data.cloud.CloudError
import com.stockbook.app.data.cloud.CloudState
import com.stockbook.app.util.BackupCrypto
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Google Drive backup on screen: Settings says whether it is on and how the last copy went, a problem the owner must
 * fix shows on Home and leads to the fix, and turning it off keeps the copies unless the owner asks to delete them.
 */
@RunWith(RobolectricTestRunner::class)
class CloudScreenTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val cloud get() = rule.activity.container.cloud

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "", backupKey = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            testShop.saveItem(Item(name = "Rice Bag", unit = "BAG", salePrice = 1000.0))
        }
        rule.waitForIdle()
    }

    @After fun off() = rule.runOnUiThread { cloud.turnOff() }

    private fun exists(text: String, substring: Boolean = false) =
        rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Whether [text] is on screen, after scrolling any list on it to [text]. */
    private fun shown(text: String): Boolean {
        val lists = rule.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().size
        for (i in 0 until lists) {
            if (exists(text)) break
            runCatching { rule.onAllNodes(hasScrollToNodeAction())[i].performScrollToNode(hasText(text)) }
            rule.waitForIdle()
        }
        return exists(text)
    }

    private fun click(text: String) {
        shown(text)
        val target = rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes()
            .firstNotNullOfOrNull { start ->
                var n: SemanticsNode? = start
                while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
                n
            } ?: error("nothing to tap for $text\n${screen()}")
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action?.invoke() }
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
    }

    private fun tab(name: String) {
        rule.onAllNodesWithText(name).filter(hasClickAction()).onLast().performClick()
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
    }

    private fun screen() = rule.onAllNodes(isRoot(), useUnmergedTree = true).printToString()

    @Test fun settingsOffersDriveBackupAndAsksForAPasswordFirst() {
        tab("Settings")
        assertTrue(screen(), shown("Off: keep a copy in your Google Drive, ready for a new phone"))
        assertFalse("the old row's false promise is gone", exists("data and photos", substring = true))
        click("Google Drive backup")
        assertTrue(screen(), exists("Turn on"))
        assertTrue(exists("First you'll set a backup password."))
    }

    @Test fun aProblemTheOwnerMustFixShowsOnHomeAndLeadsToTheFix() {
        rule.runOnUiThread {
            testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("chai-2026")) }
            cloud.turnOn("shop@example.com")
            CloudState(cloud.setup.stateFile("main")).apply {
                failed(CloudError.Kind.SIGN_IN.name, System.currentTimeMillis())
                save()
            }
            cloud.refresh()
        }
        rule.waitForIdle()
        val problem = "Google sign-in has ended: sign in again to keep backing up"
        assertTrue(screen(), shown(problem))
        click(problem)
        assertTrue(screen(), exists("Sign in again"))
        assertTrue(exists("shop@example.com"))
        assertTrue(exists("No checked upload yet"))
    }

    @Test fun backupToolsStaySearchableWhenMoreOptionsAreCollapsed() {
        tab("Settings")
        assertTrue(screen(), shown("More backup options"))
        assertFalse(exists("Restore automatic backup"))
        rule.onNodeWithText("Search settings").performTextInput("Restore automatic backup")
        rule.waitForIdle()
        assertTrue(screen(), shown("Restore automatic backup"))
    }

    @Test fun deletingAllBusinessesCopiesNeedsASeparateExplicitConfirmation() {
        rule.runOnUiThread { cloud.turnOn("shop@example.com") }
        tab("Settings")
        click("Google Drive backup")
        click("Turn off")
        click("Turn off and delete the copies")
        assertTrue(
            screen(),
            exists("Deletes backups for every business in this Google account. This cannot be undone."),
        )
        click("Cancel")
        assertTrue("Cancelling keeps backup enabled and sends no delete request", cloud.setup.on)
    }

    @Test fun turningOffKeepsTheCopiesUnlessAsked() {
        rule.runOnUiThread {
            testShop.updateSettings { it.copy(backupKey = BackupCrypto.newStoredKey("chai-2026")) }
            cloud.turnOn("shop@example.com")
        }
        tab("Settings")
        click("Google Drive backup")
        assertTrue(screen(), exists("On"))
        click("Turn off")
        assertTrue(screen(), exists("Turn off and delete the copies"))
        click("Turn off, keep the copies")
        assertFalse(cloud.setup.on)
        assertTrue(screen(), exists("Turn on"))
    }
}
