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
import androidx.compose.ui.text.input.KeyboardCapitalization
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
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    unfocusedContainerColor = CardGray,
    focusedContainerColor = Color.White,
    unfocusedBorderColor = Hairline,
    focusedBorderColor = Brand,
    focusedLabelColor = Brand,
    cursorColor = Brand,
    unfocusedLabelColor = TextMuted,
)

// Fills the width unless the caller passes its own modifier: every form in the app relies on that default.
@SuppressLint("ModifierParameter")
@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    number: Boolean = false,
    phone: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    trailing: @Composable (() -> Unit)? = null,
    error: String? = null,
    prefix: String? = null,
    /** Opens the keyboard in capitals (codes, prefixes); what is typed is kept as typed. */
    capitals: Boolean = false,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, modifier = modifier,
        singleLine = singleLine, minLines = minLines,
        keyboardOptions = KeyboardOptions(
            keyboardType = when {
                number -> KeyboardType.Decimal
                phone -> KeyboardType.Phone
                else -> KeyboardType.Text
            },
            capitalization = if (capitals) KeyboardCapitalization.Characters else KeyboardCapitalization.None,
        ),
        trailingIcon = trailing, isError = error != null,
        supportingText = error?.let { { Text(it) } },
        prefix = prefix?.let { { Text(it) } },
        shape = RoundedCornerShape(10.dp),
        colors = fieldColors(),
    )
}

/** A read-only field that opens a picker when tapped. */
// Fills the width unless the caller passes its own modifier: every form in the app relies on that default.
@SuppressLint("ModifierParameter")
@Composable
fun PickField(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    Box(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { Icon(Icons.Default.KeyboardArrowDown, null) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            colors = fieldColors(),
        )
        // The tap layer carries the field's name and value so screen readers (TalkBack) can announce it.
        Box(
            Modifier.matchParentSize()
                .semantics { contentDescription = "$label: $value" }
                .clickable(onClick = onClick, role = Role.DropdownList),
        )
    }
}

@Composable
fun SearchBox(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    onScan: (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, placeholder = {
            Text(hint, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }, singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null, tint = TextMuted) },
        trailingIcon = {
            Row {
                if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, t("Clear")) }
                onScan?.let {
                    IconButton(onClick = it) { Icon(Icons.Default.QrCodeScanner, t("Scan barcode"), tint = Brand) }
                }
            }
        },
        shape = CircleShape,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = CardGray,
            focusedContainerColor = Color.White,
            unfocusedBorderColor = Hairline,
            focusedBorderColor = Brand,
            cursorColor = Brand,
        ),
        textStyle = TextStyle(fontSize = 16.sp, color = Ink, fontWeight = FontWeight.Medium),
        modifier = modifier.fillMaxWidth(),
    )
}
