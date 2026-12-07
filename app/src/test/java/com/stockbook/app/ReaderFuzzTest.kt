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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Random
import java.util.UUID

/** Reproducible hostile input checks; none of these readers receives a mutable shop. */
class ReaderFuzzTest {
    private val random = Random(0x5B00C)

    @Test fun shortOrOversizedSyncHelloIsRefused() {
        repeat(25_000) { i ->
            val claimed = when (i % 4) {
                0 -> 0
                1 -> -random.nextInt(1_000_000) - 1
                2 -> if (i % 8 == 2) Int.MAX_VALUE else 8_193 + random.nextInt(1_000_000)
                else -> 1 + random.nextInt(8_192)
            }
            val frame = ByteBuffer.allocate(4).putInt(claimed).array()
            val failure = runCatching { Sync.readPlain(DataInputStream(ByteArrayInputStream(frame))) }.exceptionOrNull()
            assertFalse("case $i accepted", failure == null)
            // A size out of bounds is refused before any memory is set aside; a size in bounds runs out of input.
            val expected = if (claimed in 1..8_192) EOFException::class.java else IllegalArgumentException::class.java
            assertTrue("case $i (size $claimed) threw $failure", expected.isInstance(failure))
        }
    }

    @Test fun brokenStaffInvitationsAreRefused() {
        repeat(25_000) { i ->
            val noise = randomText(1 + random.nextInt(100))
            val input = if (i % 2 == 0) noise else "SB-STAFF-QR-1|192.168.1.1|$noise"
            assertThrows("case $i", IllegalArgumentException::class.java) { StaffInvite.decode(input) }
        }
    }

    /**
     * Invitations right in every part but one, so each check is reached (random text never got past the first one):
     * found by deleting the prefix check on purpose, which the test above didn't notice.
     */
    @Test fun nearlyRightStaffInvitationsAreRefused() {
        val good = StaffInvite.encode("192.168.1.1", "${UUID(1L, 2L)}:ABCDEFGHJKLMNPQRSTUV")
        assertEquals("the untouched invitation is accepted", "192.168.1.1", StaffInvite.decode(good).first)
        val outsideAddress = "ghijklmnopqrstuvwxyz/#@ "
        val outsideCode = "01abcxyz-_#"
        repeat(25_000) { i ->
            val (prefix, address, credentials) = good.split('|')
            val (id, code) = credentials.split(':')
            val broken = when (i % 6) {
                0 -> prefix.dropLast(1) + "023456789".pick(random) + "|$address|$credentials"
                1 -> "$prefix|" + address.insertAt(outsideAddress.pick(random)) + "|$credentials"
                2 -> "$prefix|$address|" + id.insertAt("ghijklmnopqrstuvwxyz".pick(random)) + ":$code"
                3 -> "$prefix|$address|$id:" + code.replaceAt(outsideCode.pick(random))
                4 -> "$prefix|$address|$id:" + code.dropLast(1 + random.nextInt(19))
                else -> "$good|" + randomText(1 + random.nextInt(10))
            }
            assertThrows("case $i: $broken", IllegalArgumentException::class.java) { StaffInvite.decode(broken) }
        }
    }

    private fun String.insertAt(c: Char): String = random.nextInt(length + 1).let {
        substring(0, it) + c + substring(it)
    }

    private fun String.replaceAt(c: Char): String = random.nextInt(length).let {
        substring(0, it) + c + substring(it + 1)
    }

    private fun String.pick(r: Random): Char = this[r.nextInt(length)]

    /**
     * A whole-looking backup whose work level (key rounds) is out of bounds is refused at once, never worked on:
     * Int.MAX_VALUE rounds would keep the phone busy for days. Both the older and the streamed file kinds.
     */
    @Test(timeout = 20_000)
    fun backupsWithImpossibleKeyRoundsAreRefusedAtOnce() {
        listOf(0, -1, Int.MIN_VALUE, 10_000_001, Int.MAX_VALUE).forEach { rounds ->
            val head = ByteBuffer.allocate(4 + 16 + 4).put("SBK1".toByteArray()).put(ByteArray(16)).putInt(rounds)
            val old = head.array() + ByteArray(12 + 64)
            assertThrows("SBK1 rounds $rounds", BackupCrypto.WrongPassword::class.java) {
                BackupCrypto.unlock(old, "test-password")
            }
            val streamed = "SBK2".toByteArray() + ByteArray(16) + ByteBuffer.allocate(4).putInt(rounds).array() +
                ByteArray(16 + 64)
            assertThrows("SBK2 rounds $rounds", BackupCrypto.WrongPassword::class.java) {
                BackupCrypto.unlocking(ByteArrayInputStream(streamed), "test-password").use { it.readBytes() }
            }
        }
    }

    @Test fun cutShortLockedBackupsHaveAReadableError() {
        repeat(25_000) { i ->
            val input = "SBK1".toByteArray() + ByteArray(i % 32).also(random::nextBytes)
            assertThrows("case $i", IOException::class.java) { BackupCrypto.unlock(input, "test-password") }
        }
    }

    @Test fun damagedStreamedBackupsNeverYieldPlaintext() {
        val key = BackupCrypto.newStoredKey("test-password")
        val plain = "private shop backup".toByteArray()
        val out = ByteArrayOutputStream()
        BackupCrypto.locking(out, key).use { it.write(plain) }
        val sealed = out.toByteArray()
        val headerSize = 4 + 16 + 4 + 16

        for (cut in 0 until sealed.size) {
            val failure = runCatching {
                BackupCrypto.unlockingWithKey(ByteArrayInputStream(sealed.copyOf(cut)), key).use { it.readBytes() }
            }.exceptionOrNull()
            assertFalse("truncated at $cut accepted", failure == null)
        }
        repeat(25_000) { i ->
            val damaged = sealed.copyOf()
            val position = headerSize + random.nextInt(damaged.size - headerSize)
            damaged[position] = (damaged[position].toInt() xor (1 shl random.nextInt(8))).toByte()
            val failure = runCatching {
                BackupCrypto.unlockingWithKey(ByteArrayInputStream(damaged), key).use { it.readBytes() }
            }.exceptionOrNull()
            assertFalse("corrupted case $i accepted", failure == null)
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
