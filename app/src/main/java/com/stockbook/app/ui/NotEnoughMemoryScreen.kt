package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.stockbook.app.util.t

/**
 * Opening the shop ran out of the phone's memory. Nothing was changed and the data is safe on the phone: the app
 * doesn't open an empty shop (new bills would then be saved over the data), it waits for the owner to try again.
 */
@Composable
fun NotEnoughMemoryScreen(retry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Surface2).padding(Space.Xxxl),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Default.Memory, null, tint = Brand, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(Space.L))
        Text(
            t("Not enough memory to open your shop"),
            fontWeight = FontWeight.Bold,
            style = SbType.H2,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Space.S))
        Text(
            t("Your data is safe on this phone and nothing was changed. Close other apps, then try again."),
            textAlign = TextAlign.Center,
            color = TextMuted,
        )
        Spacer(Modifier.height(Space.Xxl))
        Button(onClick = retry, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(t("Try again")) }
    }
}
