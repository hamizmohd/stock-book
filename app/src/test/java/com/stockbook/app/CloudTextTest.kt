package com.stockbook.app

import com.stockbook.app.data.cloud.CloudBackup
import com.stockbook.app.data.cloud.CloudError
import com.stockbook.app.data.cloud.CloudRunner
import com.stockbook.app.data.cloud.CloudState
import com.stockbook.app.ui.cloudAttention
import com.stockbook.app.ui.progressText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * What Home says about Google Drive backup: a problem only the owner can fix (sign in again, Drive full, no password)
 * at once; no internet only after days of it, since the copy goes by itself once the phone is online again.
 */
class CloudTextTest {
    private val day = 86_400_000L
    private val now = 1_765_000_000_000L

    private fun state(problem: String, since: Long, lastCopy: Long = 0) =
        CloudState(File(Files.createTempDirectory("text").toFile(), "s.json")).apply {
            this.lastCopy = lastCopy
            if (problem.isNotEmpty()) failed(problem, since)
        }

    @Test fun whatTheOwnerMustFixShowsAtOnce() {
        val text = cloudAttention(state(CloudError.Kind.SIGN_IN.name, now), now)
        assertEquals("Google sign-in has ended: sign in again to keep backing up", text)
        assertTrue(cloudAttention(state(CloudError.Kind.FULL.name, now), now)!!.contains("full"))
        assertTrue(cloudAttention(state(CloudRunner.PASSWORD, now), now)!!.contains("backup password"))
    }

    @Test fun noInternetWaitsAFewDays() {
        assertNull(cloudAttention(state(CloudError.Kind.OFFLINE.name, now - day), now))
        val late = cloudAttention(state(CloudError.Kind.OFFLINE.name, now - 4 * day, lastCopy = now - 5 * day), now)
        assertTrue(late, late!!.startsWith("No Google Drive copy since"))
    }

    @Test fun nothingWhenItWorks() {
        assertNull(cloudAttention(state("", 0), now))
        assertNull(cloudAttention(null, now))
    }

    @Test fun progressSaysWhereItIs() {
        val sending = CloudBackup.Progress(CloudBackup.Stage.DATA, 2_097_152, 6_291_456)
        assertEquals("Sending the shop: 2.0 of 6.0 MB", progressText(sending, restoring = false))
        val photos = CloudBackup.Progress(CloudBackup.Stage.PHOTOS, 3, 12)
        assertEquals("Getting photos: 3 of 12", progressText(photos, restoring = true))
    }
}
