package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.stockbook.app.container
import com.stockbook.app.data.sync.StaffClient
import com.stockbook.app.data.sync.StaffInvite
import com.stockbook.app.util.money
import com.stockbook.app.util.q
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class StaffStock(
    val id: String,
    val name: String,
    val unit: String,
    val stock: Double,
    val price: Double,
    val sellable: Boolean,
)

class StaffWorkspaceViewModel : ViewModel() {
    private val client = StaffClient()
    var address by mutableStateOf("")
    var invitation by mutableStateOf("")
    var items by mutableStateOf(emptyList<StaffStock>())
        private set
    var canSell by mutableStateOf(false)
        private set
    var staffName by mutableStateOf("")
        private set
    var connected by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    private var refreshing = false
    var message by mutableStateOf("")
        private set
    var cart by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var quote by mutableStateOf<Long?>(null)
        private set
    var lastBill by mutableStateOf("")
        private set
    var retryNeeded by mutableStateOf(false)
        private set
    var search by mutableStateOf("")
    private var requestId = UUID.randomUUID().toString()
    private var uncertain = false

    val selectedCount: Int get() = cart.values.count { it.toDoubleOrNull()?.let { q -> q > 0 && q.isFinite() } == true }
    val canQuote: Boolean get() = selectedCount > 0 && cart.all { (id, text) ->
        text.isBlank() || items.firstOrNull { it.id == id }?.let { item ->
            text.toDoubleOrNull()?.let { it.isFinite() && it > 0 && it <= item.stock } == true
        } == true
    }

    init {
        viewModelScope.launch {
            while (isActive) {
                delay(20_000)
                if (connected && !busy) refresh()
            }
        }
    }

    fun quantity(id: String, text: String) {
        if (busy || uncertain) return
        if (text.count { it == '.' } > 1 || text.any { !it.isDigit() && it != '.' }) return
        cart = cart + (id to text)
        quote = null
        lastBill = ""
        retryNeeded = false
        requestId = UUID.randomUUID().toString()
    }

    fun connect() = viewModelScope.launch { refresh() }

    fun connectFromQr(text: String) {
        runCatching { StaffInvite.decode(text) }
            .onSuccess { (host, code) ->
                address = host
                invitation = code
                connect()
            }.onFailure { message = it.message ?: "Invalid staff QR code" }
    }

    private suspend fun refresh() {
        if (refreshing) return
        refreshing = true
        val reconnecting = !connected
        if (reconnecting) busy = true
        runCatching { client.request(address, invitation, JSONObject().put("op", "catalogue")) }
            .onSuccess { result ->
                val array = result.getJSONArray("items")
                items = (0 until array.length()).map { index ->
                    val item = array.getJSONObject(index)
                    StaffStock(
                        item.getString("id"), item.getString("name"), item.getString("unit"),
                        item.getDouble("stock"), item.optDouble("price", 0.0), item.optBoolean("canSell", false),
                    )
                }
                canSell = result.getBoolean("canSell")
                staffName = result.getString("name")
                connected = true
                if (!uncertain && (reconnecting || message.isBlank())) {
                    message = "Connected as ${result.getString("name")}"
                }
            }.onFailure {
                connected = false
                items = emptyList()
                canSell = false
                staffName = ""
                message = "Disconnected or access removed. Reconnect to continue. ${it.message.orEmpty()}"
            }
        if (reconnecting) busy = false
        refreshing = false
    }

    fun sale(commit: Boolean) {
        if (busy || !connected || !canSell) return
        viewModelScope.launch {
            busy = true
            val payload = JSONObject().put("op", if (commit) "sale" else "quote").put("requestId", requestId)
                .put(
                    "lines",
                    JSONArray().apply {
                        cart.filterValues { it.isNotBlank() }.forEach { (id, qty) ->
                            put(JSONObject().put("itemId", id).put("qty", qty))
                        }
                    },
                )
            if (commit) payload.put("totalPaise", quote)
            runCatching { client.request(address, invitation, payload) }.onSuccess {
                if (commit || it.has("bill")) {
                    lastBill = it.getString("bill")
                    message = "Saved bill $lastBill. Paid in cash."
                    uncertain = false
                    retryNeeded = false
                    cart = emptyMap()
                    quote = null
                    requestId = UUID.randomUUID().toString()
                } else {
                    quote = it.getLong("totalPaise")
                    message = "Review the total, collect cash, then save."
                }
            }.onFailure {
                if (commit) {
                    uncertain = it !is com.stockbook.app.data.sync.StaffRequestRejected
                    retryNeeded = uncertain
                    if (!uncertain) quote = null
                }
                message = if (commit) {
                    "Sale not confirmed. Reconnect and retry this same sale. ${it.message.orEmpty()}"
                } else {
                    it.message ?: "Could not calculate total"
                }
            }
            busy = false
        }
    }
}

@Composable
fun StaffWorkspaceScreen(onExit: () -> Unit) {
    val shop = LocalContext.current.container.shop
    val hasShopRecords = shop.items.isNotEmpty() || shop.entries.isNotEmpty() ||
        shop.parties.isNotEmpty() || shop.staff.isNotEmpty()
    if (hasShopRecords || shop.settings.syncPeer.isNotBlank()) {
        Scaffold(topBar = { BackBar("Staff workspace", onExit) }) { pad ->
            Text(
                "This installation already contains shop data. Use a fresh installation on the staff phone. Staff access cannot remove data copied by full shop sync.",
                Modifier.padding(pad).padding(16.dp),
            )
        }
        return
    }
    // Keep the approved in-memory client when staff briefly leave this screen and return.
    // Android still forgets it when the app process ends, matching the owner's temporary grant.
    val vm: StaffWorkspaceViewModel = viewModel(viewModelStoreOwner = LocalContext.current as ViewModelStoreOwner)
    var showManual by remember { mutableStateOf(false) }
    var confirmSale by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let(vm::connectFromQr)
    }
    val visible = remember(vm.items, vm.search) {
        vm.items.filter { it.name.contains(vm.search.trim(), ignoreCase = true) }
    }
    if (confirmSale) StaffSaleConfirmation(vm) { confirmSale = false }
    Scaffold(
        topBar = { BackBar("Staff workspace", onExit) },
        bottomBar = { if (vm.connected && vm.canSell && page == 0) StaffSaleBar(vm) { confirmSale = true } },
    ) { pad ->
        StaffWorkspaceBody(vm, visible, pad, showManual, { showManual = !showManual }, page, { page = it }) {
            scanner.launch(
                ScanOptions().setPrompt("Scan the owner's staff QR code")
                    .setBeepEnabled(true).setOrientationLocked(false),
            )
        }
    }
}

@Composable
private fun StaffWorkspaceBody(
    vm: StaffWorkspaceViewModel,
    visible: List<StaffStock>,
    pad: PaddingValues,
    showManual: Boolean,
    toggleManual: () -> Unit,
    page: Int,
    selectPage: (Int) -> Unit,
    scan: () -> Unit,
) {
    LazyColumn(
        Modifier.padding(pad).fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { StaffConnectionCard(vm, showManual, toggleManual, scan) }
        if (vm.message.isNotBlank() && !vm.message.startsWith("Connected as ")) {
            item { Text(vm.message, color = if (vm.lastBill.isNotBlank()) InGreen else TextMuted) }
        }
        if (vm.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (vm.connected) {
            if (vm.canSell) item { StaffModeTabs(page, selectPage) }
            item {
                Text(
                    if (vm.canSell && page == 0) "New cash bill" else "Stock",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Field(vm.search, { vm.search = it }, "Search items")
            }
            if (visible.isEmpty()) {
                item {
                    InfoCard(Modifier.fillMaxWidth()) {
                        Text(if (vm.search.isBlank()) "No items available" else "No matching items")
                    }
                }
            }
            items(visible, key = { it.id }) { item -> StaffStockCard(vm, item, page == 0) }
        }
    }
}

@Composable
private fun StaffModeTabs(page: Int, select: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (page == 0) {
            Button(onClick = { select(0) }, modifier = Modifier.weight(1f)) { Text("Billing") }
            OutlinedButton(onClick = { select(1) }, modifier = Modifier.weight(1f)) { Text("Stock") }
        } else {
            OutlinedButton(onClick = { select(0) }, modifier = Modifier.weight(1f)) { Text("Billing") }
            Button(onClick = { select(1) }, modifier = Modifier.weight(1f)) { Text("Stock") }
        }
    }
}

@Composable
private fun StaffConnectionCard(
    vm: StaffWorkspaceViewModel,
    showManual: Boolean,
    toggleManual: () -> Unit,
    scan: () -> Unit,
) {
    InfoCard(Modifier.fillMaxWidth()) {
        Text(
            if (vm.connected) "Connected to owner" else "Connect to your shop",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = if (vm.connected) InGreen else Ink,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (vm.connected) {
                "${vm.staffName} · ${if (vm.canSell) "Stock and cash sales" else "Stock viewing"}"
            } else {
                "Ask the owner for the Wi-Fi address and a fresh invitation."
            },
            color = TextMuted,
        )
        if (!vm.connected) {
            Spacer(Modifier.height(12.dp))
            Button(onClick = scan, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Scan owner's QR code")
            }
            TextButton(onClick = toggleManual) {
                Text(if (showManual) "Hide manual entry" else "Enter details manually")
            }
            if (showManual) {
                Field(vm.address, { vm.address = it }, "Owner phone address")
                Spacer(Modifier.height(8.dp))
                Field(vm.invitation, { vm.invitation = it }, "Invitation")
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { vm.connect() },
                    enabled = !vm.busy && vm.address.isNotBlank() && vm.invitation.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Connect") }
            }
        }
    }
}

@Composable
private fun StaffStockCard(vm: StaffWorkspaceViewModel, item: StaffStock, billing: Boolean) {
    InfoCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${item.stock.q()} ${item.unit} in stock", color = TextMuted)
            }
            if (vm.canSell) Text(money(item.price), fontWeight = FontWeight.Bold, color = Brand)
        }
        if (vm.canSell && billing && item.sellable) {
            Spacer(Modifier.height(8.dp))
            Field(
                vm.cart[item.id].orEmpty(), { vm.quantity(item.id, it) }, "Sale quantity", number = true,
                error = vm.cart[item.id]?.toDoubleOrNull()?.let { q ->
                    if (q > item.stock) "Only ${item.stock.q()} ${item.unit} available" else null
                },
            )
        } else if (vm.canSell && billing) {
            Spacer(Modifier.height(6.dp))
            Text("Ask the owner to bill this item", color = TextMuted)
        }
    }
}

@Composable
private fun StaffSaleBar(vm: StaffWorkspaceViewModel, confirm: () -> Unit) {
    val quotedTotal = vm.quote?.let { money(java.math.BigDecimal.valueOf(it, 2).toDouble()) }
    Surface(Modifier.navigationBarsPadding(), shadowElevation = 8.dp) {
        Button(
            onClick = {
                when {
                    vm.quote == null -> vm.sale(false)
                    vm.retryNeeded -> vm.sale(true)
                    else -> confirm()
                }
            },
            enabled = !vm.busy && (vm.retryNeeded || vm.canQuote),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                when {
                    vm.retryNeeded -> "Retry same sale"
                    quotedTotal != null -> "Save cash sale · $quotedTotal"
                    else -> "Calculate total · ${vm.selectedCount} items"
                },
            )
        }
    }
}

@Composable
private fun StaffSaleConfirmation(vm: StaffWorkspaceViewModel, close: () -> Unit) {
    val quoted = vm.quote ?: return
    val total = money(java.math.BigDecimal.valueOf(quoted, 2).toDouble())
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Record cash sale?") },
        text = {
            Text(
                "${vm.selectedCount} items · $total. " +
                    "Confirm only after receiving cash. The owner phone will save the bill.",
            )
        },
        confirmButton = {
            Button(onClick = {
                close()
                vm.sale(true)
            }) { Text("Cash received · Save") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Review items") } },
    )
}
