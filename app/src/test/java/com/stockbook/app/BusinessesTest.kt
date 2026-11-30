package com.stockbook.app

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.stockbook.app.data.Item
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.Businesses
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/**
 * Several businesses in one app (docs/COMPETITORS.md, backlog 8): each its own data folder, photos and backups; the
 * first business stays where the data always was; switching saves one and opens the other.
 */
@RunWith(RobolectricTestRunner::class)
class BusinessesTest {
    private val app = ApplicationProvider.getApplicationContext<StockBookApp>()

    @After fun backToTheFirst() {
        Businesses.setCurrent(app, Businesses.MAIN)
    }

    /** Waits until the business being opened is in memory (it is read off the main thread). */
    private fun waitOpen() {
        val until = System.currentTimeMillis() + 20_000
        while (!testShop.ready && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("opened", testShop.ready)
    }

    @Test fun theListAndWhereEachBusinessLives() {
        assertEquals(listOf(Businesses.MAIN), Businesses.list(app).map { it.id })
        val first = Businesses.dir(app, Businesses.MAIN)
        assertEquals("the first business is where the data always was", app.filesDir, first)
        val b = Businesses.add(app, "Branch")
        assertEquals(listOf(Businesses.MAIN, b.id), Businesses.list(app).map { it.id })
        assertEquals(File(app.filesDir, "businesses/${b.id}"), Businesses.dir(app, b.id))
        assertEquals(Businesses.MAIN, Businesses.current(app))
        Businesses.setCurrent(app, b.id)
        assertEquals(b.id, Businesses.current(app))
        Businesses.rename(app, b.id, "Branch 2")
        assertEquals("Branch 2", Businesses.list(app).last().name)

        assertEquals(File(app.filesDir, "images"), Businesses.imagesDirFor(app.filesDir))
        assertEquals(
            "photos apart from the data (kept out of Google's backup)",
            File(app.filesDir, "business_images/${b.id}"),
            Businesses.imagesDirFor(Businesses.dir(app, b.id)),
        )
        assertTrue(AutoBackup.dir(app).path.endsWith("backups" + File.separator + b.id))
        Businesses.setCurrent(app, Businesses.MAIN)
        assertTrue(AutoBackup.dir(app).path.endsWith("backups"))
    }

    @Test fun switchingKeepsEachBusinessApart() {
        val c = app.container
        testShop.session.lock()
        testShop.reopen(app.filesDir)
        testShop.session.unlocked = true
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Rice"))
        testShop.flush()

        val branch = Businesses.add(app, "Branch")
        c.switchBusiness(branch.id)
        waitOpen()
        assertTrue("a new business starts empty", testShop.items.isEmpty())
        assertEquals("with the name it was given", "Branch", testShop.settings.businessName)
        testShop.session.unlocked = true
        testShop.saveItem(Item(storeId = testShop.storeId, name = "Shirts"))
        testShop.flush()

        c.switchBusiness(Businesses.MAIN)
        waitOpen()
        assertEquals(listOf("Rice"), testShop.items.map { it.name })

        c.switchBusiness(branch.id)
        waitOpen()
        assertEquals(listOf("Shirts"), testShop.items.map { it.name })
        assertEquals(File(app.filesDir, "business_images/${branch.id}"), testShop.imagesDir)
    }
}
