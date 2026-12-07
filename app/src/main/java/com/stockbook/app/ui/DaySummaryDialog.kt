package com.stockbook.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockbook.app.container
import com.stockbook.app.util.sendDaySummary
import com.stockbook.app.util.t

/** The closing times offered: 6 pm to 11 pm. */
private val CLOSING_HOURS = 18..23

/** "8 pm" for 20, "12 am" for 0. */
internal fun closingHourLabel(h: Int): String = "${(h + 11) % 12 + 1} ${if (h < 12) "am" else "pm"}"

/**
 * F10: the owner's WhatsApp number for the day-end summary and the shop's closing time. From then, Home on a shop
 * phone offers to send the day's summary; "Send now" sends it at once. A blank number turns the summary off.
 */
@Composable
fun DaySummaryDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.container
    val s = app.settings.current
    var phone by rememberSaveable { mutableStateOf(s.summaryPhone.ifBlank { s.phone }) }
    var hour by rememberSaveable { mutableIntStateOf(s.closingHour) }
    val digits = phone.filter { it.isDigit() }
    val valid = phone.isBlank() || digits.length == 10 || digits.length in 11..15
    fun save() = app.settings.update { it.copy(summaryPhone = phone.trim(), closingHour = hour) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Day-end summary on WhatsApp")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    t("At closing time, Home offers to send today's sales and money to this number on WhatsApp."),
                    fontSize = 14.sp,
                    color = TextMuted,
                )
                Field(
                    phone,
                    { phone = it },
                    t("Owner's WhatsApp number"),
                    phone = true,
                    error = if (valid) null else t("Enter a valid phone number"),
                )
                Text(t("Closing time"), fontSize = 13.sp, color = TextMuted)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CLOSING_HOURS.forEach { h ->
                        FilterChip(selected = hour == h, onClick = { hour = h }, label = { Text(closingHourLabel(h)) })
                    }
                }
                Text(
                    t("Nothing is sent by itself: WhatsApp opens with the message and you tap Send."),
                    fontSize = 12.sp,
                    color = TextMuted,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                save()
                onDismiss()
            }, enabled = valid) { Text(t("Save")) }
        },
        dismissButton = {
            TextButton(onClick = {
                save()
                if (sendDaySummary(ctx, app.shop)) onDismiss()
            }, enabled = valid && digits.isNotEmpty()) { Text(t("Send now")) }
        },
    )
}
