@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.stockbook.app.container
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party
import com.stockbook.app.data.PartyType
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.*
import java.text.SimpleDateFormat
import java.util.Date

internal data class OverdueParty(val party: Party, val amount: Paise, val bills: Int)

/** One row per customer, with only bills past their due date and still unpaid. */
internal fun overduePartyRows(shop: ShopQueries, now: Long = shop.now()): List<OverdueParty> =
    shop.parties.filter { it.type == PartyType.CUSTOMER }.mapNotNull { party ->
        val unpaid = shop.outstandingBills(party).filter { (bill, _) -> bill.dueDate in 1 until startOfDay(now) }
        if (unpaid.isEmpty()) {
            null
        } else {
            OverdueParty(party, Paise(unpaid.sumOf { (_, due) -> Paise.of(due).v }), unpaid.size)
        }
    }.sortedWith(compareByDescending<OverdueParty> { it.amount.v }.thenBy { it.party.name.lowercase() })

internal fun validReminderPhone(phone: String): Boolean {
    val value = phone.trim()
    return value.count(Char::isDigit) in 10..15 && value.matches(Regex("\\+?[0-9][0-9 ()-]*"))
}

@Composable
internal fun OverdueRemindersDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val shop = ctx.container.shop
    val rows = overduePartyRows(shop)
    var missingPhone by remember { mutableStateOf<OverdueParty?>(null) }
    var phone by remember { mutableStateOf("") }

    fun open(row: OverdueParty) {
        val message = t(
            "Hi {0}, this is a reminder that {1} is overdue at {2}. Thank you!",
            row.party.name,
            money(row.amount.rupees()),
            shop.settings.businessName.ifBlank { "Stock Book" },
        )
        if (openWhatsApp(ctx, row.party.phone, message)) {
            ctx.container.parties.save(row.party.copy(lastReminderOpenedAt = System.currentTimeMillis()))
        }
    }

    Dialog(
        onDismissRequest = { if (missingPhone != null) missingPhone = null else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(Modifier.fillMaxSize().background(Surface2).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(Space.S), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (missingPhone != null) missingPhone = null else onDismiss() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, t("Back"))
                }
                Text(t("Remind overdue parties"), fontWeight = FontWeight.Bold)
            }
            Text(
                t("Opening WhatsApp does not confirm the message was sent."),
                Modifier.padding(horizontal = Space.L, vertical = Space.S),
                color = TextMuted,
            )
            val pending = missingPhone
            if (pending != null) {
                Column(Modifier.padding(Space.L), verticalArrangement = Arrangement.spacedBy(Space.M)) {
                    Text(pending.party.name, fontWeight = FontWeight.SemiBold)
                    Field(phone, { phone = it }, t("Phone"), number = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                        OutlinedButton(onClick = { missingPhone = null }) { Text(t("Cancel")) }
                        Button(onClick = {
                            if (!validReminderPhone(phone)) {
                                toast(ctx, t("Enter a valid phone number"))
                            } else {
                                val updated = pending.party.copy(phone = phone.trim())
                                if (ctx.container.parties.save(updated).ok) {
                                    missingPhone = null
                                    open(pending.copy(party = updated))
                                }
                            }
                        }) { Text(t("Save")) }
                    }
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(Space.L),
                    verticalArrangement = Arrangement.spacedBy(Space.S),
                ) {
                    items(rows, key = { it.party.id }) { row ->
                        InfoCard(Modifier.fillMaxWidth()) {
                            Text(row.party.name, fontWeight = FontWeight.SemiBold)
                            Text(t("Outstanding") + " " + money(row.amount.rupees()), color = TextMuted)
                            if (row.party.lastReminderOpenedAt > 0) {
                                val whenOpened = row.party.lastReminderOpenedAt
                                val time = SimpleDateFormat("HH:mm", locale).format(Date(whenOpened))
                                Text(t("Last opened: {0}", "${whenOpened.dateStr()} $time"), color = TextMuted)
                            }
                            Button(onClick = {
                                if (row.party.phone.isBlank()) {
                                    phone = ""
                                    missingPhone = row
                                } else {
                                    open(row)
                                }
                            }) { Text(t("WhatsApp reminder")) }
                        }
                    }
                }
            }
        }
    }
}
