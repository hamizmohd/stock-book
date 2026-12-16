package com.stockbook.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.Item
import com.stockbook.app.data.ItemSearch
import com.stockbook.app.data.ReadyItem
import com.stockbook.app.data.ReadyItems
import com.stockbook.app.util.ReadyPick
import com.stockbook.app.util.addReadyItems
import com.stockbook.app.util.num
import com.stockbook.app.util.q
import com.stockbook.app.util.t
import com.stockbook.app.util.tn
import com.stockbook.app.util.toast

// S2: a ready list of what a shop of this kind sells; the owner ticks theirs, adds prices now or later, and saves.

/** What the owner has ticked on the ready list: names, and the sale price typed for each (blank = later). */
private class ReadyListPicks {
    val prices = mutableStateMapOf<String, String>()
    fun ticked(name: String) = name in prices
    fun toggle(name: String) {
        if (prices.remove(name) == null) prices[name] = ""
    }
    fun setAll(names: List<String>, on: Boolean) = names.forEach {
        if (on) prices.putIfAbsent(it, "") else prices.remove(it)
    }
}

@Composable
fun ReadyListScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val list = remember { ReadyItems.forKind(app.shop.settings.shopKind) }
    val here = remember {
        app.shop.items.filter { it.storeId == app.shop.storeId }.mapTo(HashSet()) { it.name.lowercase() }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val picks = remember { ReadyListPicks() }
    val shown = remember(query) {
        if (query.isBlank()) {
            list
        } else {
            ItemSearch.Query(query).let { q ->
                list.filter { q.matches(Item(name = it.name)) }
            }
        }
    }
    Scaffold(
        topBar = { BackBar(t("Ready item list"), { nav.back() }, subtitle = tn(list.size, "{0} item", "{0} items")) },
        bottomBar = {
            Button(
                onClick = {
                    val chosen = list.filter { picks.ticked(it.name) }
                        .map { ReadyPick(it, num(picks.prices[it.name].orEmpty())) }
                    val n = addReadyItems(app.shop, app.items, chosen)
                    toast(ctx, tn(n, "{0} item added", "{0} items added"))
                    nav.back()
                },
                enabled = picks.prices.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(Space.M).height(52.dp),
            ) { Text(tn(picks.prices.size, "Add {0} item", "Add {0} items")) }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = Space.L)) {
            item {
                HowItWorks(
                    "ready-list",
                    "Tick the items you sell. Type a price now (with GST, as you sell it) or leave it for later.",
                    "Each item comes with its unit, HSN code and GST rate. Stock starts at zero.",
                    "Loose grain, flour and dal have no GST; the same packed and labelled has 5%.",
                    modifier = Modifier.padding(Space.L, Space.S),
                )
                Text(
                    t("GST rates as of {0}. Check with your accountant if unsure.", ReadyItems.RATES_AS_OF),
                    Modifier.padding(horizontal = Space.L),
                    style = SbType.Caption,
                    color = TextMuted,
                )
                SearchBox(query, { query = it }, t("Search items"), Modifier.fillMaxWidth().padding(Space.M))
            }
            readyGroups(shown, here, picks)
            if (shown.isEmpty()) {
                item {
                    // Back from the new item comes back here, with what was ticked still ticked.
                    NotOnTheList(query) { nav.navigate(Routes.itemEdit(name = query.trim())) }
                }
            }
        }
    }
}

/** A search that matches nothing on the ready list: says so, and offers the item as a new one of the shop's own. */
@Composable
private fun NotOnTheList(query: String, onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(Space.Xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.M),
    ) {
        Text(t("{0} is not on the ready list", query.trim()), color = TextMuted, textAlign = TextAlign.Center)
        OutlinedButton(onClick = onAdd) { Text(t("Add {0} as a new item", query.trim())) }
    }
}

/** The list in its groups: a heading with "Select all" for the group, then its items. */
private fun LazyListScope.readyGroups(shown: List<ReadyItem>, here: Set<String>, picks: ReadyListPicks) {
    shown.groupBy { it.group }.forEach { (group, inGroup) ->
        val free = inGroup.map { it.name }.filter { it.lowercase() !in here }
        item(key = "g:$group") {
            Row(
                Modifier.fillMaxWidth().padding(start = Space.L, end = Space.S, top = Space.M),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(group, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = Brand)
                if (free.isNotEmpty()) {
                    val all = free.all { picks.ticked(it) }
                    TextButton(onClick = { picks.setAll(free, !all) }) { Text(t(if (all) "Clear" else "Select all")) }
                }
            }
        }
        items(inGroup, key = { it.name }) { r -> ReadyRow(r, r.name.lowercase() in here, picks) }
    }
}

@Composable
private fun ReadyRow(r: ReadyItem, exists: Boolean, picks: ReadyListPicks) {
    val ticked = picks.ticked(r.name)
    Column(
        Modifier.fillMaxWidth().checkRow(ticked, enabled = !exists) {
            picks.toggle(r.name)
        }.padding(horizontal = Space.S),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(ticked, null, enabled = !exists)
            Column(Modifier.weight(1f).padding(vertical = Space.Xs)) {
                Text(r.name)
                Text(
                    if (exists) t("Already added") else "${r.unit} · HSN ${r.hsn} · GST ${r.gst.q()}%",
                    style = SbType.Caption,
                    color = TextMuted,
                )
            }
        }
        if (ticked) {
            Field(
                picks.prices[r.name].orEmpty(),
                { picks.prices[r.name] = it },
                t("Sale price per {0} (optional)", r.unit),
                Modifier.fillMaxWidth().padding(start = Space.Indent, end = Space.S, bottom = Space.S),
                number = true,
            )
        }
    }
}
