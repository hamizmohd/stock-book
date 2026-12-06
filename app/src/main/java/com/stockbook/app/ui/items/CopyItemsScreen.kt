@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import java.io.File

// Copying items from another store into this one: details and prices, no stock; names already here are skipped.

@Composable
fun CopyItemsScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val vm = viewModel { CopyItemsViewModel(app.shop, app.items) }
    val sources = vm.sources
    var src by remember { mutableStateOf(sources.firstOrNull()?.id ?: "") }
    val selected = remember { mutableStateListOf<String>() }
    val list = vm.itemsIn(src)
    val existing = vm.namesHere()
    Scaffold(
        topBar = { BackBar(t("Copy items"), { nav.back() }, subtitle = "Into ${t(vm.shop.currentStore.name)}") },
        bottomBar = {
            Button(
                onClick = {
                    val n = vm.copy(selected)
                    toast(ctx, tn(n, "{0} item copied", "{0} items copied"))
                    nav.back()
                },
                enabled = selected.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp).height(52.dp),
            ) { Text(tn(selected.size, "Copy {0} item", "Copy {0} items")) }
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            Text(t("Copy from store"), Modifier.padding(16.dp, 8.dp), color = TextMuted)
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sources.forEach { s ->
                    FilterChip(selected = src == s.id, onClick = {
                        src = s.id
                        selected.clear()
                    }, label = { Text(s.name) })
                }
            }
            HowItWorks(
                "copy-items",
                "Copy items from another store into this one, with their prices and details.",
                "Copied items start with 0 stock; items this store already has are skipped.",
                modifier = Modifier.padding(16.dp, 8.dp),
            )
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val copyable = list.filter { it.name.lowercase() !in existing }
                Checkbox(copyable.isNotEmpty() && selected.size == copyable.size, { c ->
                    selected.clear()
                    if (c) selected.addAll(copyable.map { it.id })
                })
                Text(t("Select all"))
            }
            LazyColumn {
                items(list, key = { it.id }) { i ->
                    val exists = i.name.lowercase() in existing
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !exists) {
                            if (i.id in
                                selected
                            ) {
                                selected.remove(i.id)
                            } else {
                                selected.add(i.id)
                            }
                        }.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(i.id in selected, {
                            if (it) selected.add(i.id) else selected.remove(i.id)
                        }, enabled = !exists)
                        Column {
                            Text(i.name)
                            if (exists) Text(t("Already added"), fontSize = 11.sp, color = TextMuted)
                        }
                    }
                }
            }
        }
    }
}
