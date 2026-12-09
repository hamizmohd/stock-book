package com.stockbook.app

import com.stockbook.app.util.BackupCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64

/**
 * SEC3 (Road to 10): a backup password set now is hashed with 600,000 PBKDF2 rounds (OWASP's guidance), and every
 * locked file records the rounds it was made with. A key kept from before (100,000 rounds, no rounds part) keeps
 * working and keeps writing files that open with its own rounds; old backups are checked in OldFormatsTest.
 */
class BackupKdfTest {
    private val plain = "a shop's backup".toByteArray()

    /** The round count in a locked file's header: after the 4-byte magic and the 16-byte salt. */
    private fun roundsIn(locked: ByteArray) = ByteBuffer.wrap(locked, 20, 4).int

    private fun lockedStream(storedKey: String): ByteArray {
        val out = ByteArrayOutputStream()
        BackupCrypto.locking(out, storedKey).use { it.write(plain) }
        return out.toByteArray()
    }

    /** A stored key as versions before December 2026 made it: "salt:key", 100,000 rounds. */
    private fun oldStoredKey(password: String): String {
        val salt = ByteArray(16) { it.toByte() }
        val b64 = Base64.getEncoder()
        return b64.encodeToString(salt) + ":" + b64.encodeToString(BackupCrypto.derive(password, salt, 100_000))
    }

    @Test fun aNewPasswordUses600000RoundsAndBackupsSaySo() {
        val key = BackupCrypto.newStoredKey("new-shop-2026")
        assertEquals(600_000, BackupCrypto.ROUNDS)
        assertEquals(BackupCrypto.ROUNDS, BackupCrypto.roundsOf(key))
        assertTrue(BackupCrypto.matches("new-shop-2026", key))
        assertFalse(BackupCrypto.matches("new-shop-2025", key))

        val streamed = lockedStream(key)
        assertEquals("a backup written as it goes", 600_000, roundsIn(streamed))
        assertArrayEquals(plain, BackupCrypto.unlocking(streamed.inputStream(), "new-shop-2026").readBytes())

        val whole = BackupCrypto.lock(plain, key)
        assertEquals("a backup sealed in one block", 600_000, roundsIn(whole))
        assertArrayEquals(plain, BackupCrypto.unlock(whole, "new-shop-2026"))
    }

    @Test fun aKeyKeptFromBeforeKeepsWorkingWithItsOwnRounds() {
        val key = oldStoredKey("old-shop-2025")
        assertEquals(100_000, BackupCrypto.roundsOf(key))
        assertTrue("the owner's password is still recognised", BackupCrypto.matches("old-shop-2025", key))

        // Daily backups made with the kept key say 100,000 rounds, so the password still opens them.
        val streamed = lockedStream(key)
        assertEquals(100_000, roundsIn(streamed))
        assertArrayEquals(plain, BackupCrypto.unlocking(streamed.inputStream(), "old-shop-2025").readBytes())
        val whole = BackupCrypto.lock(plain, key)
        assertEquals(100_000, roundsIn(whole))
        assertArrayEquals(plain, BackupCrypto.unlock(whole, "old-shop-2025"))
    }

    @Test fun theKeyWorkedOutFromABackupKeepsThatBackupsRounds() {
        val streamed = lockedStream(oldStoredKey("old-shop-2025"))
        val key = BackupCrypto.storedKeyFor(streamed.copyOf(24), "old-shop-2025")
        assertEquals(100_000, BackupCrypto.roundsOf(key))
        // Files locked again with it (Drive copies) open with the password.
        assertArrayEquals(plain, BackupCrypto.unlocking(lockedStream(key).inputStream(), "old-shop-2025").readBytes())
        assertArrayEquals(plain, BackupCrypto.unlockingWithKey(streamed.inputStream(), key).readBytes())
    }
}
