@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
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
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String = "Delete",
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(title), fontWeight = FontWeight.Bold) },
        text = { Text(t(text), color = TextMuted) },
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onDismiss()
            }) { Text(t(confirm), color = OutRed, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel"), color = Ink) } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp),
    )
}

@Composable
fun DatePick(initial: Long, onDismiss: () -> Unit, restrictPast: Boolean = false, onPick: (Long) -> Unit) {
    val today = localToUtcPick(System.currentTimeMillis())
    val state = rememberDatePickerState(
        initialSelectedDateMillis = localToUtcPick(initial),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = !restrictPast || utcTimeMillis >= today
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(utcPickToLocal(it, initial)) }
                onDismiss()
            }) { Text(t("OK")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    ) { DatePicker(state) }
}

/** Searchable single-choice list dialog. */
@Composable
fun <T> PickerDialog(
    title: String,
    options: List<T>,
    label: (T) -> String,
    sub: (T) -> String = { "" },
    onDismiss: () -> Unit,
    onAddNew: (() -> Unit)? = null,
    addLabel: String = "Add New",
    onPick: (T) -> Unit,
) {
    var q by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp),
        text = {
            Column {
                if (options.size > 6) SearchBox(q, { q = it }, t("Search"))
                onAddNew?.let {
                    TextButton(onClick = {
                        onDismiss()
                        it()
                    }) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(4.dp))
                        Text(t(addLabel))
                    }
                }
                val filtered = options.filter {
                    q.isBlank() || label(it).contains(q, true) || sub(it).contains(q, true)
                }
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(filtered) { o ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                onPick(o)
                                onDismiss()
                            }
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                        ) {
                            Text(label(o), fontWeight = FontWeight.SemiBold, color = Ink)
                            val s = sub(o)
                            if (s.isNotEmpty()) Text(s, fontSize = 13.sp, color = TextMuted)
                        }
                        HorizontalDivider(color = Hairline)
                    }
                }
                if (filtered.isEmpty()) Text(t("Nothing found"), color = TextMuted, modifier = Modifier.padding(8.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t("Close")) } },
    )
}

@Composable
fun MenuButton(content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, t("More")) }
        DropdownMenu(expanded = open, onDismissRequest = {
            open = false
        }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(12.dp)) {
            content { open = false }
        }
    }
}

/**
 * Asks "Discard changes?" when the person goes back from a form they changed. Catches the phone's Back; call the
 * returned function from the screen's own back arrow. [onLeave] leaves the screen.
 */
@Composable
fun discardGuard(changed: Boolean, text: String = t("What you typed will be lost."), onLeave: () -> Unit): () -> Unit {
    var asking by remember { mutableStateOf(false) }
    BackHandler(enabled = changed) { asking = true }
    if (asking) {
        ConfirmDialog(t("Discard changes?"), text, t("Discard"), onDismiss = { asking = false }) {
            asking = false
            onLeave()
        }
    }
    return { if (changed) asking = true else onLeave() }
}

/** "More details ›" / "Fewer details" under the short part of a form. */
@Composable
fun MoreDetailsButton(open: Boolean, onToggle: () -> Unit) {
    TextButton(onClick = onToggle) {
        Text(if (open) t("Fewer details") else t("More details") + " ›", fontWeight = FontWeight.SemiBold)
    }
}
