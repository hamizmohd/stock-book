package com.stockbook.app

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.DemoShop
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.HomeScreen
import com.stockbook.app.ui.SetupScreen
import com.stockbook.app.util.Businesses
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** S5 on the screens: setup offers the demo shop; inside it every tab says so and offers "Start my own shop". */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class DemoShopScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = rule.activity.applicationContext

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "", setupComplete = false) }
            testShop.session.user = null
            testShop.session.unlocked = true
        }
    }

    @After fun backToTheFirst() {
        rule.runOnUiThread {
            Businesses.setCurrent(app, Businesses.MAIN)
            if (Businesses.list(app).any { it.id == DemoShop.ID }) Businesses.remove(app, DemoShop.ID)
        }
    }

    @Test fun setupOffersTheDemoShop() {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { SetupScreen(nav) } }
            }
        }
        rule.onNodeWithText("Just looking?").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Try a demo shop").performScrollTo().assertHasClickAction()
        rule.onNodeWithText("Your own shop stays empty", substring = true).assertExists()
    }

    @Test fun theDemoSaysSoAndStartMyOwnShopLeavesIt() {
        rule.runOnUiThread {
            Businesses.addDemo(app)
            Businesses.setCurrent(app, DemoShop.ID)
        }
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                // As in the app: while a shop is being opened, a spinner instead of its screens.
                if (rule.activity.container.ready) NavHost(nav, "home") { composable("home") { HomeScreen(nav) } }
            }
        }
        rule.onNodeWithText("Demo shop").assertIsDisplayed()
        rule.onNodeWithText("Made-up data to explore").assertIsDisplayed()
        // On the other tabs too.
        rule.onAllNodesWithText("Items").filter(hasClickAction()).onLast().performClick()
        rule.onNodeWithText("Demo shop").assertIsDisplayed()

        rule.onNodeWithText("Start my own shop").performClick()
        rule.onNodeWithText("Start your own shop?").assertIsDisplayed()
        rule.onNodeWithText("everything in it will be deleted", substring = true).assertExists()
        rule.onAllNodesWithText("Start my own shop").assertCountEquals(2).onLast().performClick()
        rule.waitForIdle()
        val until = System.currentTimeMillis() + 20_000
        while (!testShop.ready && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals(Businesses.MAIN, Businesses.current(app))
        assertFalse("the demo is deleted", Businesses.list(app).any { it.id == DemoShop.ID })
    }
}
