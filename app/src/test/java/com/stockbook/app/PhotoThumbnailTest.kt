package com.stockbook.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import com.stockbook.app.ui.rememberPhoto
import com.stockbook.app.util.Photos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** A shared item ID must not reuse another business's cached image, even while the new decode is pending. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoThumbnailTest {
    @get:Rule val rule = createComposeRule()

    @Test fun changingBusinessNeverDisplaysThePreviousShopsPhoto() {
        val root = Files.createTempDirectory("photo-businesses").toFile()
        val first = File(root, "first").apply { mkdirs() }
        val second = File(root, "second").apply { mkdirs() }
        write(first, Color.RED)
        write(second, Color.GREEN)
        assertEquals(Color.GREEN, Photos.load(File(second, "same.jpg"), 16)!!.getPixel(0, 0))
        val folder = mutableStateOf(first)
        val previousFolder = Photos.folder
        val shown = AtomicInteger(0)
        val wrongShop = AtomicBoolean(false)
        try {
            Photos.folder = { folder.value }
            rule.setContent {
                val bitmap = rememberPhoto("same", 16)
                val color = bitmap?.asAndroidBitmap()?.getPixel(0, 0) ?: 0
                if (folder.value == second && color == Color.RED) wrongShop.set(true)
                shown.set(color)
            }
            rule.waitUntil(10_000) { shown.get() == Color.RED }
            rule.runOnUiThread { folder.value = second }
            rule.waitForIdle()
            assertEquals(File(second, "same.jpg"), Photos.file("same"))
            rule.waitUntil(10_000) { shown.get() == Color.GREEN }
            assertFalse("No old-shop image while the new one is loading", wrongShop.get())
            assertEquals(Color.GREEN, shown.get())
        } finally {
            Photos.folder = previousFolder
        }
    }

    private fun write(dir: File, color: Int) {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        File(dir, "same.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
