package com.stockbook.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Entries tab's bottom bar: Sale and Purchase in one tap, a round button for every other kind of entry, and only
 * what the logged-in person may make.
 */
@RunWith(RobolectricTestRunner::class)
class EntryQuickActionsTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
        }
        rule.waitForIdle()
    }

    private fun entriesTab() {
        rule.onAllNodesWithText("Entries").filter(hasClickAction()).onLast().performClick()
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
    }

    @Test fun saleAndPurchaseAreOneTap() {
        entriesTab()
        rule.onNodeWithContentDescription("Sale").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("New Sale").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        entriesTab()
        rule.onNodeWithContentDescription("Purchase").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("New Purchase").assertExists()
    }

    @Test fun theRoundButtonOpensEveryKindOfEntry() {
        entriesTab()
        rule.onNodeWithContentDescription("New Entry").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("What would you like to add?").assertExists()
    }

    @Test fun aSalesOperatorOnlySeesSale() {
        rule.runOnUiThread {
            testShop.updateSettings { it.copy(pin = "1234") }
            testShop.saveStaff(Staff(name = "Ramesh", pin = "1111", role = Role.SALES))
            testShop.session.user = testShop.staff.first()
        }
        rule.waitForIdle()
        entriesTab()
        rule.onAllNodesWithContentDescription("Sale").assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Purchase").assertCountEquals(0)
        rule.onNodeWithContentDescription("New Entry").assertExists()
    }
}
