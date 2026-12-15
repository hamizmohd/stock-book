package com.stockbook.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.stockbook.app.container
import com.stockbook.app.util.Photos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Small, bounded thumbnails survive scrolling out of view; file reads and decoding run off Main. */
private object PhotoThumbnails {
    val worker = Dispatchers.IO.limitedParallelism(2)
    val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
}

/**
 * Keeps the picked or taken picture [uri] under [key]: a camera's photo takes up to a second to turn and shrink, so
 * that runs off the main thread. [done] then tells on the main thread whether it could be used.
 */
internal fun keepPhoto(ctx: Context, key: String, uri: Uri, done: (Boolean) -> Unit) {
    val app = ctx.container
    val from = ctx.applicationContext
    val to = Photos.file(key) // of the business that is open now, even if another is opened meanwhile
    app.appScope.launch {
        val kept = withContext(PhotoThumbnails.worker) { Photos.save(from, to, uri) }
        if (kept) Photos.version.intValue++
        done(kept)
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
