package com.stockbook.app

import com.stockbook.app.data.Party
import com.stockbook.app.data.sync.StaffInvite
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.OldBillImport
import com.stockbook.app.util.PartyImport
import com.stockbook.app.util.Sync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Random

/** Reproducible hostile input checks; none of these readers receives a mutable shop. */
class ReaderFuzzTest {
    private val random = Random(0x5B00C)

    @Test fun shortOrOversizedSyncHelloIsRefused() {
        repeat(25_000) { i ->
            val claimed = when (i % 4) {
                0 -> 0
                1 -> -random.nextInt(1_000_000) - 1
                2 -> 8_193 + random.nextInt(1_000_000)
                else -> 1 + random.nextInt(8_192)
            }
            val frame = ByteBuffer.allocate(4).putInt(claimed).array()
            val failure = runCatching { Sync.readPlain(DataInputStream(ByteArrayInputStream(frame))) }.exceptionOrNull()
            assertFalse("case $i accepted", failure == null)
            assertFalse(
                "case $i threw an unexpected error: $failure",
                failure !is IllegalArgumentException && failure !is EOFException,
            )
        }
    }

    @Test fun brokenStaffInvitationsAreRefused() {
        repeat(25_000) { i ->
            val noise = randomText(1 + random.nextInt(100))
            val input = if (i % 2 == 0) noise else "SB-STAFF-QR-1|192.168.1.1|$noise"
            assertThrows("case $i", IllegalArgumentException::class.java) { StaffInvite.decode(input) }
        }
    }

    @Test fun cutShortLockedBackupsHaveAReadableError() {
        repeat(25_000) { i ->
            val input = "SBK1".toByteArray() + ByteArray(i % 32).also(random::nextBytes)
            assertThrows("case $i", IOException::class.java) { BackupCrypto.unlock(input, "test-password") }
        }
    }

    @Test fun brokenImportRowsNeverBecomeReadyOrChangeExistingParties() {
        val existing = Party(name = "Existing")
        val before = existing.toJson().toString()
        repeat(25_000) { i ->
            val noise = randomText(1 + random.nextInt(80))
            val input = if (i % 2 == 0) {
                "Name,Type,Opening Balance\n\"$noise"
            } else {
                "Bill No,Bill Date,Due Date,Amount,Included in Opening\n\"$noise"
            }.toByteArray()
            val ready = if (i % 2 == 0) {
                PartyImport.read(input, listOf(existing)).ready
            } else {
                OldBillImport.read(input, existing, "main", emptyList(), 1_800_000_000_000L).ready
            }
            assertFalse("case $i accepted", ready)
        }
        assertEquals(before, existing.toJson().toString())
    }

    private fun randomText(length: Int): String = buildString(length) {
        repeat(length) { append(('a'.code + random.nextInt(26)).toChar()) }
    }
}
