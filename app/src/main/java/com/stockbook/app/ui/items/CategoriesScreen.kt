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

// Categories: add or edit one, and tap a category to add or remove items in it.

@Composable
fun CategoriesScreen(nav: NavController) {
    val app = LocalContext.current.container
    val vm = viewModel { CategoriesViewModel(app.shop, app.items) }
    var add by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<Category?>(null) }
    var del by remember { mutableStateOf<Category?>(null) }
    var assign by remember { mutableStateOf<Category?>(null) }
    val items = vm.shop.storeItems()
    Scaffold(
        topBar = { BackBar(t("Manage categories"), { nav.back() }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = {
                add = true
            }, icon = { Icon(Icons.Default.Add, null) }, text = { Text(t("Add category")) })
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            if (vm.categories.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Default.Category,
                        t("No category added"),
                        t("Group your items, e.g. Grocery, Electronics"),
                    )
                }
            }
            item {
                if (vm.categories.isNotEmpty()) {
                    Text(
                        t("Tap a category to add or remove items in it"),
                        fontSize = 12.sp,
                        color = TextMuted,
                        modifier = Modifier.padding(16.dp, 8.dp),
                    )
                }
            }
            items(vm.categories, key = { it.id }) { c ->
                ListItem(
                    headlineContent = { Text(c.name, fontWeight = FontWeight.Medium) },
                    supportingContent = {
                        Text(items.count { it.categoryId == c.id }.let { n -> tn(n, "{0} item", "{0} items") })
                    },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { rename = c }) { Icon(Icons.Default.Edit, t("Rename")) }
                            IconButton(onClick = { del = c }) { Icon(Icons.Default.Delete, t("Delete")) }
                        }
                    },
                    modifier = Modifier.clickable { assign = c },
                )
                HorizontalDivider()
            }
        }
    }
    if (add) {
        NameDialog(t("Add category"), label = "Category name", onDismiss = {
            add = false
        }) { vm.add(it) }
    }
    rename?.let { c ->
        NameDialog(t("Edit category"), c.name, "Category name", onDismiss = {
            rename = null
        }) { vm.rename(c, it) }
    }
    del?.let { c ->
        ConfirmDialog("Delete ${c.name}?", "Items in this category will not be deleted.", onDismiss = {
            del = null
        }) { vm.delete(c) }
    }
    assign?.let { c -> CategoryItemsDialog(c, items, vm) { assign = null } }
}

/** Tick the items that belong in category [c]; Save moves them in or out. */
@Composable
private fun CategoryItemsDialog(c: Category, items: List<Item>, vm: CategoriesViewModel, onDismiss: () -> Unit) {
    val selected =
        remember(c.id) {
            mutableStateListOf<String>().apply { addAll(items.filter { it.categoryId == c.id }.map { it.id }) }
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Items in {0}", c.name)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(items.sortedBy { it.name.lowercase() }, key = { it.id }) { i ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            if (i.id in
                                selected
                            ) {
                                selected.remove(i.id)
                            } else {
                                selected.add(i.id)
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(i.id in selected, { if (it) selected.add(i.id) else selected.remove(i.id) })
                        Column {
                            Text(i.name)
                            vm.shop.category(i.categoryId)?.takeIf {
                                it.id != c.id
                            }?.let { Text(t("Now in {0}", it.name), fontSize = 11.sp, color = TextMuted) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                items.forEach { i ->
                    val want = i.id in selected
                    vm.setCategory(i, c, want)
                }
                onDismiss()
            }) { Text(t("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
