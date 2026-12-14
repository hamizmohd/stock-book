package com.stockbook.app.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.stockbook.app.util.Photos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Small, bounded thumbnails survive scrolling out of view; file reads and decoding run off Main. */
private object PhotoThumbnails {
    val worker = Dispatchers.IO.limitedParallelism(2)
    val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
}

@Composable
internal fun rememberPhoto(id: String, maxPx: Int): ImageBitmap? = rememberPhotoPreview(id, maxPx).bitmap

internal data class PhotoPreview(val bitmap: ImageBitmap?, val loading: Boolean)

@Composable
internal fun rememberPhotoPreview(id: String, maxPx: Int): PhotoPreview {
    val file = Photos.file(id)
    val cacheKey = "${file.absolutePath}|$maxPx|${Photos.version.intValue}"
    // Reset immediately when the business or photo changes: an old image must never flash in the new shop.
    val image = remember(cacheKey) { mutableStateOf(PhotoThumbnails.cache.get(cacheKey)) }
    val loading = remember(cacheKey) { mutableStateOf(image.value == null) }
    LaunchedEffect(cacheKey) {
        if (image.value == null) {
            image.value = withContext(PhotoThumbnails.worker) {
                PhotoThumbnails.cache.get(cacheKey) ?: Photos.load(file, maxPx)?.also {
                    PhotoThumbnails.cache.put(cacheKey, it)
                }
            }
        }
        loading.value = false
    }
    val bitmap = image.value
    return PhotoPreview(remember(bitmap) { bitmap?.asImageBitmap() }, loading.value)
}
