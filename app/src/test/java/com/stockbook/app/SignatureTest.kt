package com.stockbook.app

import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.stockbook.app.ui.InkPoint
import com.stockbook.app.ui.SignatureInk
import com.stockbook.app.util.Photos
import com.stockbook.app.util.SIGNATURE
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A signature drawn on the pad: smooth ink, blank space trimmed, saved as the bill's signature. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignatureTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun shop() {
        rule.runOnUiThread {
            testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
            testShop.updateSettings { it.copy(pin = "") }
            testShop.session.user = null
            testShop.session.unlocked = true
            Photos.delete(SIGNATURE)
        }
        rule.waitForIdle()
    }

    @Test fun theInkPictureIsTrimmedAndHasInkWhereItWasDrawn() {
        assertNull("nothing drawn, nothing to save", SignatureInk.toBitmap(emptyList(), Color.BLACK, 6f))
        val stroke = (0..40).map { i -> InkPoint(500f + i * 10f, 900f + (i % 7) * 6f, i * 16L) }
        val bmp = SignatureInk.toBitmap(listOf(stroke), Color.BLACK, 6f)!!
        assertTrue("trimmed to the ink: ${bmp.width} x ${bmp.height}", bmp.width in 400..480 && bmp.height in 36..120)
        val dark = (0 until bmp.width step 2).any { x ->
            (0 until bmp.height).any { y -> Color.red(bmp.getPixel(x, y)) < 100 }
        }
        assertTrue("the stroke is drawn", dark)
        assertTrue("the paper is white", Color.red(bmp.getPixel(1, 1)) > 240)
    }

    private fun click(text: String) {
        val found = rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes()
        if (found.isEmpty()) {
            rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text))
            rule.waitForIdle()
        }
        val target = rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().firstNotNullOf { s ->
            var n: SemanticsNode? = s
            while (n != null && !n.config.contains(SemanticsActions.OnClick)) n = n.parent
            n
        }
        rule.runOnUiThread { target.config[SemanticsActions.OnClick].action!!.invoke() }
        rule.waitForIdle()
    }

    @Test fun aSignatureDrawnInBillSettingsIsSaved() {
        rule.onAllNodesWithText("Settings").filter(hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        click("Bill Settings")
        click("Draw")
        rule.onNodeWithText("Draw your signature").assertExists()
        assertFalse(Photos.has(SIGNATURE))
        // A signature: two strokes across the pad.
        rule.onNodeWithText("Sign above the line").performTouchInput {
            swipe(start = centerLeft + Offset(40f, -300f), end = center, durationMillis = 300)
        }
        rule.onNodeWithText("Sign above the line").performTouchInput {
            swipe(start = center, end = centerRight - Offset(40f, 300f), durationMillis = 200)
        }
        rule.waitForIdle()
        click("Save signature")
        assertTrue("saved as the bill's signature", Photos.has(SIGNATURE))
        assertNotNull(Photos.load(SIGNATURE, 400))
    }
}
