package com.stockbook.app

import com.stockbook.app.data.cloud.CloudError
import com.stockbook.app.data.cloud.DriveStore
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

/**
 * The Google Drive client over real HTTP, against [FakeDrive]: uploads go in resumable pieces and continue after a
 * dropped connection from what Google has, lists follow every page, an expired sign-in is renewed once, "too many
 * requests" is asked again after a pause, and each failure says what the owner can do about it.
 */
class DriveStoreTest {
    private val drive = FakeDrive()
    private val pauses = mutableListOf<Long>()
    private val store = DriveStore(drive.tokens, drive.url, pause = { pauses += it }, chunk = PIECE)
    private val dir = Files.createTempDirectory("drive").toFile()

    @After fun stop() = drive.close()

    private fun file(size: Int): File = File(dir, "f$size").apply { writeBytes(Random(size).nextBytes(size)) }

    private fun expect(kind: CloudError.Kind, block: () -> Unit) {
        try {
            block()
            fail("expected $kind")
        } catch (e: CloudError) {
            assertEquals(e.message, kind, e.kind)
        }
    }

    @Test fun aFileGoesUpInPiecesAndComesBackTheSame() {
        val f = file(600_000)
        val seen = mutableListOf<Long>()
        val up = store.upload("sb1.main.snap.x.sbk", mapOf("kind" to "snap"), f) { sent, _ -> seen += sent }
        val methods = drive.requests.map { it.substringBefore(' ') }
        assertEquals("one start and three pieces", listOf("POST", "PUT", "PUT", "PUT"), methods)
        assertEquals(listOf(PIECE.toLong(), 2L * PIECE, 600_000L), seen)
        assertEquals(600_000, up.size)
        assertEquals(mapOf("kind" to "snap"), up.props)
        val back = ByteArrayOutputStream().also { store.download(up.id, it) }.toByteArray()
        assertArrayEquals(f.readBytes(), back)
    }

    @Test fun anEmptyFileStillUploads() {
        val up = store.upload("sb1.empty.sbk", emptyMap(), File(dir, "empty").apply { writeBytes(ByteArray(0)) })
        assertEquals(0, up.size)
    }

    @Test fun aDroppedConnectionContinuesFromWhatGoogleHas() {
        val f = file(600_000)
        // The second piece breaks off after 100 KB arrived: the rest of it, and the third piece, follow.
        drive.faults += FakeDrive.Fault.Drop("PUT /upload/session/", keep = 100_000, skip = 1)
        val up = store.upload("sb1.main.snap.y.sbk", emptyMap(), f)
        assertArrayEquals(f.readBytes(), drive.files.getValue(up.id).bytes)
        assertEquals("nothing sent twice", 600_000L, drive.uploadedBytes)
        assertEquals("waited once before asking Google", 1, pauses.size)
    }

    @Test fun aServerErrorDuringAnUploadAsksBeforeSendingAgain() {
        val f = file(600_000)
        drive.faults += FakeDrive.Fault.Status("PUT /upload/session/", 503, skip = 1)
        val up = store.upload("sb1.main.snap.z.sbk", emptyMap(), f)
        assertArrayEquals(f.readBytes(), drive.files.getValue(up.id).bytes)
        assertTrue("asked what arrived", drive.requests.count { it.startsWith("PUT") } >= 4)
    }

    @Test fun listingFollowsEveryPageAndKeepsOnlyTheAsked() {
        repeat(5) { store.upload("sb1.main.photo.$it.sbk", emptyMap(), file(10 + it)) }
        store.upload("other.txt", emptyMap(), file(3))
        assertEquals(5, store.list("sb1.main.").size)
        assertEquals(6, store.list("").size)
        assertTrue("several pages", drive.requests.count { it == "GET /drive/v3/files" } > 3)
    }

    @Test fun anExpiredSignInIsRenewedOnceThenTheOwnerIsAsked() {
        drive.valid = "t2"
        assertEquals("shop@example.com", store.account().email)
        assertEquals(1, drive.refreshes)
        drive.valid = "t-never"
        expect(CloudError.Kind.SIGN_IN) { store.account() }
    }

    @Test fun anExpiredSignInDuringAnUploadIsRenewedToo() {
        drive.valid = "t2"
        val f = file(300_000)
        val up = store.upload("sb1.main.snap.w.sbk", emptyMap(), f)
        assertArrayEquals(f.readBytes(), drive.files.getValue(up.id).bytes)
        assertEquals(1, drive.refreshes)
    }

    @Test fun aBusyGoogleIsAskedAgainAfterGrowingPauses() {
        drive.faults += FakeDrive.Fault.Status("GET /drive/v3/about", 429)
        drive.faults += FakeDrive.Fault.Status("GET /drive/v3/about", 403, "userRateLimitExceeded")
        drive.faults += FakeDrive.Fault.Status("GET /drive/v3/about", 500)
        assertEquals("shop@example.com", store.account().email)
        assertEquals(listOf(1_000L, 2_000L, 4_000L), pauses)
    }

    @Test fun aGoogleThatStaysBusyIsAServerProblem() {
        repeat(10) { drive.faults += FakeDrive.Fault.Status("GET /drive/v3/about", 503) }
        expect(CloudError.Kind.SERVER) { store.account() }
    }

    @Test fun aFullDriveSaysSo() {
        drive.full = true
        expect(CloudError.Kind.FULL) { store.upload("sb1.x", emptyMap(), file(10)) }
    }

    @Test fun withdrawnAccessMeansSignInAgain() {
        drive.faults += FakeDrive.Fault.Status("GET /drive/v3/files", 403, "insufficientPermissions")
        expect(CloudError.Kind.SIGN_IN) { store.list("sb1.") }
    }

    @Test fun noInternetIsSaidAsNoInternet() {
        val gone = DriveStore(drive.tokens, "http://127.0.0.1:1", pause = { })
        expect(CloudError.Kind.OFFLINE) { gone.list("sb1.") }
    }

    @Test fun noInternetDuringAnUploadIsSaidAsNoInternetToo() {
        val gone = DriveStore(drive.tokens, "http://127.0.0.1:1", pause = { })
        expect(CloudError.Kind.OFFLINE) { gone.upload("sb1.x", emptyMap(), file(10)) }
    }

    @Test fun deletingTwiceIsFineButAMissingFileIsNotThere() {
        val up = store.upload("sb1.d", emptyMap(), file(10))
        store.delete(up.id)
        store.delete(up.id)
        expect(CloudError.Kind.DAMAGED) { store.download(up.id, ByteArrayOutputStream()) }
    }

    private companion object {
        /** Small pieces (a multiple of 256 KB, as Google requires) so a test file needs several. */
        const val PIECE = 256 * 1024
    }
}
