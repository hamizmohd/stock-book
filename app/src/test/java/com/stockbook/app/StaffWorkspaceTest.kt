package com.stockbook.app

import android.os.Looper
import com.stockbook.app.data.*
import com.stockbook.app.data.sync.StaffClient
import com.stockbook.app.data.sync.StaffConnection
import com.stockbook.app.data.sync.StaffWorkspace
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class StaffWorkspaceTest {
    private var time = 0L
    private var owner = true
    private lateinit var workspace: StaffWorkspace
    private lateinit var staff: Staff
    private lateinit var item: Item

    @Before fun setup() {
        testShop.session.lock()
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings { it.copy(pin = "1234") }
        staff = Staff(name = "Sales", role = Role.SALES)
        testShop.staffRepo.save(staff)
        item = Item(
            storeId = testShop.storeId, name = "Rice", salePrice = 100.0, purchasePrice = 42.0, openingStock = 10.0,
        )
        testShop.saveItem(item)
        workspace = StaffWorkspace(testShop.queries, testShop.entriesRepo, { owner }, { time })
    }

    private fun grant(): StaffWorkspace.Grant = workspace.approve(staff.id, "Counter phone").also {
        workspace.bind(it.id, "device-key")
    }

    private fun request(op: String = "sale") = JSONObject().put("op", op)
        .put("requestId", UUID.randomUUID().toString()).put("totalPaise", 20_000)
        .put("lines", JSONArray().put(JSONObject().put("itemId", item.id).put("qty", 2)))

    private fun denied(block: () -> Unit) {
        assertTrue(runCatching(block).isFailure)
    }

    @Test fun approvalRequiresOwner() {
        owner = false
        denied { workspace.approve(staff.id, "Phone") }
    }

    @Test fun responseContainsOnlyApprovedFields() {
        val grant = grant()
        val reply = workspace.handle(grant.id, "device-key", JSONObject().put("op", "catalogue"))
        assertEquals(setOf("name", "canSell", "items"), reply.keys().asSequence().toSet())
        assertEquals(
            setOf("id", "name", "unit", "stock", "price", "canSell"),
            reply.getJSONArray("items").getJSONObject(0).keys().asSequence().toSet(),
        )
    }

    @Test fun viewerPhoneDoesNotReceiveSalePrices() {
        val viewer = staff.copy(role = Role.VIEWER)
        testShop.staffRepo.save(viewer)
        val invite = workspace.approve(viewer.id, "Stock phone")
        workspace.bind(invite.id, "viewer-key")
        val reply = workspace.handle(invite.id, "viewer-key", JSONObject().put("op", "catalogue"))
        assertFalse(reply.getBoolean("canSell"))
        assertEquals(
            setOf("id", "name", "unit", "stock"),
            reply.getJSONArray("items").getJSONObject(0).keys().asSequence().toSet(),
        )
    }

    @Test fun revokedAndChangedStaffLoseAccess() {
        val first = grant()
        workspace.revoke(first.id)
        denied { workspace.current(first.id) }
        val second = grant()
        testShop.staffRepo.save(staff.copy(role = Role.VIEWER))
        denied { workspace.current(second.id) }
    }

    @Test fun deletedStaffLoseAccess() {
        val grant = grant()
        testShop.staffRepo.delete(staff.id)
        denied { workspace.current(grant.id) }
    }

    @Test fun invitationAndSessionExpire() {
        val unused = workspace.approve(staff.id, "Unused")
        time = 300_001
        denied { workspace.bind(unused.id, "key") }
        val active = grant()
        time += 8 * 60 * 60_000L + 1
        denied { workspace.current(active.id) }
    }

    @Test fun anotherDeviceCannotReuseInvitation() {
        val grant = grant()
        denied { workspace.bind(grant.id, "another-key") }
        denied { workspace.handle(grant.id, "another-key", request()) }
    }

    @Test fun viewerCannotCreateSaleAndRawSyncIsRejected() {
        testShop.staffRepo.save(staff.copy(role = Role.VIEWER))
        val grant = grant()
        denied { workspace.handle(grant.id, "device-key", request()) }
        denied { workspace.handle(grant.id, "device-key", JSONObject().put("op", "sync")) }
        assertTrue(testShop.entries.isEmpty())
    }

    @Test fun saleUsesOwnerPricesAndRetryIsIdempotent() {
        val grant = grant()
        val request = request().put("price", 1).put("createdBy", "Owner")
        val first = workspace.handle(grant.id, "device-key", request)
        val second = workspace.handle(grant.id, "device-key", request)
        assertEquals(first.toString(), second.toString())
        assertEquals(1, testShop.entries.size)
        assertEquals(20_000L, testShop.entries.single().paid.v)
        assertEquals(staff.name, testShop.entries.single().createdBy)
        assertEquals(8.0, testShop.queries.stockOf(item.id), 0.0)
    }

    @Test fun invalidQuantitiesAndChangedPricesAreRejected() {
        val grant = grant()
        denied { workspace.handle(grant.id, "device-key", request().put("totalPaise", 1)) }
        val invalid = request().put("lines", JSONArray().put(JSONObject().put("itemId", item.id).put("qty", -1)))
        denied { workspace.handle(grant.id, "device-key", invalid) }
        assertTrue(testShop.entries.isEmpty())
    }

    @Test fun encryptedConnectionBindsOneDeviceAndRevocationStopsIt() {
        val grant = workspace.approve(staff.id, "Phone")
        val invitation = "${grant.id}:${grant.code}"
        val connection = StaffConnection(workspace) { testShop.flush() }
        val client = StaffClient()
        val catalogue = JSONObject().put("op", "catalogue")
        runBlocking { connection.start() }
        try {
            assertTrue(background { runBlocking { client.request("127.0.0.1", invitation, catalogue) } }.isSuccess)
            assertTrue(
                background {
                    runBlocking { StaffClient().request("127.0.0.1", invitation, catalogue) }
                }.isFailure,
            )
            workspace.revoke(grant.id)
            assertTrue(background { runBlocking { client.request("127.0.0.1", invitation, catalogue) } }.isFailure)
        } finally {
            runBlocking { connection.stop() }
        }
    }

    private fun <T> background(f: () -> T): Result<T> {
        val result = AtomicReference<Result<T>>()
        val worker = Thread { result.set(runCatching(f)) }.apply { start() }
        val until = System.currentTimeMillis() + 30_000
        while (worker.isAlive && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        return result.get() ?: error("Timed out")
    }
}
