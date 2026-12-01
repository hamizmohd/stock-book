package com.stockbook.app

import com.stockbook.app.data.*
import com.stockbook.app.data.sync.SyncHost
import com.stockbook.app.ui.BusinessEvent
import com.stockbook.app.ui.BusinessViewModel
import com.stockbook.app.util.EInvoice
import com.stockbook.app.util.Period
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * T1 (docs/PLAN_PROGRESS.md): bill numbers stay within the 16 characters GST allows. The main phone gives each
 * paired phone a one-character code ("GM/25-26A/14"), Bill Settings refuses a prefix that would make numbers too
 * long, and the e-invoice export leaves out (and lists) any older bill whose number is longer.
 */
@RunWith(RobolectricTestRunner::class)
class PhoneCodesTest {
    /** The main phone's side of [SyncHost.phoneCodeFor], with nothing else. */
    private class MainPhone(override var settings: Settings = Settings()) : SyncHost {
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

    @Before fun seed() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.updateSettings { it.copy(language = "en", pin = "", gstin = "", deviceId = "", syncPeer = "") }
        testShop.session.user = null
        testShop.session.unlocked = true
    }

    @Test fun theMainPhoneGivesEachPhoneItsOwnCode() {
        val main = MainPhone(
            Settings(linkedDevices = listOf(LinkedDevice("s1", "st", "Redmi", "x", Role.SALES, 1, 1, series = "A"))),
        )
        assertEquals("B", main.phoneCodeFor("phone-1"))
        assertEquals("C", main.phoneCodeFor("phone-2"))
        assertEquals("a phone keeps its code", "B", main.phoneCodeFor("phone-1"))
        assertEquals("", main.phoneCodeFor(""))
        assertEquals(mapOf("phone-1" to "B", "phone-2" to "C"), main.settings.syncPhones)
        val back = Settings.from(main.settings.toJson())
        assertEquals(main.settings.syncPhones, back.syncPhones)
    }

    @Test fun twoPhonesNeverShareANumber() {
        testShop.updateSettings { it.copy(salePrefix = "GM/", yearlyNumbers = true) }
        val main = testShop.entriesRepo.seriesFor(EntryType.SALE)
        testShop.updateSettings { it.copy(deviceId = "phone-1", syncPeer = "192.168.1.2", phoneCode = "B") }
        val b = testShop.entriesRepo.seriesFor(EntryType.SALE)
        testShop.updateSettings { it.copy(deviceId = "phone-2", phoneCode = "C") }
        val c = testShop.entriesRepo.seriesFor(EntryType.SALE)
        assertEquals(3, setOf(main, b, c).size)
        assertTrue(b.endsWith("B/") && c.endsWith("C/"))
        listOf(main, b, c).forEach { assertTrue(it, (it + "99999").length <= 16) }
        // A phone paired before codes existed numbers with a small letter until its next sync.
        testShop.updateSettings { it.copy(phoneCode = "") }
        assertTrue(testShop.entriesRepo.seriesFor(EntryType.SALE).dropLast(1).last().isLowerCase())
    }

    @Test fun billSettingsRefuseATooLongPrefix() {
        val vm = BusinessViewModel(app().container.settings, testShop.entriesRepo)
        vm.onEvent(BusinessEvent.Edit { it.copy(salePrefix = "SHOPX", yearlyNumbers = true) })
        assertNull("one phone: allowed", vm.numberProblem)
        assertTrue(vm.save())
        testShop.updateSettings { it.copy(syncPhones = mapOf("phone-1" to "A")) }
        val again = BusinessViewModel(app().container.settings, testShop.entriesRepo)
        assertNotNull("with other phones: too long", again.numberProblem)
        assertFalse(again.save())
        again.onEvent(BusinessEvent.Edit { it.copy(salePrefix = "SHOP") })
        assertNull(again.numberProblem)
        assertTrue(again.save())
        assertEquals("SHOP", testShop.settings.salePrefix)
    }

    @Test fun theEInvoiceLeavesOutANumberOver16Characters() {
        testShop.updateSettings {
            it.copy(
                businessName = "Asha Stores", gstin = "23AAKPR5678M1Z3", pincode = "452010", state = "Madhya Pradesh",
            )
        }
        val soap = Item(storeId = testShop.storeId, name = "Soap", hsn = "3401", salePrice = 10.0, gst = 18.0)
        testShop.saveItem(soap)
        val ravi = Party(name = "Ravi", gstin = "23ABCDE1234F1Z5", pincode = "452001", state = "Madhya Pradesh")
        testShop.saveParty(ravi)
        fun bill(series: String) = Entry(
            type = EntryType.SALE,
            storeId = testShop.storeId,
            partyId = ravi.id,
            series = series,
            number = 1,
            lines = listOf(EntryLine(soap.id, soap.name, 1.0, 10.0, 18.0, soap.unit)),
        ).also { assertTrue(testShop.saveEntry(it).ok) }
        bill("GM/25-26/")
        // Made by a paired phone before the limit: GM/25-26/3F2A9C81B0D4/1 (25 characters).
        bill("GM/25-26/3F2A9C81B0D4/")
        val (ready, problems) = EInvoice.build(testShop.queries, Period.ALL.range())
        assertEquals(1, ready.length())
        val docNo = ready.getJSONObject(0).getJSONObject("DocDtls").getString("No")
        assertTrue(docNo.length <= 16)
        assertTrue(problems.single().second.any { it.contains("over 16 characters") })
    }

    private fun app() = androidx.test.core.app.ApplicationProvider.getApplicationContext<StockBookApp>()
}
