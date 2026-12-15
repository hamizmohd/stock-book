package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.SetupScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Setup asks for what every bill prints at the top; a GST shop can't finish it without an address. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class SetupDetailsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(language = "en", pin = "", setupComplete = false, address = "", phone = "", businessName = "")
            }
            testShop.session.user = null
            testShop.session.unlocked = true
        }
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "setup") {
                    composable("setup") { SetupScreen(nav) }
                    composable("home") {}
                    composable(
                        "itemEdit?id={id}&barcode={barcode}&name={name}",
                        listOf("id", "barcode", "name").map { navArgument(it) { defaultValue = "" } },
                    ) {}
                }
            }
        }
    }

    private fun next() = rule.onNodeWithText("Next").performClick()

    private fun type(label: String, text: String) =
        rule.onNode(hasSetTextAction() and hasText(label)).performScrollTo().performTextInput(text)

    @Test fun phoneAndAddressGoOnTheBill() {
        next()
        type("Business name", "Sharma General Store")
        type("Phone number (shown on bill)", "9876543210")
        type("Business address", "12 Sadar Bazaar, Indore")
        next()
        next()
        // The step's title, its first choice and the button all say it; the button is the last.
        rule.onAllNodesWithText("Add your first item").filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        val s = testShop.settings
        assertEquals("9876543210", s.phone)
        assertEquals("12 Sadar Bazaar, Indore", s.address)
    }

    @Test fun aGstShopMustGiveItsAddress() {
        next()
        type("Business name", "Sharma General Store")
        next()
        rule.onNodeWithText("Yes").performClick()
        type("GSTIN", "23ABCDE1234F1Z8")
        rule.onNodeWithText("A GST bill must show your shop's address.").assertExists()
        rule.onNodeWithText("Next").assertIsNotEnabled()
        type("Business address", "1")
        rule.onNodeWithText("Business address").assertExists()
        rule.onNodeWithText("Next").assertIsEnabled()
    }

    @Test fun aWrongGstinIsShownAsAnError() {
        next()
        type("Business name", "Sharma General Store")
        next()
        rule.onNodeWithText("Yes").performClick()
        type("GSTIN", "23ABCDE1234F1Z0")
        rule.onNodeWithText("GSTIN check digit does not match.").assertExists()
        val gstin = rule.onNode(hasSetTextAction() and hasText("GSTIN"))
        gstin.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        rule.onNodeWithText("Next").assertIsNotEnabled()
    }

    @Test fun setupCanBeSkippedAtOnceAndIsNotAskedAgain() {
        rule.onNodeWithText("Skip setup").performClick()
        rule.waitForIdle()
        val s = testShop.settings
        assertTrue("not asked again at the next start", s.setupComplete)
        assertEquals("nothing was chosen for the owner", "", s.shopKind)
        assertFalse(s.simpleMode)
    }

    @Test fun skippingLaterKeepsWhatWasTyped() {
        next()
        type("Business name", "Sharma General Store")
        rule.onNodeWithText("Skip setup").performClick()
        rule.waitForIdle()
        assertTrue(testShop.settings.setupComplete)
        assertEquals("Sharma General Store", testShop.settings.businessName)
    }

    @Test fun everyStepCanBeSkippedOnItsOwn() {
        next()
        rule.onNodeWithText("Next").assertIsNotEnabled()
        rule.onNodeWithText("Skip this step").performClick()
        // GST: a wrong number typed and then skipped is not kept.
        rule.onNodeWithText("Yes").performClick()
        type("GSTIN", "23ABCDE1234F1Z0")
        rule.onNodeWithText("Skip this step").performClick()
        rule.onNodeWithText("I'll add items later").performClick()
        rule.waitForIdle()
        val s = testShop.settings
        assertTrue(s.setupComplete)
        assertEquals("", s.gstin)
        assertEquals("", s.businessName)
    }
}
