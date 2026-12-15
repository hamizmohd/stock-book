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

    /**
     * Copies, rotates upright and shrinks the picked image into [to] (any thread; the caller bumps [version]). Returns
     * false if it can't be read.
     */
    fun save(ctx: Context, to: File, uri: Uri): Boolean = runCatching {
        fun open() = ctx.contentResolver.openInputStream(uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1000) sample *= 2
        val bmp = open()?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return false
        val rotation = runCatching { open()?.use(::rotationOf) }.getOrNull() ?: 0f
        val upright = if (rotation != 0f) {
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation) }, true)
        } else {
            bmp
        }
        write(to, upright, quality = 88)
    }.getOrDefault(false)

    /**
     * Saves a picture made in the app (a drawn signature) under [key], on white like the rest; at a high JPEG
     * quality, as thin lines need sharp edges.
     */
    fun save(key: String, bmp: Bitmap): Boolean =
        runCatching { write(file(key), bmp, quality = 97) }.getOrDefault(false).also { if (it) version.intValue++ }

    /** How far a photo must turn to stand upright, from the camera's note in it. */
    private fun rotationOf(input: java.io.InputStream): Float =
        when (ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }

    /**
     * Writes [bmp] as the JPEG [to], which holds the old picture until the new one is whole (a backup may be reading
     * it). Transparent PNGs (logos, signatures) would turn black as JPEG: they are put on white first.
     */
    private fun write(to: File, bmp: Bitmap, quality: Int): Boolean {
        val out = createBitmap(bmp.width, bmp.height).also {
            android.graphics.Canvas(it).apply {
                drawColor(android.graphics.Color.WHITE)
                drawBitmap(bmp, 0f, 0f, null)
            }
        }
        to.parentFile?.mkdirs()
        val half = File(to.path + ".new")
        val whole = half.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, quality, it) } &&
            (half.renameTo(to) || (to.delete() && half.renameTo(to)))
        if (!whole) half.delete()
        return whole
    }

    /** Loads a small version for lists (null if the item has no photo). */
    fun load(itemId: String, maxPx: Int): Bitmap? = load(file(itemId), maxPx)

    /** A captured file keeps a background decode tied to its business even if the owner switches meanwhile. */
    fun load(f: File, maxPx: Int): Bitmap? {
        if (!f.exists()) return null
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, b)
        var s = 1
        while (maxOf(b.outWidth, b.outHeight) / (s * 2) >= maxPx) s *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }
}
