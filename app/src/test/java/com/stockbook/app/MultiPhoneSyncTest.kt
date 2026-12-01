package com.stockbook.app

import android.os.Looper
import com.stockbook.app.data.*
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.data.sync.HybridClock
import com.stockbook.app.data.sync.StaffLinkClient
import com.stockbook.app.data.sync.StaffLinkServer
import com.stockbook.app.util.SyncService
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
import kotlin.random.Random

/**
 * G4 (docs/PLAN_PROGRESS.md): four phones over real encrypted connections: the owner phone, a phone paired by full
 * shop sync, and two linked staff phones with different roles. Random bills, edits and deletes on all of them and
 * syncs in random order, with clocks that differ. At the end the owner and the full-sync phone agree, every staff
 * phone's bills are the owner's, no bill number is used twice, every number fits in 16 characters, and no staff
 * phone changed anything its role forbids.
 */
@RunWith(RobolectricTestRunner::class)
class MultiPhoneSyncTest {
    private val syncPort = 48_900 + (System.nanoTime() % 200).toInt()
    private val staffPort = syncPort + 300
    private lateinit var shopSync: SyncService
    private lateinit var links: StaffLinkServer
    private lateinit var full: ShopData
    private lateinit var counter: ShopData
    private lateinit var godown: ShopData
    private lateinit var ravi: Staff
    private lateinit var asha: Staff
    private lateinit var rice: Item

    private fun phone(skewMs: Long) = ShopData().apply {
        hybridClock = HybridClock { System.currentTimeMillis() + skewMs }
        reopen(MemoryShopStorage())
        session.staffRecords = { staff }
        session.linkedStaffId = { settings.staffLink?.staffId }
    }

    @Before fun setup() {
        testShop.session.lock()
        testShop.reopen(MemoryShopStorage())
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings { it.copy(pin = "1234", syncCode = CODE, salePrefix = "GM/", yearlyNumbers = true) }
        ravi = Staff(name = "Ravi", pin = "5790", role = Role.SALES).also { testShop.staffRepo.save(it) }
        asha = Staff(name = "Asha", pin = "2468", role = Role.SALES_PURCHASE).also { testShop.staffRepo.save(it) }
        val store = testShop.storeId
        rice = Item(storeId = store, name = "Rice", salePrice = 50.0, purchasePrice = 40.0, openingStock = 1e6)
        testShop.saveItem(rice)
        testShop.session.unlocked = true
        shopSync = SyncService(testShop, syncPort).also { it.startServer() }
        links = StaffLinkServer(testShop, { true }, { 0L }, staffPort).also { runBlocking { it.start() } }
        Thread.sleep(300)
        full = phone(skewMs = 90_000)
        counter = phone(skewMs = -60_000)
        godown = phone(skewMs = 20_000)
        background { SyncService(full).syncVia("127.0.0.1", syncPort, CODE) }.getOrThrow()
        full.updateSettings {
            it.copy(syncPeer = "127.0.0.1", syncCode = CODE, salePrefix = "GM/", yearlyNumbers = true)
        }
        for ((p, s) in listOf(counter to ravi, godown to asha)) {
            val invite = links.approve(s.id, s.name + " phone")
            background { StaffLinkClient(p).join("127.0.0.1", invite.text, staffPort) }.getOrThrow()
            check(p.settings.staffLink != null) { "${s.name}'s phone has no link right after joining" }
        }
    }

    @After fun stop() {
        shopSync.stopServer()
        links.stop()
    }

    private fun <T> background(f: suspend () -> T): Result<T> {
        val result = AtomicReference<Result<T>>()
        val worker = Thread { result.set(runCatching { runBlocking { f() } }) }.apply { start() }
        val until = System.currentTimeMillis() + 60_000
        while (worker.isAlive && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        return result.get() ?: error("Timed out")
    }

    /** One phone syncs with the owner phone (the owner phone itself only answers: nothing to do there). */
    private fun sync(p: ShopData) {
        if (p === testShop) return
        check(p === full || p.settings.staffLink != null) { "a staff phone lost its link" }
        val r = if (p === full) {
            background { SyncService(full).syncVia("127.0.0.1", syncPort, CODE) }
        } else {
            background { StaffLinkClient(p).syncNow(staffPort) }
        }
        r.getOrThrow()
    }

    private fun bill(p: ShopData, type: EntryType, qty: Double, by: Staff?) = Entry(
        type = type,
        storeId = rice.storeId,
        createdBy = by?.name.orEmpty(),
        createdById = by?.id.orEmpty(),
        lines = listOf(EntryLine(rice.id, rice.name, qty, 50.0, 0.0, rice.unit)),
        paid = Paise.of(qty * 50),
    ).let { p.saveEntry(it) }

    @Test fun fourPhonesAgree() {
        val random = Random(2026)
        val phones = listOf(testShop, full, counter, godown)
        fun staffOf(p: ShopData) = when (p) {
            counter -> ravi
            godown -> asha
            else -> null
        }
        repeat(80) {
            val p = phones[random.nextInt(phones.size)]
            val op = random.nextInt(6)
            when (op) {
                0, 1 -> bill(p, EntryType.SALE, 1.0 + random.nextInt(3), staffOf(p))

                // A sales operator's phone may not make purchases: refused there, never reaches the owner.
                2 -> bill(p, EntryType.PURCHASE, 2.0, staffOf(p))

                3 -> p.entries.lastOrNull { it.type == EntryType.SALE }?.let { e ->
                    p.saveEntry(e.copy(lines = e.lines.map { l -> l.copy(qty = l.qty + 1) }))
                }

                4 -> if (p === testShop || p === full) p.entries.randomOrNull(random)?.let { p.deleteEntry(it.id) }

                else -> sync(p)
            }
        }
        // Everyone syncs until nothing is left to send.
        repeat(3) { listOf(full, counter, godown).forEach(::sync) }

        val owner = testShop.entries.associateBy { it.id }
        fun key(e: Entry) = Triple(e.numberStr, e.billTotal, e.lines.map { it.qty })
        val fullPhone = full.entries.associateBy { it.id }.mapValues { key(it.value) }
        assertEquals("the owner and the full-sync phone agree", owner.mapValues { key(it.value) }, fullPhone)
        for ((staffPhone, staff) in listOf(counter to ravi, godown to asha)) {
            // A role that can't see cost gets purchase-side bills with their quantities but no amounts.
            val seesCost = com.stockbook.app.data.rules.AccessPolicy(staff.role).canSeeCost
            staffPhone.entries.forEach { e ->
                val o = owner[e.id]
                assertNotNull("${e.numberStr} on a staff phone is the owner's too", o)
                if (seesCost || e.type.priceKind != PriceKind.PURCHASE) {
                    assertEquals(key(o!!), key(e))
                } else {
                    assertEquals(o!!.numberStr to o.lines.map { it.qty }, e.numberStr to e.lines.map { it.qty })
                }
            }
        }
        val numbers = testShop.entries.map { BillNumbers.financialYear(it.date) + " " + it.numberStr }
        assertEquals("no bill number is used twice", numbers.size, numbers.toSet().size)
        testShop.entries.forEach { assertTrue(it.numberStr, it.numberStr.length <= BillNumbers.MAX_LENGTH) }
        val raviBought = testShop.entries.any { it.type == EntryType.PURCHASE && it.createdById == ravi.id }
        assertFalse("the sales operator never made a purchase", raviBought)
        val makers = testShop.entries.map { it.createdById }.toSet()
        assertTrue("bills came from every phone", makers.containsAll(setOf("", ravi.id, asha.id)))
    }

    private companion object {
        const val CODE = "ABCDEFGHJK"
    }
}
