package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockbook.app.container
import com.stockbook.app.util.t

/**
 * P5: "How this works" at the top of an advanced screen: what it is for and what happens to the shop's data, in two
 * to four plain lines. It is open the first time the screen is opened on this phone; "Got it" folds it into one line
 * that opens it again, and the screen remembers that ([com.stockbook.app.data.Settings.helpSeen], under [key]).
 */
@Composable
fun HowItWorks(key: String, vararg lines: String, modifier: Modifier = Modifier) {
    val settings = LocalContext.current.container.settings
    val seen = key in settings.current.helpSeen
    var open by rememberSaveable(key) { mutableStateOf(!seen) }
    if (!open) {
        TextButton(onClick = { open = true }, modifier) {
            Icon(Icons.AutoMirrored.Outlined.HelpOutline, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(t("How this works"))
        }
        return
    }
    Column(
        modifier.fillMaxWidth().background(BrandSoft, RoundedCornerShape(12.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Lightbulb, null, tint = BrandDark, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                t("How this works"),
                Modifier.semantics { heading() },
                color = BrandDark,
                fontWeight = FontWeight.Bold,
            )
        }
        lines.forEach { line ->
            Row {
                Text("•", Modifier.width(16.dp), color = BrandDark, fontSize = 14.sp)
                Text(t(line), color = BrandDark, fontSize = 14.sp, lineHeight = 20.sp)
            }
        }
        TextButton(
            onClick = {
                open = false
                if (!seen) settings.update { it.copy(helpSeen = it.helpSeen + key) }
            },
            Modifier.align(Alignment.End),
        ) { Text(t("Got it")) }
    }
}
