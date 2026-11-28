package com.stockbook.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stockbook.app.container
import com.stockbook.app.data.sync.StaffClient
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
) {
    fun label(showPrice: Boolean): String = if (showPrice) "$name · $stock $unit · $price" else "$name · $stock $unit"
}

class StaffWorkspaceViewModel : ViewModel() {
    private val client = StaffClient()
    var address by mutableStateOf("")
    var invitation by mutableStateOf("")
    var items by mutableStateOf(emptyList<StaffStock>())
        private set
    var canSell by mutableStateOf(false)
        private set
    var connected by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    var cart by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var quote by mutableStateOf<Long?>(null)
        private set
    private var requestId = UUID.randomUUID().toString()
    private var uncertain = false

    init {
        viewModelScope.launch {
            while (isActive) {
                delay(5_000)
                if (connected && !busy) refresh()
            }
        }
    }

    fun quantity(id: String, text: String) {
        if (busy || uncertain) return
        cart = cart + (id to text)
        quote = null
        requestId = UUID.randomUUID().toString()
    }

    fun connect() = viewModelScope.launch { refresh() }

    private suspend fun refresh() {
        val reconnecting = !connected
        busy = true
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
                connected = true
                if (!uncertain && (reconnecting || message.isBlank())) {
                    message = "Connected as ${result.getString("name")}"
                }
            }.onFailure {
                connected = false
                items = emptyList()
                canSell = false
                message = "Disconnected or access removed. Reconnect to continue. ${it.message.orEmpty()}"
            }
        busy = false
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
                    message = "Saved bill ${it.getString("bill")}. Paid in cash."
                    uncertain = false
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
    val vm: StaffWorkspaceViewModel = viewModel()
    Scaffold(topBar = { BackBar("Staff workspace", onExit) }) { pad ->
        LazyColumn(Modifier.padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(
                    "Use the owner's invitation. Requires the owner phone on the same Wi-Fi. No shop database is saved here.",
                )
                if (!vm.connected) {
                    Field(vm.address, { vm.address = it }, "Owner phone address")
                    Field(vm.invitation, { vm.invitation = it }, "Invitation")
                    Button(onClick = { vm.connect() }, enabled = !vm.busy) { Text("Connect") }
                }
                Text(vm.message)
                if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (vm.connected && vm.canSell) {
                    Text("Cash sales only. Tracked items and other tasks must be handled on the owner phone.")
                    Button(onClick = {
                        vm.sale(false)
                    }, enabled = !vm.busy && vm.cart.isNotEmpty()) { Text("Calculate total") }
                    vm.quote?.let { total ->
                        Text("Total: ${java.math.BigDecimal.valueOf(total, 2)}")
                        Button(onClick = { vm.sale(true) }, enabled = !vm.busy) { Text("Cash received — save sale") }
                    }
                }
            }
            items(vm.items, key = { it.id }) { item ->
                Column {
                    Text(item.label(vm.canSell))
                    if (vm.canSell && item.sellable) {
                        Field(vm.cart[item.id].orEmpty(), {
                            vm.quantity(item.id, it)
                        }, "Quantity")
                    }
                }
            }
        }
    }
}
