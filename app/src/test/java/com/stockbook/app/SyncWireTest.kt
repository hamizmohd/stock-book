package com.stockbook.app

import android.os.Looper
import com.stockbook.app.data.*
import com.stockbook.app.util.Sync
import com.stockbook.app.util.SyncService
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPOutputStream

/** Sync over a real socket: wrong codes are refused and rate-limited, a zip bomb is rejected, the right code syncs. */
@RunWith(RobolectricTestRunner::class)
class SyncWireTest {
    /** Sync for the shared test shop, as the app container makes it. */
    private val sync = SyncService(testShop)

    @After fun stop() = sync.stopServer()

    /** Runs [f] on a worker thread while the main thread keeps the app's message loop going. */
    private fun <T> background(f: () -> T): Result<T> {
        val r = AtomicReference<Result<T>>()
        val th = Thread { r.set(runCatching(f)) }.apply { start() }
        val until = System.currentTimeMillis() + 30_000
        while (th.isAlive && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        return r.get() ?: error("timed out")
    }

    private fun startMain(code: String) {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Rice", openingStock = 5.0))
        testShop.updateSettings { it.copy(syncCode = code, syncPeer = "", pinFails = 0, pinLockUntil = 0) }
        sync.startServer()
        val until = System.currentTimeMillis() + 5_000
        while (!sync.serverRunning && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue("server started", sync.serverRunning)
    }

    @Test fun wrongCodeIsRefusedThenLockedOut() {
        startMain("ABCDE23456")
        repeat(5) {
            assertTrue(
                background {
                    runBlocking { sync.syncWith("127.0.0.1", "ZZZZZ99999") }
                }.exceptionOrNull()!!.message!!.contains("wrong code"),
            )
        }
        val locked = background { runBlocking { sync.syncWith("127.0.0.1", "ABCDE23456") } }.exceptionOrNull()
        assertTrue(
            "even the right code waits after 5 wrong ones: $locked",
            locked?.message?.contains("too many") == true,
        )
    }

    /** Opens a raw connection and sends the plain hello with a real key, as a phone would. */
    private fun rawHello(): Socket {
        val sock = Socket("127.0.0.1", Sync.PORT).apply { soTimeout = 5_000 }
        val key = java.security.KeyPairGenerator.getInstance("EC").apply {
            initialize(java.security.spec.ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val hello = JSONObject().put("magic", Sync.MAGIC)
            .put("pub", java.util.Base64.getEncoder().encodeToString(key.public.encoded)).toString().toByteArray()
        val out = DataOutputStream(sock.getOutputStream())
        out.writeInt(hello.size)
        out.write(hello)
        out.flush()
        val inp = java.io.DataInputStream(sock.getInputStream())
        inp.readFully(ByteArray(inp.readInt())) // the main phone's own hello
        return sock
    }

    /** True when the main phone hung up on [sock] (rather than leaving it waiting). */
    private fun hungUp(sock: Socket): Boolean = try {
        sock.getInputStream().read() == -1
    } catch (e: java.net.SocketTimeoutException) {
        false
    } catch (e: java.io.IOException) {
        true // reset by the other end
    }

    @Test fun aHugeMessageBeforeTheCodeIsCheckedEndsTheConnectionAtOnce() {
        startMain("QRSTU34567")
        rawHello().use { sock ->
            // Says 150 MB are coming, before proving the pairing code: the main phone must not wait for (or hold) them.
            DataOutputStream(sock.getOutputStream()).apply {
                writeInt(150_000_000)
                flush()
            }
            // The main phone reads its settings on the main thread, so keep that running while waiting.
            assertTrue("the main phone hung up at once", background { hungUp(sock) }.getOrThrow())
        }
        // And it keeps serving phones that know the code.
        testShop.updateSettings { it.copy(lastSync = 1, peerClock = 0) }
        val r = background { runBlocking { sync.syncWith("127.0.0.1", "QRSTU34567") } }
        assertTrue("sync after the attack: ${r.exceptionOrNull()}", r.isSuccess)
    }

    @Test fun onlyTwoPhonesAreServedAtOnce() {
        startMain("VWXYZ45678")
        val idle = List(Sync.MAX_CONNECTIONS) { rawHello() }
        Thread.sleep(200)
        Socket("127.0.0.1", Sync.PORT).use { extra ->
            extra.soTimeout = 3_000
            assertTrue("a third connection is closed straight away", hungUp(extra))
        }
        idle.forEach { it.close() }
        // Let pending main-thread handshake callbacks finish while the closed sockets release their slots.
        background { Thread.sleep(300) }.getOrThrow()
        testShop.updateSettings { it.copy(lastSync = 1, peerClock = 0) }
        val r = background { runBlocking { sync.syncWith("127.0.0.1", "VWXYZ45678") } }
        assertTrue("sync once the others left: ${r.exceptionOrNull()}", r.isSuccess)
    }

    @Test fun rightCodeSyncs() {
        startMain("HJKMN65432")
        testShop.updateSettings { it.copy(lastSync = 1, peerClock = 0) } // not a fresh phone: two-way merge
        val r = background { runBlocking { sync.syncWith("127.0.0.1", "HJKMN65432") } }
        assertTrue("sync failed: ${r.exceptionOrNull()}", r.isSuccess)
        assertEquals("Rice", testShop.items.single().name)
        // Both ends are this computer, so the measured clock difference is tiny and no warning is due.
        val skew = r.getOrThrow().skewMs
        assertNotNull("the clock difference is measured on every sync", skew)
        assertTrue("skew $skew", kotlin.math.abs(skew!!) < 5_000)
        assertEquals(skew, sync.clockSkewMs)
    }

    @Test fun clockDifferenceIsMeasuredFromTheExchange() {
        // We sent at 1000 and got the answer at 1200 on our clock; their clock read 61100 in between: one minute ahead.
        assertEquals(60_000L, Sync.skew(theirWall = 61_100, sentAt = 1_000, receivedAt = 1_200))
        assertEquals(-3_600_000L, Sync.skew(theirWall = 1_100 - 3_600_000, sentAt = 1_000, receivedAt = 1_200))
        assertEquals(0L, Sync.skew(theirWall = 1_100, sentAt = 1_000, receivedAt = 1_200))
        assertTrue(Sync.SKEW_WARN_MS in 30_000L..120_000L)
    }

    @Test fun zipBombIsRejectedWithoutCrashing() {
        startMain("PQRST77777")
        val bomb = ByteArrayOutputStream().also { b ->
            GZIPOutputStream(b).use { z ->
                val zeros = ByteArray(1 shl 20)
                repeat(450) { z.write(zeros) }
            } // 450 MB of zeros → ~0.5 MB
        }.toByteArray()
        background {
            Socket("127.0.0.1", Sync.PORT).use { s ->
                val out = DataOutputStream(s.getOutputStream())
                out.writeInt(bomb.size)
                out.write(bomb)
                out.flush()
                s.soTimeout = 20_000
                runCatching { s.getInputStream().read() }
            }
        }
        // The main phone is still alive and still syncs.
        val r = background { runBlocking { sync.syncWith("127.0.0.1", "PQRST77777") } }
        assertTrue(
            "server died after the bomb: ${r.exceptionOrNull()}",
            r.isSuccess || r.exceptionOrNull()?.message?.contains("code") == true,
        )
    }

    @Test fun aPhoneOnTheOldProtocolIsToldToUpdate() {
        startMain("ABCDE23456")
        val reply = Socket("127.0.0.1", Sync.PORT).use { s ->
            s.soTimeout = 10_000
            val out = DataOutputStream(s.getOutputStream())
            val hello = JSONObject().put("magic", "SB-SYNC-2").put("pub", "").toString().toByteArray()
            out.writeInt(hello.size)
            out.write(hello)
            out.flush()
            val inp = java.io.DataInputStream(s.getInputStream())
            String(ByteArray(inp.readInt()).also { inp.readFully(it) })
        }
        assertEquals(Sync.UPDATE_BOTH, JSONObject(reply).getString("error"))
    }

    @Test fun anOldSixDigitCodeIsReplacedWhenTheMainPhoneStarts() {
        startMain("123456")
        assertTrue(Sync.isValidCode(testShop.settings.syncCode))
        assertNotEquals("123456", testShop.settings.syncCode)
    }

    @Test fun pairingCodesAreLongAndEasyToType() {
        val codes = (1..2_000).map { Sync.newPairingCode() }
        codes.forEach {
            assertTrue(it, Sync.isValidCode(it))
            assertTrue(it, it.none { c -> c in "01OI" })
        }
        assertEquals("all different", codes.size, codes.toSet().size)
        assertEquals("K7M2Q 9XW4R", Sync.groupCode("K7M2Q9XW4R"))
        assertEquals("K7M2Q9XW4R", Sync.normaliseCode("k7m2q-9xw4r"))
        assertEquals("K7M2Q9XW4R", Sync.normaliseCode(" K7M2Q 9XW4R 55"))
        assertFalse(Sync.isValidCode("123456"))
        assertFalse(Sync.isValidCode("K7M2Q9XW4O"))
    }
}
