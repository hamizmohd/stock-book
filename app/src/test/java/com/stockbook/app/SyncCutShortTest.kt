package com.stockbook.app

import android.os.Looper
import com.stockbook.app.data.*
import com.stockbook.app.data.storage.MemoryShopStorage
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
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * The Wi-Fi drops while a big change set is on its way (it now comes in pieces). A new phone's first sync keeps
 * what arrived, never sends its own blank store to the main phone, and the next sync finishes the job; a staff
 * phone's copy is taken whole or not at all.
 */
@RunWith(RobolectricTestRunner::class)
class SyncCutShortTest {
    private val port = 48_100 + (System.nanoTime() % 300).toInt()
    private val items = 3_000
    private lateinit var phone: ShopData
    private lateinit var ravi: Staff

    @Before fun setup() {
        testShop.session.lock()
        testShop.reopen(MemoryShopStorage())
        // Enough items for three pieces: about 1,000 characters each that don't compress away.
        val store = Store(name = "Main Store")
        val random = java.util.Random(7)
        val text = { String(CharArray(1_000) { "abcdefghijklmnopqrstuvwxyz0123456789"[random.nextInt(36)] }) }
        val list = JSONArray().apply {
            repeat(items) { put(Item(storeId = store.id, name = "Item $it", location = text()).toJson()) }
        }
        testShop.restore(JSONObject().put("stores", JSONArray().put(store.toJson())).put("items", list).toString())
        testShop.updateSettings { it.copy(pin = "1234", syncCode = CODE, currentStoreId = store.id) }
        ravi = Staff(name = "Ravi", pin = "5790", role = Role.SALES)
        testShop.staffRepo.save(ravi)
        phone = ShopData().apply {
            reopen(MemoryShopStorage())
            session.staffRecords = { staff }
            session.linkedStaffId = { settings.staffLink?.staffId }
        }
    }

    private val servers = ArrayList<() -> Unit>()

    @After fun stop() = servers.forEach { it() }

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

    /** Passes one connection through to port [to], but hangs up after [cutAfter] bytes from the main phone. */
    private fun cutAfter(to: Int, cutAfter: Int): Int {
        val listener = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        thread {
            listener.use {
                val near = it.accept()
                val far = Socket(InetAddress.getLoopbackAddress(), to)
                thread { runCatching { near.getInputStream().copyTo(far.getOutputStream()) } }
                runCatching {
                    val buf = ByteArray(8_192)
                    var total = 0
                    while (total < cutAfter) {
                        val n = far.getInputStream().read(buf, 0, minOf(buf.size, cutAfter - total))
                        if (n < 0) break
                        near.getOutputStream().write(buf, 0, n)
                        total += n
                    }
                }
                near.close()
                far.close()
            }
        }
        return listener.localPort
    }

    @Test fun aFirstSyncCutShortKeepsWhatArrivedAndTheNextSyncFinishesIt() {
        val main = SyncService(testShop, port)
        servers += main::stopServer
        main.startServer()
        val until = System.currentTimeMillis() + 5_000
        while (!main.serverRunning && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue(main.serverRunning)

        val cut = background { SyncService(phone).syncVia("127.0.0.1", cutAfter(port, 1_000_000), CODE) }
        assertTrue("the sync failed", cut.isFailure)
        val arrived = phone.items.size
        assertTrue("some items arrived, not all: $arrived", arrived in 1 until items)
        assertEquals("the next sync starts from the same mark", 0L, phone.settings.lastSync)
        assertEquals("the phone's own blank store went", testShop.stores.map { it.id }, phone.stores.map { it.id })

        val r = background { SyncService(phone).syncVia("127.0.0.1", port, CODE) }
        assertTrue("then it syncs: ${r.exceptionOrNull()}", r.isSuccess)
        assertEquals(testShop.items.map { it.id }.toSet(), phone.items.map { it.id }.toSet())
        assertEquals(testShop.items.first().location, phone.items.first { it.id == testShop.items.first().id }.location)
        assertEquals("the main phone got no second store", 1, testShop.stores.size)
        assertEquals(items, testShop.items.size)
    }

    @Test fun aStaffCopyCutShortLeavesThePhoneAsItWas() {
        val server = StaffLinkServer(testShop, { true }, { 0L }, port).also { runBlocking { it.start() } }
        servers += server::stop
        val invite = server.approve(ravi.id, "Counter phone")
        val cut = background { StaffLinkClient(phone).join("127.0.0.1", invite.text, cutAfter(port, 1_000_000)) }
        assertTrue("the join failed", cut.isFailure)
        assertNull("not linked", phone.settings.staffLink)
        assertTrue("none of the copy was taken", phone.items.isEmpty())

        val again = server.approve(ravi.id, "Counter phone")
        background { StaffLinkClient(phone).join("127.0.0.1", again.text, port) }.getOrThrow()
        assertEquals(items, phone.items.size)
        assertNotNull(phone.settings.staffLink)
    }

    private companion object {
        const val CODE = "K7M2Q9XW4R"
    }
}
