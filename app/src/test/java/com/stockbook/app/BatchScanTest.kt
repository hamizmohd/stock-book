package com.stockbook.app

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.google.zxing.client.android.Intents
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.EntryEditScreen
import com.stockbook.app.ui.StockCountScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Batch scan (docs/COMPETITORS.md, backlog 15): on a bill and in a stock count the camera opens again after every
 * barcode until Back, each scan adding one piece, or asking how many when "Ask quantity after each scan" is on.
 * The camera is replaced by [FakeCamera], which hands out the queued barcodes and then presses Back.
 */
@RunWith(RobolectricTestRunner::class)
class BatchScanTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var soap: Item
    private lateinit var tea: Item

    /** Gives the scanner the queued codes one launch at a time; an empty queue is the Back button. */
    private class FakeCamera(codes: List<String>) : ActivityResultRegistry() {
        val queue = ArrayDeque(codes)
        var launches = 0

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launches++
            val code = queue.removeFirstOrNull()
            val data = code?.let { Intent().putExtra(Intents.Scan.RESULT, it) }
            val result = contract.parseResult(if (code != null) Activity.RESULT_OK else Activity.RESULT_CANCELED, data)
            Handler(Looper.getMainLooper()).post { dispatchResult(requestCode, result) }
        }
    }

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            val store = testShop.storeId
            soap = Item(storeId = store, name = "Soap", barcode = "111", salePrice = 10.0, openingStock = 50.0)
            tea = Item(storeId = store, name = "Tea", barcode = "222", salePrice = 5.0, openingStock = 50.0)
            testShop.saveItem(soap)
            testShop.saveItem(tea)
        }
    }

    private fun showBill(camera: FakeCamera) {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = camera
        }
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                AppTheme {
                    val nav = rememberNavController()
                    NavHost(nav, "x") { composable("x") { EntryEditScreen(nav, "SALE", "", "", "", "") } }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun saveBill(): Entry {
        rule.onAllNodesWithText("Save").filter(hasClickAction()).onFirst().performClick()
        rule.waitForIdle()
        return testShop.entries.single { it.type == EntryType.SALE }
    }

    @Test fun theSettingIsKeptAndOldFilesStayAsTheyWere() {
        assertFalse(Settings().toJson().has("scanAskQty"))
        assertTrue(Settings.from(Settings(scanAskQty = true).toJson()).scanAskQty)
    }

    @Test fun theCameraKeepsScanningUntilBack() {
        val camera = FakeCamera(listOf("111", "222", "111", "999", "111"))
        showBill(camera)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription("Scan barcode"))
        rule.onNodeWithContentDescription("Scan barcode").performClick()
        rule.waitForIdle()
        assertEquals("five barcodes, then Back", 6, camera.launches)
        val bill = saveBill()
        assertEquals(3.0, bill.lines.single { it.itemId == soap.id }.qty, 0.0)
        assertEquals(1.0, bill.lines.single { it.itemId == tea.id }.qty, 0.0)
        assertEquals("the unknown barcode adds nothing", 2, bill.lines.size)
    }

    @Test fun askingTheQuantityAfterEachScan() {
        rule.runOnUiThread { testShop.updateSettings { it.copy(scanAskQty = true) } }
        val camera = FakeCamera(listOf("111", "222"))
        showBill(camera)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription("Scan barcode"))
        rule.onNodeWithContentDescription("Scan barcode").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction() and hasText("Quantity", substring = true)).performTextReplacement("12")
        rule.onNodeWithText("Add and scan next").performClick()
        rule.waitForIdle()
        assertEquals("the camera opened again", 2, camera.launches)
        rule.onNodeWithText("Done").performClick()
        rule.waitForIdle()
        assertEquals("Done ends the batch", 2, camera.launches)
        val bill = saveBill()
        assertEquals(12.0, bill.lines.single().qty, 0.0)
        assertEquals(soap.id, bill.lines.single().itemId)
    }

    @Test fun aShelfIsCountedInOneGo() {
        val camera = FakeCamera(listOf("222", "222", "222"))
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = camera
        }
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                AppTheme {
                    val nav = rememberNavController()
                    NavHost(nav, "x") { composable("x") { StockCountScreen(nav) } }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Scan barcode").performClick()
        rule.waitForIdle()
        assertEquals(4, camera.launches)
        rule.onNodeWithText("1 of 2 items counted").assertExists()
    }
}
