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

@Composable
private fun barColors() = TopAppBarDefaults.topAppBarColors(
    containerColor = Surface2,
    scrolledContainerColor = Surface2,
    titleContentColor = Ink,
    navigationIconContentColor = Ink,
    actionIconContentColor = Ink,
)

/**
 * Goes back one screen, but never past the home screen. A screen that is closing can ask to go back a second time
 * (deleting a bill closes the bill screen, and the closing screen then notices its bill is gone; or a quick double
 * tap on Back): without this check the home screen itself was removed and the app showed a blank white page.
 */
fun androidx.navigation.NavController.back() {
    if (previousBackStackEntry != null) popBackStack()
}

@Composable
fun BackBar(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = {
            Column {
                Text(
                    title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    letterSpacing = (-0.3).sp,
                )
                // Two lines, so a store name with a date range isn't cut off.
                subtitle?.let { Text(it, fontSize = 13.sp, color = TextMuted, maxLines = 2, lineHeight = 16.sp) }
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.padding(start = 4.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, t("Back"))
            }
        },
        actions = actions,
        colors = barColors(),
    )
}

@Composable
fun HomeBar(title: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(title = title, actions = actions, colors = barColors())
}

/** The round "Add …" button of a list screen. */
@Composable
internal fun AddFab(label: String, icon: ImageVector, onClick: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        icon = { Icon(icon, null) },
        text = { Text(label) },
        containerColor = Brand,
        contentColor = OnBrand,
        shape = CircleShape,
    )
}
