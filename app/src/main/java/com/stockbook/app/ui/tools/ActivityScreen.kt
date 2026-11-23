@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*

// The activity log (who added, changed or deleted bills) and the recycle bin.

private val ACTION_LABELS = mapOf("add" to "Added", "edit" to "Changed", "delete" to "Deleted", "restore" to "Restored")

@Composable
fun ActivityScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { ActivityViewModel(app.shop, app.audit, app.policy) }
    val ui = vm.state
    val tab = ui.tab
    Scaffold(topBar = { BackBar(t("Activity log & recycle bin"), { nav.back() }) }) { pad ->
        Column(Modifier.padding(pad)) {
            PrimaryTabRow(tab) {
                Tab(tab == 0, { vm.onEvent(ActivityEvent.SelectTab(0)) }, text = { Text(t("Activity")) })
                Tab(tab == 1, {
                    vm.onEvent(ActivityEvent.SelectTab(1))
                }, text = { Text(t("Recycle bin ({0})", ui.bin.size)) })
            }
            if (tab == 0) {
                SearchBox(ui.query, { vm.onEvent(ActivityEvent.Search(it)) }, t("Search bill no., staff or item"))
                val list = ui.activity
                LazyColumn {
                    if (list.isEmpty()) item { EmptyState(Icons.Default.History, t("No activity yet")) }
                    items(list, key = { it.id }) { a ->
                        val color = when (a.action) {
                            "delete" -> OutRed
                            "edit" -> Amber
                            "restore" -> InGreen
                            else -> TextMuted
                        }
                        ListItem(
                            headlineContent = { Text(a.summary, maxLines = 3) },
                            supportingContent = { Text("${a.at.dateTimeStr()} · ${a.by}") },
                            leadingContent = { TagBadge(t(ACTION_LABELS[a.action] ?: a.action), color) },
                            modifier = Modifier.clickable(enabled = vm.billExists(a.entryId)) {
                                nav.navigate(Routes.entryView(a.entryId))
                            },
                        )
                    }
                }
            } else {
                val bin = ui.bin
                LazyColumn {
                    item {
                        Text(
                            t("Deleted bills stay here. Restore puts the bill back with its stock and balances."),
                            fontSize = 13.sp,
                            color = TextMuted,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    if (bin.isEmpty()) item { EmptyState(Icons.Default.DeleteOutline, t("Recycle bin is empty")) }
                    items(bin, key = { it.id }) { a ->
                        ListItem(
                            headlineContent = { Text(a.summary) },
                            supportingContent = { Text("${a.at.dateTimeStr()} · ${a.by}") },
                            trailingContent = {
                                if (ui.canRestore) {
                                    TextButton(onClick = {
                                        toast(
                                            ctx,
                                            if (vm.restore(a)) {
                                                t("Restored")
                                            } else {
                                                t("Can't restore: its party or items were deleted")
                                            },
                                        )
                                    }) { Text(t("Restore")) }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
