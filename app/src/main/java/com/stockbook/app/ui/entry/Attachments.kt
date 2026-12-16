package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.stockbook.app.data.newId
import com.stockbook.app.util.Photos
import com.stockbook.app.util.openFile
import com.stockbook.app.util.t
import com.stockbook.app.util.toast
import java.io.File

/** Photos a bill can keep at most. */
internal const val MAX_ATTACHMENTS = 5

/**
 * Photos kept with a bill or expense (a supplier's invoice, a receipt), in the bill editor: thumbnails with a remove
 * button, and Camera / Gallery to add one. They are kept, shrunk, in the photos folder, so backups include them.
 */
@Composable
internal fun AttachmentPicker(entryId: String, photos: List<String>, onChange: (List<String>) -> Unit) {
    val ctx = LocalContext.current
    var camUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var adding by remember { mutableStateOf(false) }
    val added by rememberUpdatedState { id: String -> onChange(photos + id) }
    fun keep(uri: android.net.Uri) {
        val id = "att_${entryId}_${newId().take(8)}"
        adding = true
        keepPhoto(ctx, id, uri) { kept ->
            adding = false
            if (kept) added(id) else toast(ctx, t("Could not use this photo"))
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(::keep)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        camUri?.takeIf { ok }?.let(::keep)
    }
    Text(t("Photos (bill, receipt, delivery note)"), style = SbType.BodySmall, color = TextMuted)
    if (photos.isNotEmpty()) {
        Thumbnails(photos, onRemove = { id -> onChange(photos - id) })
    }
    if (adding) {
        CircularProgressIndicator(Modifier.padding(Space.S).size(24.dp), strokeWidth = 2.dp)
    } else if (photos.size < MAX_ATTACHMENTS) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            OutlinedButton(onClick = {
                runCatching {
                    FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", File(ctx.cacheDir, "camera_tmp.jpg"))
                }.onSuccess {
                    camUri = it
                    camera.launch(it)
                }.onFailure { toast(ctx, t("Camera not available, use Gallery")) }
            }) {
                Icon(Icons.Default.PhotoCamera, null, Modifier.size(18.dp))
                Spacer(Modifier.width(Space.Xs))
                Text(t("Camera"))
            }
            OutlinedButton(onClick = {
                gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) {
                Icon(Icons.Default.Image, null, Modifier.size(18.dp))
                Spacer(Modifier.width(Space.Xs))
                Text(t("Gallery"))
            }
        }
    }
}

/**
 * A bill's photos as thumbnails; tapping one opens it full size. A photo taken on another phone isn't on this one
 * (photos stay on the phone, and in its backups), so it shows as a placeholder.
 */
@Composable
internal fun Thumbnails(photos: List<String>, onRemove: ((String) -> Unit)? = null) {
    val ctx = LocalContext.current
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        photos.forEach { id ->
            val photo = rememberPhotoPreview(id, 300)
            val bmp = photo.bitmap
            Box(
                Modifier.size(84.dp).clip(Corners.Small).background(CardGray)
                    .clickable(enabled = bmp != null) { openPhoto(ctx, id) },
                contentAlignment = Alignment.Center,
            ) {
                if (bmp != null) {
                    Image(bmp, t("Photo"), Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    Text(
                        t(if (photo.loading) "Photo" else "On another phone"),
                        style = SbType.Caption,
                        color = TextMuted,
                        modifier = Modifier.padding(Space.Xs),
                    )
                }
                if (onRemove != null) {
                    IconButton(onClick = { onRemove(id) }, Modifier.align(Alignment.TopEnd).size(28.dp)) {
                        Icon(Icons.Default.Cancel, t("Remove"), tint = OutRed)
                    }
                }
            }
        }
    }
}

/** Opens a bill's photo full size in the phone's viewer (a copy in the share folder). */
private fun openPhoto(ctx: android.content.Context, id: String) {
    val src = Photos.file(id)
    if (!src.exists()) return
    val f = File(File(ctx.cacheDir, "share").apply { mkdirs() }, "$id.jpg")
    src.copyTo(f, overwrite = true)
    openFile(ctx, f, "image/jpeg")
}
