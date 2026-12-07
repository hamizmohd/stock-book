package com.stockbook.app

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.stockbook.app.data.DemoShop
import com.stockbook.app.data.EntryType
import com.stockbook.app.data.Item
import com.stockbook.app.data.PartyType
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.Businesses
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/**
 * S5: the demo shop is a month of a believable kirana, kept in a business of its own, so it never mixes with the
 * owner's shop; "Start my own shop" deletes it with all its files and leaves the owner's shop as it was.
 */
@RunWith(RobolectricTestRunner::class)
class DemoShopTest {
    private val app = ApplicationProvider.getApplicationContext<StockBookApp>()
    private val day = 24 * 3_600_000L

    @After fun backToTheFirst() {
        if (Businesses.current(app) != Businesses.MAIN) app.container.switchBusiness(Businesses.MAIN)
        if (Businesses.list(app).any { it.id == DemoShop.ID }) Businesses.remove(app, DemoShop.ID)
        waitOpen()
    }

    private fun waitOpen() {
        val until = System.currentTimeMillis() + 20_000
        while (!testShop.ready && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("opened", testShop.ready)
    }

    @Test fun aMonthOfABelievableKirana() {
        testShop.restore(JSONObject().put("items", JSONArray()).put("stores", JSONArray()).toString())
        testShop.session.user = null
        testShop.session.unlocked = true
        assertTrue(DemoShop.isEmpty(testShop))
        val now = System.currentTimeMillis()
        val t0 = System.currentTimeMillis()
        DemoShop.fill(testShop, "hi", now)
        val took = System.currentTimeMillis() - t0

        val s = testShop.settings
        assertEquals(DemoShop.NAME, s.businessName)
        assertEquals("in the language chosen at setup", "hi", s.language)
        assertTrue(s.setupComplete && s.simpleMode && s.shopKind == "grocery")
        assertFalse("no automatic backups of made-up data", s.autoBackup)

        assertEquals(17, testShop.items.size)
        assertEquals(6, testShop.parties.count { it.type == PartyType.CUSTOMER })
        assertEquals(3, testShop.parties.count { it.type == PartyType.SUPPLIER })
        val byType = testShop.entries.groupBy { it.type }
        val sales = byType[EntryType.SALE].orEmpty()
        assertTrue("about a month of daily sales: ${sales.size}", sales.size in 180..270)
        assertTrue("restocked from suppliers", byType[EntryType.PURCHASE].orEmpty().size >= 3)
        assertTrue("customers paid part of their credit", byType[EntryType.PAYMENT_IN].orEmpty().isNotEmpty())
        assertEquals(2, byType[EntryType.EXPENSE].orEmpty().size)
        assertTrue("UPI and cash sales", sales.any { it.mode == "UPI" } && sales.any { it.mode == "Cash" })

        val dates = testShop.entries.map { it.date }
        assertTrue("nothing later than now, not even later today", dates.all { it <= now })
        assertTrue("goes back about 30 days", now - dates.min() in (28 * day)..(31 * day))
        val numbers = sales.sortedBy { it.date }.map { it.number }
        assertEquals(1, numbers.first())
        assertTrue(
            "numbered S-1, S-2… in time order (starting again only at a new financial year)",
            numbers.zipWithNext().all { (a, b) -> b == a + 1 || b == 1 } && numbers.count { it == 1 } <= 2,
        )
        testShop.items.forEach { assertTrue("${it.name} never below zero", testShop.stockOf(it.id) >= 0.0) }
        val owed = testShop.parties.filter { it.type == PartyType.CUSTOMER }.sumOf { testShop.partyBalance(it) }
        assertTrue("some customers still owe: $owed", owed > 0)
        assertTrue("made quickly enough to open on a phone: $took ms", took < 15_000)

        val before = testShop.entries.size
        assertFalse(DemoShop.isEmpty(testShop))
        assertEquals("made once", before, testShop.entries.size)
    }

    @Test fun theDemoNeverTouchesTheOwnersShopAndLeavesNothingBehind() {
        val c = app.container
        testShop.session.lock()
        testShop.reopen(app.filesDir)
        testShop.session.unlocked = true
        testShop.updateSettings { it.copy(setupComplete = false, language = "en") }
        testShop.saveItem(Item(storeId = testShop.storeId, name = "My own rice"))
        testShop.flush()

        c.openDemo("en")
        waitOpen()
        assertTrue(c.inDemo)
        assertEquals(DemoShop.NAME, testShop.settings.businessName)
        assertTrue("a month of bills", testShop.entries.size > 100)
        assertTrue("its own folder", File(app.filesDir, "businesses/${DemoShop.ID}").isDirectory)
        assertFalse("not the owner's item", testShop.items.any { it.name == "My own rice" })
        val count = testShop.entries.size
        File(AutoBackup.baseDir(app), DemoShop.ID).apply { mkdirs() }.resolve("x.zip").writeText("demo")

        // Opening it again (the app restarted in the demo) keeps the same month; nothing is added twice.
        c.switchBusiness(Businesses.MAIN)
        waitOpen()
        c.switchBusiness(DemoShop.ID)
        waitOpen()
        assertEquals(count, testShop.entries.size)

        c.leaveDemo()
        waitOpen()
        assertFalse(c.inDemo)
        assertEquals("the owner's shop as it was", listOf("My own rice"), testShop.items.map { it.name })
        assertTrue("nothing of the demo in it", testShop.entries.isEmpty())
        assertFalse("and still to be set up", testShop.settings.setupComplete)
        assertFalse("the demo is gone", Businesses.list(app).any { it.id == DemoShop.ID })
        assertFalse(File(app.filesDir, "businesses/${DemoShop.ID}").exists())
        assertFalse("with its backups", File(AutoBackup.baseDir(app), DemoShop.ID).exists())
    }

    @Test fun theFirstBusinessCantBeRemoved() {
        assertThrows(IllegalArgumentException::class.java) { Businesses.remove(app, Businesses.MAIN) }
    }
}
