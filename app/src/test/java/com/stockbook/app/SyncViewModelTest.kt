package com.stockbook.app

import com.stockbook.app.data.Settings
import com.stockbook.app.data.sync.SyncHost
import com.stockbook.app.ui.SyncEvent
import com.stockbook.app.ui.SyncNetwork
import com.stockbook.app.ui.SyncViewModel
import com.stockbook.app.util.Sync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** SyncViewModel with a fake shop and a fake network: no phone, no Wi-Fi, no threads. */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncViewModelTest {
    private class FakeShop : SyncHost {
        override var settings = Settings()
        override val skippedFuture = 0

        override fun updateSettings(f: (Settings) -> Settings) {
            settings = f(settings)
        }

        override fun wallClock() = 0L

        override fun changesSince(since: Long) = JSONObject()

        override fun noChanges() = JSONObject()

        override fun applyChanges(o: JSONObject, force: Boolean) = 0

        override fun isEmptyShop() = true

        override fun dropEmptyLocalStores() = Unit
    }

    private class FakeNet : SyncNetwork {
        var fail: String? = null
        var serverRunning = false
        var autoStarted = false
        var skew: Long? = null

        override suspend fun syncWith(host: String, code: String): Sync.Outcome {
            fail?.let { throw java.io.IOException(it) }
            return Sync.Outcome(sent = 2, received = 5)
        }

        override fun startServer() {
            serverRunning = true
        }

        override fun stopServer() {
            serverRunning = false
        }

        override fun startAuto() {
            autoStarted = true
        }

        override fun localIp() = "192.168.1.23"

        override fun newPairingCode() = "ABCDE23456"

        override fun clockSkewMs() = skew
    }

    private val shop = FakeShop()
    private val net = FakeNet()
    private lateinit var vm: SyncViewModel

    // viewModelScope runs on the main dispatcher; here it runs each step at once on the test thread.
    @Before fun mainDispatcher() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        vm = SyncViewModel(shop, net)
    }

    @After fun resetMainDispatcher() = Dispatchers.resetMain()

    @Test fun makingThisTheMainPhoneShowsAddressAndCodeAndStartsTheServer() {
        vm.onEvent(SyncEvent.MakeMain)
        val s = vm.state
        assertTrue(s.isMain)
        assertEquals("192.168.1.23", s.address)
        assertEquals("ABCDE 23456", s.pairingCode)
        assertTrue(net.serverRunning)
        vm.onEvent(SyncEvent.StopMain)
        assertFalse(vm.state.isMain)
        assertFalse(net.serverRunning)
    }

    @Test fun syncNeedsAnAddressAndAValidCode() {
        assertFalse(vm.state.canSync)
        vm.onEvent(SyncEvent.HostChanged(" 192.168.1.5 "))
        vm.onEvent(SyncEvent.CodeChanged("abcde-23456"))
        assertEquals("192.168.1.5", vm.state.host)
        assertEquals("the code is tidied", "ABCDE23456", vm.state.code)
        assertTrue(vm.state.canSync)
    }

    @Test fun aSuccessfulSyncRemembersTheMainPhoneAndStartsAutoSync() {
        vm.onEvent(SyncEvent.HostChanged("192.168.1.5"))
        vm.onEvent(SyncEvent.CodeChanged("ABCDE23456"))
        vm.onEvent(SyncEvent.SyncNow)
        assertFalse(vm.state.busy)
        assertTrue(vm.state.message.contains("5"))
        assertEquals("192.168.1.5", shop.settings.syncPeer)
        assertTrue(vm.state.isOther)
        assertTrue(net.autoStarted)
        vm.onEvent(SyncEvent.Disconnect)
        assertFalse(vm.state.isOther)
        assertEquals("", vm.state.host)
    }

    @Test fun aFailedSyncSaysWhyAndChangesNothing() {
        net.fail = "timed out"
        vm.onEvent(SyncEvent.HostChanged("192.168.1.5"))
        vm.onEvent(SyncEvent.CodeChanged("ABCDE23456"))
        vm.onEvent(SyncEvent.SyncNow)
        assertTrue(vm.state.message.contains("timed out"))
        assertEquals("", shop.settings.syncPeer)
    }

    @Test fun clocksMinutesApartAreReported() {
        assertNull(vm.state.clockOffMinutes)
        net.skew = 5 * 60_000L
        assertEquals(5L, vm.state.clockOffMinutes)
    }
}
