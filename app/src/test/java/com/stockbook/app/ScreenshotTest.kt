package com.stockbook.app

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.stockbook.app.data.Category
import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.THEME_DARK
import com.stockbook.app.util.HINDI
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * B3 of docs/ROAD_TO_10_UI.md: pictures of the main screens, in the light and dark look, in English and Hindi, at
 * the normal text size ([ScreenshotTest]) and at 130% ([LargeTextScreenshotTest]). Each run compares the screens with
 * the saved pictures in src/test/screenshots and fails when one looks different; a change meant to alter the look
 * saves new pictures with `-Pscreenshots=record` (see app/build.gradle.kts).
 *
 * Only screens that show no date or time are pictured (the Home greeting and today's figures change by the hour).
 */
abstract class ScreenshotBase(private val look: String, private val language: String) {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    /** Part of each picture's name, as "items_dark_hi" or "items_dark_hi_large". */
    protected abstract val suffix: String

    private fun tr(en: String) = if (language == "hi") HINDI[en] ?: en else en

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings {
                it.copy(
                    businessName = "Shri Ganesh General Stores", pin = "", language = language,
                    theme = if (look == "dark") THEME_DARK else "",
                )
            }
            testShop.session.user = null
            testShop.session.unlocked = true
            val rice = Category(name = "Rice and grains")
            val tea = Category(name = "Tea and coffee")
            val bath = Category(name = "Bath and body")
            listOf(rice, tea, bath).forEach { testShop.saveCategory(it) }
            listOf(
                Item(
                    storeId = testShop.storeId, name = "Basmati Rice 5 kg", categoryId = rice.id, openingStock = 40.0,
                    purchasePrice = 520.0, salePrice = 610.0,
                ),
                Item(
                    storeId = testShop.storeId, name = "Tata Tea Gold 500 g", categoryId = tea.id, openingStock = 3.0,
                    purchasePrice = 255.0, salePrice = 290.0,
                ),
                Item(
                    storeId = testShop.storeId, name = "Dove Soap 100 g", categoryId = bath.id, openingStock = 0.0,
                    purchasePrice = 48.0, salePrice = 62.0,
                ),
                Item(
                    storeId = testShop.storeId, name = "Matchbox", openingStock = 200.0, purchasePrice = 1.5,
                    salePrice = 2.0,
                ),
            ).forEach { testShop.saveItem(it) }
            listOf(
                Party(name = "Ravi Kirana", openingBalance = Paise.of(1_250.0)),
                Party(name = "Balaji Distributors", type = PartyType.SUPPLIER, openingBalance = Paise.of(-8_400.0)),
                Party(name = "Anita Sharma", phone = "9000000001"),
            ).forEach { testShop.saveParty(it) }
        }
        rule.waitForIdle()
    }

    @After fun backToLight() {
        rule.runOnUiThread { testShop.updateSettings { it.copy(theme = "", language = "en") } }
    }

    @Test fun mainScreensLookAsSaved() {
        capture(rule.onNodeWithTag("quick-actions"), "home_tiles")
        listOf("Items", "Parties", "Settings").forEach { tab ->
            rule.onAllNodesWithText(tr(tab)).filter(hasClickAction()).onLast().performClick()
            capture(rule.onRoot(), tab.lowercase())
        }
    }

    private fun capture(node: SemanticsNodeInteraction, name: String) {
        // Let the tab change and any press ripple finish, so the picture is of the screen at rest.
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        rule.waitForIdle()
        node.captureRoboImage("src/test/screenshots/${name}_${look}_${language}$suffix.png", roborazziOptions = options)
    }

    // The PC and the Linux CI machine smooth text edges a little differently: up to 1% of the pixels may differ.
    // Made in the test (not once for the class): Roborazzi reads Robolectric's settings, which exist only there.
    private val options
        get() = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f))

    companion object {
        private const val SETTLE_MS = 1_000L

        /** Light and dark, each in English and Hindi. */
        fun looks() = listOf("light", "dark").flatMap { look -> listOf("en", "hi").map { arrayOf(look, it) } }
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest(look: String, language: String) : ScreenshotBase(look, language) {
    override val suffix = ""

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}")
        fun looks() = ScreenshotBase.looks()
    }
}

/** The same screens with the phone's text size at 130% (A2: nothing is cut, titles never truncate). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi", fontScale = 1.3f)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeTextScreenshotTest(look: String, language: String) : ScreenshotBase(look, language) {
    override val suffix = "_large"

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}")
        fun looks() = listOf(arrayOf("light", "en"), arrayOf("light", "hi"))
    }
}
