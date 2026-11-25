@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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

// Price lists: special rates for some customers, and the editor for one list.

@Composable
fun PriceListsScreen(nav: NavController) {
    val app = LocalContext.current.container
    val vm = viewModel { PriceListsViewModel(app.shop, app.parties) }
    val rows = vm.rows
    var edit by remember { mutableStateOf<PriceList?>(null) }
    var newName by remember { mutableStateOf(false) }

    /** A list just made opens on its customers, to choose who gets it. */
    var fresh by remember { mutableStateOf(false) }
    Scaffold(
        topBar = { BackBar(t("Price lists"), { nav.back() }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { newName = true }, icon = {
                Icon(Icons.Default.Add, null)
            }, text = { Text(t("New price list")) })
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            item {
                Text(
                    t(
                        "Give some customers special rates (e.g. Retailers, Hotels). Set a price list on the party; their bills use these prices.",
                    ),
                    fontSize = 13.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(16.dp),
                )
            }
            if (rows.isEmpty()) item { EmptyState(Icons.Default.Sell, t("No price lists yet")) }
            items(rows, key = { it.list.id }) { row ->
                val pl = row.list
                val users = row.parties
                ListItem(
                    headlineContent = { Text(pl.name, fontWeight = FontWeight.Medium) },
                    supportingContent = { Text(t("{0} items · {1} parties", pl.prices.size, users)) },
                    leadingContent = { Icon(Icons.Default.Sell, null, tint = Brand) },
                    modifier = Modifier.clickable {
                        fresh = false
                        edit = pl
                    },
                )
            }
        }
    }
    if (newName) {
        NameDialog(t("New price list"), label = t("Name (e.g. Retailers)"), onDismiss = { newName = false }) { n ->
            fresh = true
            edit = vm.create(n)
        }
    }
    edit?.let { pl -> PriceListEditor(vm, pl, fresh, onClose = { edit = null }) }
}

@Composable
private fun PriceListEditor(vm: PriceListsViewModel, pl: PriceList, onCustomers: Boolean, onClose: () -> Unit) {
    val prices =
        remember { mutableStateMapOf<String, String>().apply { pl.prices.forEach { (k, v) -> put(k, v.field()) } } }
    var q by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    val items = vm.editorItems(q)
    var tab by remember { mutableIntStateOf(if (onCustomers) 1 else 0) }
    val chosen = remember { mutableStateMapOf<String, Boolean>().apply { vm.members(pl.id).forEach { put(it, true) } } }
    var cq by remember { mutableStateOf("") }
    var addNew by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.White) {
            Scaffold(
                topBar = {
                    BackBar(pl.name, onClose, subtitle = t("Empty = normal sale price")) {
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, t("Delete")) }
                    }
                },
                bottomBar = {
                    Button(onClick = {
                        vm.save(pl, prices.mapValues { num(it.value) }, chosen.filterValues { it }.keys)
                        onClose()
                    }, Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(12.dp).height(52.dp)) {
                        Text(t("Save"))
                    }
                },
            ) { pad ->
                LazyColumn(Modifier.padding(pad)) {
                    item {
                        TabRow(selectedTabIndex = tab, containerColor = Color.White) {
                            Tab(tab == 0, { tab = 0 }, text = { Text(t("Items")) })
                            Tab(tab == 1, { tab = 1 }, text = {
                                Text(t("Customers") + " (${chosen.count { it.value }})")
                            })
                        }
                    }
                    if (tab == 1) {
                        customerRows(vm, pl, cq, { cq = it }, chosen) { addNew = true }
                        return@LazyColumn
                    }
                    item { SearchBox(q, { q = it }, t("Search items")) }
                    items(items, key = { it.id }) { i ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    i.name,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(t("Normal: {0}", money(i.salePrice)), fontSize = 12.sp, color = TextMuted)
                            }
                            Field(prices[i.id] ?: "", {
                                prices[i.id] = it
                            }, t("Price"), Modifier.width(120.dp), number = true, prefix = vm.currency)
                        }
                    }
                }
            }
        }
    }
    if (addNew) {
        NewCustomerDialog(onDismiss = { addNew = false }) { name, phone ->
            chosen[vm.addCustomer(name, phone, pl.id).id] = true
            cq = ""
        }
    }
    if (confirmDelete) {
        ConfirmDialog(t("Delete price list?"), t("Parties using it go back to normal prices."), onDismiss = {
            confirmDelete = false
        }) {
            vm.delete(pl.id)
            onClose()
        }
    }
}

/** The Customers tab: search, add a new customer, and tick who gets this price list. */
private fun LazyListScope.customerRows(
    vm: PriceListsViewModel,
    pl: PriceList,
    query: String,
    onQuery: (String) -> Unit,
    chosen: MutableMap<String, Boolean>,
    onAdd: () -> Unit,
) {
    item { SearchBox(query, onQuery, t("Search customers")) }
    item {
        ListItem(
            headlineContent = { Text(t("Add new customer"), color = Brand, fontWeight = FontWeight.Medium) },
            leadingContent = { Icon(Icons.Default.PersonAdd, null, tint = Brand) },
            modifier = Modifier.clickable(onClick = onAdd),
        )
    }
    items(vm.customers(query), key = { "c" + it.id }) { p ->
        val on = chosen[p.id] == true
        val other = p.priceListId?.takeIf { it != pl.id }?.let { vm.listName(it) }
        val sub = listOfNotNull(p.phone.ifBlank { null }, other?.let { t("Now on {0}", it) }).joinToString(" · ")
        ListItem(
            headlineContent = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingContent = sub.ifBlank { null }?.let { s -> { Text(s, fontSize = 12.sp, color = TextMuted) } },
            trailingContent = { Checkbox(on, { chosen[p.id] = it }) },
            modifier = Modifier.clickable { chosen[p.id] = !on },
        )
    }
}

/** Name and phone for a new customer, added straight onto the price list. */
@Composable
private fun NewCustomerDialog(onDismiss: () -> Unit, onAdd: (name: String, phone: String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Add new customer")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(name, { name = it }, t("Customer name *"))
                Field(phone, { phone = it }, t("Phone"), phone = true)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                onAdd(name.trim(), phone.trim())
                onDismiss()
            }) { Text(t("Add")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
