package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.ItemEditScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SetupBarcodeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
        }
    }

    @Test fun scannedCodeOpensTheFirstItemFormWithItsBarcodeFilledIn() {
        assertTrue(Routes.itemEdit(barcode = "890&12").contains("barcode=890%2612"))
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { ItemEditScreen(nav, "", "8901234567890") } }
            }
        }
        rule.onNodeWithText("More details", substring = true).performScrollTo().performClick()
        rule.onNode(hasSetTextAction() and hasText("8901234567890")).assertExists()
    }
}
