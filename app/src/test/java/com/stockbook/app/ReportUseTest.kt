package com.stockbook.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.stockbook.app.ui.ReportUse
import com.stockbook.app.util.REPORT_KINDS
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The reports hub's favourites and "Most used" (UI road to 10, batch 2), kept on the phone. */
@RunWith(RobolectricTestRunner::class)
class ReportUseTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Before fun empty() {
        ctx.getSharedPreferences("report_use", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun starringAndUnstarringIsKept() {
        ReportUse.toggleFavourite(ctx, "stock")
        ReportUse.toggleFavourite(ctx, "low")
        assertEquals(setOf("stock", "low"), ReportUse.read(ctx).favourites)
        assertEquals(setOf("low"), ReportUse.toggleFavourite(ctx, "stock").favourites)
        assertEquals(setOf("low"), ReportUse.read(ctx).favourites)
    }

    /** Batch 2 review: a star tapped before the screen had read the saved ones used to wipe them. */
    @Test fun aStarTappedBeforeTheListLoadedKeepsTheOthers() {
        ReportUse.toggleFavourite(ctx, "stock")
        ReportUse.toggleFavourite(ctx, "low")
        // The screen's copy is still empty; the tap works from what is saved.
        assertEquals(setOf("stock", "low", "reorder"), ReportUse.toggleFavourite(ctx, "reorder").favourites)
    }

    @Test fun mostUsedIsReportsOpenedTwiceOrMoreBusiestFirst() {
        repeat(3) { ReportUse.opened(ctx, "low") }
        repeat(2) { ReportUse.opened(ctx, "stock") }
        ReportUse.opened(ctx, "reorder")
        assertEquals(listOf("low", "stock"), ReportUse.read(ctx).mostUsed(REPORT_KINDS).map { it.key })
    }
}
