package com.stockbook.app

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.stockbook.app.data.Item
import com.stockbook.app.data.storage.DiskWrite
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.Businesses
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.IOException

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

    /**
     * The list of businesses survives a power cut while it is being saved, and even a lost or damaged list file: no
     * business with data on the phone ever drops out of it.
     */
    @Test fun noBusinessIsLostWithTheList() {
        val godown = Businesses.add(app, "Godown")
        File(Businesses.dir(app, godown.id), "stockbook.json").writeText("{}")
        val list = File(app.filesDir, "businesses.json")

        // Power cut while renaming, after the old list was set aside and before the new one is in: the old one is read.
        DiskWrite.powerCut = { step, f -> if (step == DiskWrite.Step.OLD_KEPT && f == list) throw IOException("cut") }
        try {
            Businesses.rename(app, godown.id, "Godown 2")
        } finally {
            DiskWrite.powerCut = null
        }
        assertFalse(list.exists())
        assertEquals(
            listOf(Businesses.MAIN to "", godown.id to "Godown"),
            Businesses.list(app).map {
                it.id to it.name
            },
        )

        // A damaged list and nothing set aside: the business is still found by its folder, its name seen on opening.
        list.writeText("{\"list\": [")
        File(app.filesDir, "businesses.json.old").delete()
        assertEquals(listOf(Businesses.MAIN, godown.id), Businesses.list(app).map { it.id })
        assertEquals(Businesses.MAIN, Businesses.current(app))
        Businesses.setCurrent(app, godown.id)
        assertEquals(godown.id, Businesses.current(app))
        Businesses.rename(app, godown.id, "Godown")
        assertEquals("Godown", Businesses.list(app).last().name)
        assertEquals("written whole again", 2, org.json.JSONObject(list.readText()).getJSONArray("list").length())

        // An empty folder (a business never opened) isn't a business on its own.
        File(app.filesDir, "businesses/stray").mkdirs()
        assertEquals(2, Businesses.list(app).size)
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
