package com.stockbook.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockbook.app.data.*
import com.stockbook.app.ui.AppTheme
import com.stockbook.app.ui.EntryEditScreen
import com.stockbook.app.ui.EntryViewScreen
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.Photos
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream

/**
 * Photos kept with bills and expenses (docs/COMPETITORS.md, backlog 10): saved with the bill, kept in the photos
 * folder (so the full backup has them), shown on the bill, added from the bill editor.
 */
@RunWith(RobolectricTestRunner::class)
class AttachmentsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun seed() {
        rule.runOnUiThread {
            testShop.session.lock()
            testShop.reopen(Files.createTempDirectory("attachments").toFile())
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(language = "en", pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
        }
    }

    @Test fun keptOnTheBillOnlyWhenThereAreSome() {
        val e = Entry(type = EntryType.EXPENSE, attachments = listOf("att_1_a", "att_1_b"))
        assertEquals(e.attachments, Entry.from(e.toJson()).attachments)
        assertFalse(Entry().toJson().has("attachments"))
    }

    @Test fun theFullBackupHasThePhotos() {
        Photos.file("att_bill_1").apply { parentFile?.mkdirs() }.writeBytes(ByteArray(2_000) { 7 })
        val names = ArrayList<String>()
        ZipInputStream(AutoBackup.fullZip(testShop).inputStream()).use { z ->
            generateSequence { z.nextEntry }.forEach { names += it.name }
        }
        assertTrue(names.toString(), "images/att_bill_1.jpg" in names)
    }

    @Test fun theBillEditorOffersCameraAndGallery() {
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { EntryEditScreen(nav, "EXPENSE", "", "", "", "") } }
            }
        }
        rule.waitForIdle()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Photos (bill, receipt, delivery note)"))
        rule.onNodeWithText("Camera").assertExists()
        rule.onNodeWithText("Gallery").assertExists()
    }

    @Test fun theBillShowsItsPhotos() {
        val id = "att_rent_1"
        Photos.file(id).apply { parentFile?.mkdirs() }.writeBytes(ByteArray(10))
        val e = Entry(
            type = EntryType.EXPENSE, storeId = testShop.storeId, paid = Paise.of(500.0), category = "Rent",
            attachments = listOf(id, "att_taken_on_other_phone"),
        )
        rule.runOnUiThread { assertEquals(SaveResult.Ok, testShop.saveEntry(e)) }
        rule.setContent {
            AppTheme {
                val nav = rememberNavController()
                NavHost(nav, "x") { composable("x") { EntryViewScreen(nav, e.id) } }
            }
        }
        rule.waitForIdle()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("On another phone").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("On another phone").assertExists()
    }
}
