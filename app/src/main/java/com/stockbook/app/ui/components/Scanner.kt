@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.stockbook.app.data.EntryType
import com.stockbook.app.util.Period
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.localToUtcPick
import com.stockbook.app.util.startOfDay
import com.stockbook.app.util.t
import com.stockbook.app.util.utcPickToLocal

/** Returns a function that launches the camera barcode scanner. */
@Composable
fun rememberScanner(onResult: (String) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let(onResult) }
    return {
        launcher.launch(scanOptions(t("Scan item barcode")))
    }
}

private fun scanOptions(prompt: String) =
    ScanOptions().setPrompt(prompt).setBeepEnabled(true).setOrientationLocked(false)

/**
 * Batch scan (backlog 15): the camera opens again after every barcode until Back is pressed, so a whole delivery
 * or shelf is scanned in one go. [onScan] gets the code and `next`, and calls `next` to open the camera for the
 * next one (at once, or after asking the quantity). The prompt says how many have been scanned so far.
 */
@Composable
fun rememberBatchScanner(onScan: (code: String, next: () -> Unit) -> Unit): () -> Unit {
    var count by remember { mutableIntStateOf(0) }
    lateinit var launch: () -> Unit
    val launcher = rememberLauncherForActivityResult(ScanContract()) { r ->
        val code = r.contents ?: return@rememberLauncherForActivityResult // Back: the batch is done
        count++
        onScan(code) { launch() }
    }
    launch = {
        launcher.launch(
            scanOptions(
                if (count == 0) {
                    t("Scan item barcode")
                } else {
                    t("{0} scanned. Scan the next one, or press Back when done.", count.toString())
                },
            ),
        )
    }
    return {
        count = 0
        launch()
    }
}
