@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

// The top of the bank reconciliation screen: how it works (before a statement is imported) and the summary after.

/** Four steps from downloading the statement to creating what is missing, shown until a statement is imported. */
@Composable
internal fun RecoHowTo(accountName: String) {
    InfoCard(Modifier.padding(Space.L).fillMaxWidth()) {
        Text(t("Match your bank statement with your books"), fontWeight = FontWeight.Bold, style = SbType.Title)
        Spacer(Modifier.height(Space.Xs))
        listOf(
            "1. In net banking, download the statement for $accountName: PDF, Excel (.xls / .xlsx) or CSV all work.",
            "2. Tap Import statement and pick the file. Check the columns once; the app remembers them for this bank.",
            "3. Lines that match your entries (same amount, within 7 days) are ticked automatically.",
            "4. For the rest, tap a suggestion, or create the missing Payment / Expense / Transfer in one tap.",
        ).forEach {
            Text(it, style = SbType.BodySmall, color = TextMuted, modifier = Modifier.padding(vertical = 2.dp))
        }
    }
}

/**
 * Balance in the books against the statement's closing balance (amber when they differ; "Not in file" when the
 * statement has none), the statement's dates and how many lines matched.
 */
@Composable
internal fun RecoSummary(
    bookBalance: Double,
    bankBalance: Double?,
    period: String,
    lineCount: Int,
    matchedCount: Int,
    allMatched: Boolean,
) {
    Row(Modifier.padding(Space.L), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        StatBox(t("Balance in books"), money(bookBalance), Modifier.weight(1f))
        StatBox(
            t("Balance in bank"),
            bankBalance?.let { money(it) } ?: "Not in file",
            Modifier.weight(1f),
            if (bankBalance != null && abs(bankBalance - bookBalance) > 0.01) Amber else Color.Unspecified,
        )
    }
    Text(
        "Statement $period · $lineCount lines · $matchedCount matched",
        style = SbType.BodySmall,
        color = TextMuted,
        modifier = Modifier.padding(horizontal = Space.Xl),
    )
    if (allMatched) {
        Text(
            t("Everything is matched ✓"),
            color = InGreen,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(Space.Xl, Space.S),
        )
    }
}
