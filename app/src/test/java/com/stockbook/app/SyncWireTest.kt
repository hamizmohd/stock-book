package com.stockbook.app

import android.os.Looper
import com.stockbook.app.data.*
import com.stockbook.app.util.Sync
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.DataOutputStream
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/** Sync over a real socket: wrong codes are refused and rate-limited, a zip bomb is rejected, the right code syncs. */
@RunWith(RobolectricTestRunner::class)
class SyncWireTest {
    @After fun stop() = Sync.stopServer()

    /** Runs [f] on a worker thread while the main thread keeps the app's message loop going. */
    private fun <T> background(f: () -> T): Result<T> {
        val r = AtomicReference<Result<T>>()
        val th = Thread { r.set(runCatching(f)) }.apply { start() }
        val until = System.currentTimeMillis() + 30_000
        while (th.isAlive && System.currentTimeMillis() < until) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        return r.get() ?: error("timed out")
    }

    private fun startMain(code: String) {
        Db.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        Db.saveItem(Item(storeId = Db.storeId, name = "Rice", openingStock = 5.0))
        Db.updateSettings { it.copy(syncCode = code, syncPeer = "", pinFails = 0, pinLockUntil = 0) }
        Sync.startServer()
        val until = System.currentTimeMillis() + 5_000
        while (!Sync.serverRunning && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue("server started", Sync.serverRunning)
    }

    @Test fun wrongCodeIsRefusedThenLockedOut() {
        startMain("123456")
        repeat(5) { assertTrue(background { Sync.syncWith("127.0.0.1", "000000") }.exceptionOrNull()!!.message!!.contains("wrong code")) }
        val locked = background { Sync.syncWith("127.0.0.1", "123456") }.exceptionOrNull()
        assertTrue("even the right code waits after 5 wrong ones: $locked", locked?.message?.contains("too many") == true)
    }

    @Test fun rightCodeSyncs() {
        startMain("654321")
        Db.updateSettings { it.copy(lastSync = 1, peerClock = 0) } // not a fresh phone: two-way merge
        val r = background { Sync.syncWith("127.0.0.1", "654321") }
        assertTrue("sync failed: ${r.exceptionOrNull()}", r.isSuccess)
        assertEquals("Rice", Db.items.single().name)
    }

    @Test fun zipBombIsRejectedWithoutCrashing() {
        startMain("111111")
        val bomb = ByteArrayOutputStream().also { b ->
            GZIPOutputStream(b).use { z -> val zeros = ByteArray(1 shl 20); repeat(450) { z.write(zeros) } } // 450 MB of zeros → ~0.5 MB
        }.toByteArray()
        background {
            Socket("127.0.0.1", Sync.PORT).use { s ->
                val out = DataOutputStream(s.getOutputStream()); out.writeInt(bomb.size); out.write(bomb); out.flush()
                s.soTimeout = 20_000; runCatching { s.getInputStream().read() }
            }
        }
        // The main phone is still alive and still syncs.
        val r = background { Sync.syncWith("127.0.0.1", "111111") }
        assertTrue("server died after the bomb: ${r.exceptionOrNull()}", r.isSuccess || r.exceptionOrNull()?.message?.contains("code") == true)
    }
}
