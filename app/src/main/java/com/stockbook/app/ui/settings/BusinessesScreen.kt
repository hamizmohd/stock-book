@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.container
import com.stockbook.app.data.DemoShop
import com.stockbook.app.util.Businesses
import com.stockbook.app.util.t

/**
 * Settings → Businesses: the businesses on this phone, each a shop of its own (data, PIN, backups, sync). Opening
 * another saves this one and starts the app again in that one; a new business starts empty.
 */
@Composable
fun BusinessesScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val activity = LocalActivity.current
    val current = remember { Businesses.current(ctx) }
    var list by remember {
        // The open business's name is its business name now.
        mutableStateOf(
            // The demo shop (S5) shows only while it is open: it is left by "Start my own shop", not from here.
            Businesses.list(ctx).filter { it.id != DemoShop.ID || it.id == current }.map {
                if (it.id == current) it.copy(name = app.data.settings.businessName) else it
            },
        )
    }
    var adding by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf<Businesses.Business?>(null) }
    fun open(id: String) {
        app.switchBusiness(id)
        // Start the screens afresh in the other business (nothing of this one's screens is kept).
        activity?.let {
            it.finish()
            it.startActivity(it.intent)
        }
    }
    Scaffold(topBar = { BackBar(t("Businesses"), { nav.back() }) }) { pad ->
        LazyColumn(
            Modifier.padding(pad).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    t("Each business has its own items, parties, bills, PIN and backups. One is open at a time."),
                    fontSize = 13.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(list, key = { it.id }) { b ->
                InfoCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Storefront, null, tint = Brand)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            b.name.ifBlank {
                                t("Unnamed business")
                            },
                            Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                        )
                        if (b.id == current) {
                            Text(t("Open now"), color = InGreen, fontSize = 13.sp)
                        } else {
                            TextButton(onClick = { opening = b }) { Text(t("Open")) }
                        }
                    }
                }
            }
            item {
                OutlinedButton(onClick = { adding = true }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(6.dp))
                    Text(t("Add a business"))
                }
            }
        }
    }
    if (adding) {
        AddBusinessDialog(onDismiss = { adding = false }) { name ->
            adding = false
            val b = Businesses.add(ctx, name)
            list = list + b
            open(b.id)
        }
    }
    opening?.let { b ->
        ConfirmDialog(
            t("Open {0}?", b.name.ifBlank { t("Unnamed business") }),
            t("This business is saved and closed; the app starts again in the other one."),
            t("Open"),
            onDismiss = { opening = null },
        ) { open(b.id) }
    }
}

/** A new business's name; it starts empty and opens straight away. */
@Composable
private fun AddBusinessDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Add a business")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(name, { name = it.take(60) }, t("Business name *"))
                Text(
                    t("It starts empty and opens now. You can come back here any time."),
                    fontSize = 12.sp,
                    color = TextMuted,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onAdd(name) }) { Text(t("Add and open")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
