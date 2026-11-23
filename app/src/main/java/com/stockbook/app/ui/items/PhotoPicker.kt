@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import java.io.File

// The item's photo on its form: take one with the camera or pick one, and remove it.

/** Photo box with Camera / Gallery / Remove for the item form. */
@Composable
internal fun PhotoPicker(itemId: String) {
    val ctx = LocalContext.current
    val v = Photos.version.intValue
    val bmp = remember(itemId, v) { Photos.load(itemId, 600)?.asImageBitmap() }
    var camUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && !Photos.save(ctx, itemId, uri)) toast(ctx, t("Could not use this photo"))
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = camUri
        if (ok && u != null && !Photos.save(ctx, itemId, u)) toast(ctx, t("Could not save the photo"))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(96.dp).clip(RoundedCornerShape(16.dp)).background(CardGray),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(bmp, "Item photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(Icons.Default.AddAPhoto, null, tint = TextMuted, modifier = Modifier.size(32.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            run {
                OutlinedButton(onClick = {
                    runCatching {
                        val f = File(ctx.cacheDir, "camera_tmp.jpg")
                        FileProvider.getUriForFile(ctx, ctx.packageName + ".provider", f)
                    }.onSuccess {
                        camUri = it
                        camera.launch(it)
                    }.onFailure { toast(ctx, t("Camera not available, use Gallery")) }
                }, Modifier.widthIn(min = 150.dp)) {
                    Icon(Icons.Default.PhotoCamera, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("Camera"), maxLines = 1)
                }
                OutlinedButton(onClick = {
                    gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }, Modifier.widthIn(min = 150.dp)) {
                    Icon(Icons.Default.Image, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("Gallery"), maxLines = 1)
                }
            }
            if (bmp != null) TextButton(onClick = { Photos.delete(itemId) }) { Text(t("Remove photo"), color = OutRed) }
        }
    }
}
