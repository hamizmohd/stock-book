package com.stockbook.app

import android.os.Looper
import com.stockbook.app.data.*
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.data.sync.StaffLinkClient
import com.stockbook.app.data.sync.StaffLinkServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.atomic.AtomicReference

/**
 * Linked staff phones end to end (docs/STAFF_PHONES.md): the owner phone ([testShop]) and a staff phone (a second
 * shop in memory) over a real encrypted connection. The phone joins once, stays linked, syncs both ways, can't change
 * what its role doesn't allow, gets a new copy when the role changes, and wipes its copy when removed.
 */
@RunWith(RobolectricTestRunner::class)
class StaffLinkTest {
    private val port = 47_700 + (System.nanoTime() % 200).toInt()
    private var ownerAllowed = true
    private var time = 0L
    private lateinit var server: StaffLinkServer
    private lateinit var phone: ShopData
    private lateinit var client: StaffLinkClient
    private lateinit var ravi: Staff
    private lateinit var rice: Item

    @Before fun setup() {
        testShop.session.lock()
        // Stored like on a phone, so every change gets its time-stamp (what sync sends next).
        testShop.reopen(MemoryShopStorage())
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings { it.copy(pin = "1234", businessName = "Gupta Mart", billColor = 0x1A56DB) }
        ravi = Staff(name = "Ravi", pin = "5790", role = Role.SALES)
        testShop.staffRepo.save(ravi)
        testShop.staffRepo.save(Staff(name = "Asha", pin = "1111", role = Role.ADMIN))
        rice = Item(
            storeId = testShop.storeId, name = "Rice", salePrice = 100.0, purchasePrice = 42.0, openingStock = 10.0,
        )
        testShop.saveItem(rice)
        server = StaffLinkServer(testShop, { ownerAllowed }, { time }, port).also { runBlocking { it.start() } }
        phone = ShopData().apply {
            reopen(MemoryShopStorage())
            session.staffRecords = { staff }
            session.linkedStaffId = { settings.staffLink?.staffId }
        }
        client = StaffLinkClient(phone)
    }

    @After fun teardown() = server.stop()

    private fun <T> background(f: suspend () -> T): Result<T> {
        val result = AtomicReference<Result<T>>()
        val worker = Thread { result.set(runCatching { runBlocking { f() } }) }.apply { start() }
        val until = System.currentTimeMillis() + 30_000
        while (worker.isAlive && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        return result.get() ?: error("Timed out")
    }

    private fun join(): StaffLinkServer.Invite {
        val invite = server.approve(ravi.id, "Counter phone")
        background { client.join("127.0.0.1", invite.text, port) }.getOrThrow()
        return invite
    }

    private fun sync() = background { client.syncNow(port) }.getOrThrow()

    private fun phoneSale(qty: Double) = Entry(
        type = EntryType.SALE, storeId = rice.storeId, createdBy = ravi.name, createdById = ravi.id,
        lines = listOf(EntryLine(rice.id, rice.name, qty, 100.0, 0.0, rice.unit)), paid = Paise.of(qty * 100),
    )

    @Test fun aStaffPhoneOnAnOlderVersionIsToldToUpdate() {
        val reply = java.net.Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 10_000
            val out = java.io.DataOutputStream(s.getOutputStream())
            val hello = JSONObject().put("magic", "SB-STAFF-2").put("pub", "").toString().toByteArray()
            out.writeInt(hello.size)
            out.write(hello)
            out.flush()
            val inp = java.io.DataInputStream(s.getInputStream())
            String(ByteArray(inp.readInt()).also { inp.readFully(it) })
        }
        assertEquals(com.stockbook.app.util.Sync.UPDATE_BOTH, JSONObject(reply).getString("error"))
    }

    @Test fun linkingNeedsTheOwnerAndAnOwnerPin() {
        ownerAllowed = false
        assertTrue(runCatching { server.approve(ravi.id, "Phone") }.isFailure)
        ownerAllowed = true
        testShop.updateSettings { it.copy(pin = "") }
        assertTrue(runCatching { server.approve(ravi.id, "Phone") }.isFailure)
    }

    @Test fun aLinkedPhoneGetsItsRolesCopyAndIsAlwaysThatStaffMember() {
        val invite = join()
        assertEquals(1, testShop.settings.linkedDevices.count { it.linked })
        // The copy: items without purchase prices, only Ravi's own staff record, the bill settings but no owner PIN.
        assertEquals(0.0, phone.items.single().purchasePrice, 0.0)
        assertEquals(100.0, phone.items.single().salePrice, 0.0)
        assertEquals(listOf("Ravi"), phone.staff.map { it.name })
        assertEquals("Gupta Mart", phone.settings.businessName)
        assertEquals(0x1A56DB, phone.settings.billColor)
        assertEquals("", phone.settings.pin)
        // Its bills are numbered in its own short series, from the phone's name.
        assertEquals("COU", phone.settings.staffLink!!.series)
        assertEquals("COU", testShop.settings.linkedDevices.single().series)
        assertTrue(phone.settings.linkedDevices.isEmpty())
        // The phone is Ravi, and never the owner, whoever is signed in.
        assertEquals(Role.SALES, phone.session.role)
        phone.session.user = null
        assertFalse(phone.session.isOwner)
        // The invitation works once.
        assertTrue(background { StaffLinkClient(ShopData()).join("127.0.0.1", invite.text, port) }.isFailure)
    }

    @Test fun anInvitationExpiresAfterFiveMinutes() {
        val invite = server.approve(ravi.id, "Late phone")
        time += StaffLinkServer.INVITE_MS + 1
        assertTrue(background { client.join("127.0.0.1", invite.text, port) }.isFailure)
        assertNull(phone.settings.staffLink)
    }

    @Test fun salesComeToTheOwnerAndTheOwnersChangesGoToThePhone() {
        join()
        assertEquals(SaveResult.Ok, phone.saveEntry(phoneSale(2.0)))
        sync()
        val sale = testShop.entries.single { it.type == EntryType.SALE }
        assertEquals(ravi.id, sale.createdById)
        assertEquals("the staff phone's own short series", "S-COU/1", sale.numberStr)
        assertEquals(8.0, testShop.stockOf(rice.id), 0.0)
        testShop.saveItem(Item(storeId = rice.storeId, name = "Sugar", salePrice = 45.0, purchasePrice = 30.0))
        sync()
        val sugar = phone.items.single { it.name == "Sugar" }
        assertEquals(0.0, sugar.purchasePrice, 0.0)
        assertEquals(8.0, phone.stockOf(rice.id), 0.0)
        // Still linked after the owner phone restarts its server (approval lasts until removed).
        server.stop()
        server = StaffLinkServer(testShop, { ownerAllowed }, { time }, port).also { runBlocking { it.start() } }
        assertEquals(SaveResult.Ok, phone.saveEntry(phoneSale(1.0)))
        sync()
        assertEquals(2, testShop.entries.count { it.type == EntryType.SALE })
    }

    @Test fun changesTheRoleDoesNotAllowAreUndoneOnThePhoneAndNotBouncedAgain() {
        join()
        // A tampered phone sends a new price for Rice (a sales operator can't change items).
        val cheap = phone.items.single().copy(salePrice = 1.0)
        phone.applyChanges(
            JSONObject().put(
                "puts",
                JSONArray().put(JSONObject().put("t", "items").put("at", phone.clock()).put("v", cheap.toJson())),
            )
                .put("dels", JSONArray()),
            false,
        )
        assertEquals(1.0, phone.items.single().salePrice, 0.0)
        sync()
        assertEquals(100.0, testShop.items.single().salePrice, 0.0)
        assertEquals("undone on the phone", 100.0, phone.items.single().salePrice, 0.0)
        val stamp = testShop.localStamp("items", rice.id)
        sync()
        sync()
        assertEquals("the phone offering it back isn't refused again", stamp, testShop.localStamp("items", rice.id))
    }

    @Test fun aNewRoleGetsANewCopy() {
        join()
        testShop.staffRepo.save(testShop.staff.first { it.id == ravi.id }.copy(role = Role.ADMIN))
        sync()
        assertEquals(Role.ADMIN, phone.session.role)
        assertEquals("an admin sees purchase prices", 42.0, phone.items.single().purchasePrice, 0.0)
    }

    @Test fun aRemovedPhoneWipesItsCopyAndAWrongSecretGetsNothing() {
        join()
        assertEquals(SaveResult.Ok, phone.saveEntry(phoneSale(1.0)))
        sync()
        val stolen = phone.settings.staffLink!!
        phone.updateSettings { it.copy(staffLink = stolen.copy(secret = "WRONGWRONGWRONGWRONGWRONGWRONG")) }
        assertTrue(background { client.syncNow(port) }.isFailure)
        phone.updateSettings { it.copy(staffLink = stolen) }
        server.remove(testShop.settings.linkedDevices.single().id)
        sync()
        assertTrue(client.removed)
        assertNull(phone.settings.staffLink)
        assertTrue(phone.items.isEmpty() && phone.entries.isEmpty() && phone.staff.isEmpty())
        assertEquals("the owner keeps the bill", 1, testShop.entries.count { it.type == EntryType.SALE })
    }

    @Test fun deletingTheStaffMemberAlsoWipesTheirPhone() {
        join()
        testShop.staffRepo.delete(ravi.id)
        sync()
        assertTrue(client.removed)
        assertTrue(phone.items.isEmpty())
    }
}
