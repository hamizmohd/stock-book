package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.Settings
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.PriceListsScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P5: an advanced screen opens with "How this works" the first time on this phone; "Got it" folds it to one line that
 * opens it again, and it stays folded the next time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class HowItWorksTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "", helpSeen = emptySet()) }
            testShop.session.user = null
            testShop.session.unlocked = true
        }
    }

    private fun show() = rule.setContent {
        AppTheme {
            val nav = rememberNavController()
            NavHost(nav, "x") { composable("x") { PriceListsScreen(nav) } }
        }
    }

    private val line = "An item left empty in a list is billed at its normal sale price."

    @Test fun openTheFirstTimeThenFoldedAndRemembered() {
        show()
        rule.onNodeWithText("How this works").assertIsDisplayed()
        rule.onNodeWithText(line).assertIsDisplayed()
        rule.onNodeWithText("Got it").performClick()
        rule.onNodeWithText(line).assertDoesNotExist()
        assertEquals(setOf("price-lists"), testShop.settings.helpSeen)
        // One line opens it again.
        rule.onNodeWithText("How this works").performClick()
        rule.onNodeWithText(line).assertIsDisplayed()
        assertEquals(setOf("price-lists"), Settings.from(testShop.settings.toJson()).helpSeen)
    }

    @Test fun foldedOnALaterVisit() {
        rule.runOnUiThread { testShop.updateSettings { it.copy(helpSeen = setOf("price-lists")) } }
        show()
        rule.onNodeWithText("How this works").assertHasClickAction()
        rule.onNodeWithText(line).assertDoesNotExist()
        assertFalse("nothing written while unset", Settings().toJson().has("helpSeen"))
    }
}
