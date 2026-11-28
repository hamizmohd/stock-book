package com.stockbook.app.data.sync

import com.stockbook.app.data.*
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.repo.EntryRepository
import com.stockbook.app.data.rules.AccessPolicy
import com.stockbook.app.util.Sync
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Connected staff access. Grants are deliberately not backed up or shared by shop sync. */
class StaffWorkspace(
    private val shop: ShopQueries,
    private val entries: EntryRepository,
    private val ownerAllowed: () -> Boolean,
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    data class Grant(
        val id: String,
        val staff: Staff,
        val deviceName: String,
        val storeId: String,
        val code: String,
        val issuedAt: Long,
        var publicKey: String? = null,
    )

    private val grants = linkedMapOf<String, Grant>()
    private val receipts = hashMapOf<String, String>()

    fun list(): List<Grant> {
        check(ownerAllowed()) { "Owner confirmation required" }
        return grants.values.toList()
    }

    fun approve(staffId: String, deviceName: String): Grant {
        check(ownerAllowed() && shop.settings.pin.isNotEmpty()) { "Owner confirmation required" }
        require(deviceName.trim().length in 1..60) { "Enter a device name" }
        val staff = shop.staff.firstOrNull { it.id == staffId } ?: error("Staff member no longer exists")
        require(staff.role != Role.OWNER) { "Choose a staff member" }
        require(grants.size < 20) { "Remove an old device first" }
        return Grant(
            UUID.randomUUID().toString(), staff, deviceName.trim(), shop.storeId,
            Sync.newPairingCode() + Sync.newPairingCode(), now(),
        ).also { grants[it.id] = it }
    }

    fun revoke(id: String) {
        check(ownerAllowed()) { "Owner confirmation required" }
        grants.remove(id)
    }

    /** Re-read staff on every request. Deletion, PIN or role changes invalidate the grant. */
    fun current(id: String): Grant {
        val grant = grants[id] ?: error("Device access has expired or was removed")
        val age = now() - grant.issuedAt
        require(age in 0..(8 * 60 * 60_000L)) { "Device access expired; ask the owner to approve again" }
        require(grant.publicKey != null || age <= 5 * 60_000L) { "Invitation expired" }
        require(
            shop.staff.firstOrNull {
                it.id == grant.staff.id
            } == grant.staff,
        ) { "Staff access changed; ask the owner" }
        require(shop.stores.any { it.id == grant.storeId }) { "Store no longer exists" }
        return grant
    }

    fun bind(id: String, publicKey: String) {
        val grant = current(id)
        require(grant.publicKey == null || grant.publicKey == publicKey) { "This invitation belongs to another device" }
        grant.publicKey = publicKey
    }

    /** Explicit response fields: never serialize Items, Entries, Staff, Accounts or Settings here. */
    fun handle(id: String, publicKey: String, request: JSONObject): JSONObject {
        val grant = current(id)
        require(grant.publicKey == publicKey) { "Device not approved" }
        return when (request.getString("op")) {
            "catalogue" -> catalogue(grant)
            "quote", "sale" -> sale(grant, request)
            else -> error("Operation not permitted")
        }
    }

    private fun catalogue(grant: Grant): JSONObject = JSONObject()
        .put("name", grant.staff.name)
        .put("canSell", AccessPolicy(grant.staff.role).canCreate(EntryType.SALE))
        .put(
            "items",
            JSONArray().apply {
                shop.items.filter { it.storeId == grant.storeId }.forEach { item ->
                    val canSell = AccessPolicy(grant.staff.role).canCreate(EntryType.SALE)
                    val record = JSONObject().put("id", item.id).put("name", item.name).put("unit", item.unit)
                        .put("stock", shop.stockOf(item.id))
                    if (canSell) {
                        record.put("price", item.salePrice)
                            .put("canSell", !item.trackBatch && !item.trackSerial && item.bom.isEmpty())
                    }
                    put(record)
                }
            },
        )

    private fun sale(grant: Grant, request: JSONObject): JSONObject {
        require(AccessPolicy(grant.staff.role).canCreate(EntryType.SALE)) { "Your role cannot create sales" }
        val requestId = UUID.fromString(request.getString("requestId")).toString()
        val entryId = "staff-${grant.id}-$requestId"
        receipts[entryId]?.let { return JSONObject(it) }
        shop.entries.firstOrNull { it.id == entryId }?.let { return receipt(it) }
        val lines = saleLines(grant, request)
        val base = Entry(
            id = entryId, storeId = grant.storeId, lines = lines, createdBy = grant.staff.name,
            createdById = grant.staff.id,
        )
        val draft = if (shop.settings.roundOff) {
            base.copy(roundOff = Paise.of(kotlin.math.round(base.rawTotal.rupees()) - base.rawTotal.rupees()))
        } else {
            base
        }
        require(draft.billTotal.v >= 0) { "Invalid total" }
        if (request.getString("op") == "quote") return JSONObject().put("totalPaise", draft.billTotal.v)
        require(request.getLong("totalPaise") == draft.billTotal.v) { "Prices changed; review the total again" }
        val bill = entries.numbered(draft.copy(paid = draft.billTotal))
        val validation = BillRules.check(shop, shop.settings, bill, null, null, isOwner = false)
        require(validation == BillRules.Result.Ok) {
            (validation as? BillRules.Result.Stop)?.message ?: "Ask the owner to review this sale"
        }
        check(entries.save(bill) == SaveResult.Ok) { "Owner phone cannot save the sale right now" }
        return receipt(bill).also { receipts[entryId] = it.toString() }
    }

    private fun saleLines(grant: Grant, request: JSONObject): List<EntryLine> {
        val cart = request.getJSONArray("lines")
        require(cart.length() in 1..100) { "Choose between 1 and 100 items" }
        val used = HashSet<String>()
        return (0 until cart.length()).map { index ->
            val line = cart.getJSONObject(index)
            val itemId = line.getString("itemId")
            require(used.add(itemId)) { "An item appears twice" }
            val item = shop.items.firstOrNull { it.id == itemId && it.storeId == grant.storeId }
                ?: error("Item no longer available")
            require(!item.trackBatch && !item.trackSerial && item.bom.isEmpty()) {
                "Ask the owner to bill tracked items"
            }
            val qty = line.getDouble("qty")
            require(qty.isFinite() && qty > 0 && qty <= 1_000_000) { "Invalid quantity" }
            require(qty <= shop.stockOf(item.id)) { "Not enough stock for ${item.name}" }
            require(item.salePrice.isFinite() && item.salePrice >= 0 && item.salePrice <= 100_000_000) {
                "Invalid item price"
            }
            require(qty * item.salePrice <= 10_000_000_000.0) { "Line amount is too large" }
            require(item.gst.isFinite() && item.gst in 0.0..100.0 && item.cess.isFinite() && item.cess in 0.0..100.0) {
                "Invalid item tax"
            }
            EntryLine(
                item.id, item.name, qty, item.salePrice,
                if (shop.settings.composition) 0.0 else item.gst,
                item.unit, cess = if (shop.settings.composition) 0.0 else item.cess,
            )
        }
    }

    private fun receipt(entry: Entry): JSONObject = JSONObject().put("bill", entry.numberStr)
        .put("totalPaise", entry.billTotal.v)
}
