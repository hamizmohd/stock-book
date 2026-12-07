package com.stockbook.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.stockbook.app.ui.CrashLog
import com.stockbook.app.ui.problemReportText
import com.stockbook.app.ui.sendReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder

/** Error reports say where the problem is, never what the shop typed; a freeze is offered once, like a crash. */
@RunWith(RobolectricTestRunner::class)
class CrashLogTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Test fun helpReportIncludesThePhoneAndScrubbedCrash() {
        val file = CrashLog.file(ctx)
        try {
            file.writeText(
                "java.lang.IllegalStateException: Ravi owes money\n" +
                    "\tat com.stockbook.app.Shop.save(Shop.kt:12)",
            )
            val report = problemReportText(ctx)
            assertTrue(report.contains("What happened:"))
            assertTrue(report.contains("Stock Book"))
            assertTrue(report.contains("Android"))
            assertTrue(report.contains("Shop.kt:12"))
            assertFalse(report.contains("Ravi owes money"))
        } finally {
            file.delete()
        }
    }

    /** E7: with a support email, a report opens an email to it, filled in; without one, the share list. */
    @Test fun aReportGoesToTheSupportEmailWhenThereIsOne() {
        val app = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        sendReport(activity, "the report", "Send", to = "help@example.com")
        val mail = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_SENDTO, mail.action)
        assertEquals("mailto", mail.data?.scheme)
        assertEquals(listOf("help@example.com"), mail.getStringArrayExtra(Intent.EXTRA_EMAIL)?.toList())
        assertEquals("the report", mail.getStringExtra(Intent.EXTRA_TEXT))
        sendReport(activity, "the report", "Send", to = "")
        val share = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, share.action)
        assertNull(app.nextStartedActivity)
    }

    @Test fun reportsLeaveOutTheErrorsMessages() {
        val trace = """
            java.lang.IllegalStateException: Ravi Kirana owes 12,500
            	at com.stockbook.app.data.ShopData.save(ShopData.kt:42)
            Caused by: java.lang.NumberFormatException: For input string: "Rice Bag"
            	at java.lang.Long.parseLong(Long.java:589)
            	... 5 more
        """.trimIndent()
        val clean = CrashLog.scrub(trace)
        assertFalse(clean.contains("Ravi"))
        assertFalse(clean.contains("Rice Bag"))
        assertTrue(clean.contains("java.lang.IllegalStateException: (message left out)"))
        assertTrue(clean.contains("Caused by: java.lang.NumberFormatException: (message left out)"))
        assertTrue("where it happened stays", clean.contains("at com.stockbook.app.data.ShopData.save(ShopData.kt:42)"))
        assertTrue(clean.contains("... 5 more"))
    }

    @Test fun aFreezeIsOfferedOnceWithTheMainThreadOnly() {
        val dump = "\"main\" prio=5 tid=1 Blocked\n  at com.stockbook.app.util.Reports.build(Reports.kt:10)\n\n" +
            "\"worker\" prio=5 tid=2 Waiting\n  at java.lang.Object.wait(Native Method)\n"
        val am = ctx.getSystemService(ActivityManager::class.java)
        shadowOf(am).addApplicationExitInfo(
            ApplicationExitInfoBuilder.newBuilder()
                .setReason(ApplicationExitInfo.REASON_ANR)
                .setTimestamp(1_700_000_000_000L)
                .setProcessName(ctx.packageName)
                .setTraceInputStream(dump.byteInputStream())
                .build(),
        )
        val report = CrashLog.lastFreeze(ctx)
        assertNotNull(report)
        assertTrue(report!!.contains("Stopped responding"))
        assertTrue(report.contains("Reports.build(Reports.kt:10)"))
        assertFalse("other threads left out", report.contains("worker"))
        assertNull("offered once", CrashLog.lastFreeze(ctx))
        assertEquals(1, report.lines().count { it.contains("Stopped responding") })
    }
}
