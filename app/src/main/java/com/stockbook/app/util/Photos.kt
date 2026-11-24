package com.stockbook.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import java.io.File

/** Item photos live in <app files>/images/<itemId>.jpg, resized to at most 1000 px. */
object Photos {
    /** Bumped whenever a photo changes so screens reload it. */
    val version = mutableIntStateOf(0)

    /** Where the photos are kept (next to the data file); the data layer sets it when it starts. */
    @Volatile var folder: () -> File = { File("images") }

    fun file(itemId: String): File = File(folder(), "$itemId.jpg")
    fun has(itemId: String): Boolean = file(itemId).exists()

    fun delete(itemId: String) {
        file(itemId).delete()
        version.intValue++
    }

    /** Copies, rotates upright and shrinks the picked image. Returns false if it can't be read. */
    fun save(ctx: Context, itemId: String, uri: Uri): Boolean = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1000) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return false
        val rotation = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use {
                when (
                    ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                ) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        val rotated = if (rotation != 0f) {
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation) }, true)
        } else {
            bmp
        }
        // Transparent PNGs (logos, signatures) would turn black as JPEG: put them on white first.
        val upright = createBitmap(rotated.width, rotated.height).also { out ->
            android.graphics.Canvas(out).apply {
                drawColor(android.graphics.Color.WHITE)
                drawBitmap(rotated, 0f, 0f, null)
            }
        }
        folder().mkdirs()
        file(itemId).outputStream().use { upright.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        version.intValue++
        true
    }.getOrDefault(false)

    /** Saves a picture made in the app (a drawn signature) under [key], on white like the rest. */
    fun save(key: String, bmp: Bitmap): Boolean = runCatching {
        val out = createBitmap(bmp.width, bmp.height).also {
            android.graphics.Canvas(it).apply {
                drawColor(android.graphics.Color.WHITE)
                drawBitmap(bmp, 0f, 0f, null)
            }
        }
        folder().mkdirs()
        // Sharp edges on thin lines need a high JPEG quality.
        file(key).outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 97, it) }
        version.intValue++
        true
    }.getOrDefault(false)

    /** Loads a small version for lists (null if the item has no photo). */
    fun load(itemId: String, maxPx: Int): Bitmap? {
        val f = file(itemId)
        if (!f.exists()) return null
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, b)
        var s = 1
        while (maxOf(b.outWidth, b.outHeight) / (s * 2) >= maxPx) s *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }
}
