package com.stockbook.app

import android.os.Looper
import com.stockbook.app.data.*
import com.stockbook.app.data.storage.MemoryShopStorage
import com.stockbook.app.util.Sync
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
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * T5 (docs/PLAN_PROGRESS.md): someone on the shop Wi-Fi sending one byte every few seconds held a connection slot for
 * hours (the read timeout limits each read, not the handshake); two such connections stopped every phone syncing.
 * The whole handshake now has one deadline, and the wrong-code memory stays small.
 */
@RunWith(RobolectricTestRunner::class)
class HandshakeDeadlineTest {
    private val port = 48_500 + (System.nanoTime() % 300).toInt()
    private lateinit var phone: ShopData
    private var main: SyncService? = null
    private val slow = ArrayList<Socket>()

    @Before fun setup() {
        testShop.session.lock()
        testShop.reopen(MemoryShopStorage())
        val store = Store(name = "Main Store")
        testShop.restore(
            JSONObject().put("stores", JSONArray().put(store.toJson()))
                .put("items", JSONArray().put(Item(storeId = store.id, name = "Rice").toJson())).toString(),
        )
        testShop.updateSettings { it.copy(syncCode = CODE, currentStoreId = store.id) }
        phone = ShopData().apply { reopen(MemoryShopStorage()) }
    }

    @After fun stop() {
        main?.stopServer()
        slow.forEach { runCatching { it.close() } }
    }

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

    /** A connection that sends its hello one byte at a time, every [everyMs], for as long as it is let. */
    private fun dribble(everyMs: Long) {
        val s = Socket(InetAddress.getLoopbackAddress(), port).also { slow += it }
        thread(isDaemon = true) {
            runCatching {
                val out = s.getOutputStream()
                out.write(byteArrayOf(0, 0, 1, 0)) // a 256-byte hello is on its way…
                repeat(1_000) {
                    out.write('x'.code)
                    out.flush()
                    Thread.sleep(everyMs)
                }
            }
        }
    }

    @Test fun twoSlowConnectionsDontBlockThePhones() {
        main = SyncService(testShop, port, handshakeMs = 700).also { it.startServer() }
        Thread.sleep(300) // the server is listening
        dribble(200)
        dribble(200)
        Thread.sleep(1_500) // past the deadline: both slots are free again
        val r = background { SyncService(phone).syncVia("127.0.0.1", port, CODE) }
        assertTrue("a real phone still syncs: ${r.exceptionOrNull()}", r.isSuccess)
        assertEquals(listOf("Rice"), phone.items.map { it.name })
        // The server hung up: reading gives the end of the stream, or fails because the connection was reset.
        val closed = slow.all { s -> s.isClosed || runCatching { s.getInputStream().read() }.getOrDefault(-1) == -1 }
        assertTrue("the slow connections were closed", closed)
    }

    @Test fun theWrongCodeMemoryStaysSmall() {
        val guards = ConcurrentHashMap<String, Sync.Guard>()
        val locked = Sync.guardFor(guards, "10.0.0.1", now = 0).apply { lockedUntil = Long.MAX_VALUE }
        repeat(1_000) { Sync.guardFor(guards, "10.0.1.$it", now = it + 1L) }
        assertTrue(guards.size <= Sync.MAX_GUARDS)
        assertSame("a running lockout is kept", locked, guards["10.0.0.1"])
        // Full of addresses that all have something to remember: the one seen longest ago goes.
        guards.clear()
        repeat(Sync.MAX_GUARDS) { i -> Sync.guardFor(guards, "a$i", now = i.toLong()).failures = 1 }
        Sync.guardFor(guards, "new", now = 10_000)
        assertEquals(Sync.MAX_GUARDS, guards.size)
        assertFalse(guards.containsKey("a0"))
        assertTrue(guards.containsKey("new"))
    }

    private companion object {
        const val CODE = "ABCDEFGHJK"
    }
}
