package com.stockbook.app.util

import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-protected backups. Backup files get shared over WhatsApp and Drive; with a backup password they can
 * only be read by someone who knows it.
 *
 * File format: "SBK1", then the 16-byte salt, the PBKDF2 round count (4 bytes), the 12-byte nonce, then the
 * backup (the usual .zip or .json bytes) encrypted with AES-256-GCM. The key is PBKDF2-HMAC-SHA256 of the
 * password and salt, as for PINs (util/Pins.kt). GCM also detects a wrong password or a damaged file.
 *
 * Daily automatic backups run with nobody there to type the password, so the phone keeps the derived key (never
 * the password) in the shop settings as "salt:key:rounds". That key only travels inside encrypted backups. Keys
 * made before December 2026 have no rounds part: they were made with [OLD_ROUNDS], and keep being used with them.
 *
 * Every locked file records the round count it was made with, so raising [ROUNDS] never stops an older backup
 * opening.
 */
object BackupCrypto {
    private val MAGIC = "SBK1".toByteArray()

    /** Locked backups written as they go, in sealed pieces ([locking]). */
    private val MAGIC2 = "SBK2".toByteArray()

    /**
     * PBKDF2-HMAC-SHA256 rounds for a backup password set from December 2026 on: OWASP's 2023 guidance, so a stolen
     * backup or data key file costs an attacker 6 times more per guess than before. About half a second on a low-end
     * phone, paid only when the password is set or typed (daily backups use the stored key).
     */
    const val ROUNDS = 600_000

    /** Rounds of a stored key made before December 2026 ("salt:key", no rounds part). */
    const val OLD_ROUNDS = 100_000
    const val MIN_PASSWORD = 6

    /** Bytes per sealed piece of an SBK2 backup. */
    private const val PIECE = 1 shl 20

    class WrongPassword(cause: Throwable? = null) : Exception("Wrong backup password", cause)

    class NeedsPassword : Exception("This backup is locked with a password")

    /** Whether [bytes] (a whole backup, or at least its first 4 bytes) is a password-protected backup. */
    fun isLocked(bytes: ByteArray): Boolean = starts(bytes, MAGIC) || starts(bytes, MAGIC2)

    private fun starts(bytes: ByteArray, magic: ByteArray) =
        bytes.size >= magic.size && magic.indices.all { bytes[it] == magic[it] }

    /**
     * A locked backup written as it goes ("SBK2"), so a big shop's backup is never all in memory: "SBK2", the 16-byte
     * salt, the round count (4 bytes), a random 16-byte file id, then pieces of up to 1 MB, each a 4-byte length and
     * the 12-byte nonce plus AES-256-GCM of the piece. Each piece's additional data is the file id, its number and
     * whether it is the last, so pieces can't be moved, dropped, mixed with another file's or cut off: a backup that
     * doesn't end with its last piece is refused. Closing the stream writes the last piece.
     */
    fun locking(out: java.io.OutputStream, storedKey: String): java.io.OutputStream {
        val (salt, key) = keyParts(storedKey)
        val id = ByteArray(16).also { SecureRandom().nextBytes(it) }
        out.write(MAGIC2)
        out.write(salt)
        out.write(ByteBuffer.allocate(4).putInt(roundsOf(storedKey)).array())
        out.write(id)
        return object : java.io.OutputStream() {
            private val buf = ByteArray(PIECE)
            private var n = 0
            private var index = 0L
            private var closed = false

            private fun seal(last: Boolean) {
                val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                c.updateAAD(pieceData(id, index++, last))
                val body = c.doFinal(buf, 0, n)
                out.write(ByteBuffer.allocate(4).putInt(nonce.size + body.size).array())
                out.write(nonce)
                out.write(body)
                n = 0
            }

            override fun write(b: Int) {
                if (n == buf.size) seal(last = false)
                buf[n++] = b.toByte()
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                var o = off
                var left = len
                while (left > 0) {
                    if (n == buf.size) seal(last = false)
                    val k = minOf(left, buf.size - n)
                    System.arraycopy(b, o, buf, n, k)
                    n += k
                    o += k
                    left -= k
                }
            }

            override fun flush() = out.flush()

            override fun close() {
                if (closed) return
                closed = true
                seal(last = true)
                out.close()
            }
        }
    }

    private fun pieceData(id: ByteArray, index: Long, last: Boolean): ByteArray =
        ByteBuffer.allocate(id.size + 9).put(id).putLong(index).put(if (last) 1 else 0).array()

    /**
     * Reads a locked backup as it goes, with the backup password. Old SBK1 backups (one sealed block) are read whole
     * and decrypted at once. Throws [WrongPassword] for a wrong password, an [java.io.IOException] for a damaged or
     * cut-short file.
     */
    fun unlocking(input: java.io.InputStream, password: String): java.io.InputStream =
        opening(input) { salt, rounds -> derive(password, salt, rounds) }

    /** As [unlocking], with the key kept in the settings: checks a backup just written without asking the password. */
    fun unlockingWithKey(input: java.io.InputStream, storedKey: String): java.io.InputStream =
        opening(input) { salt, _ ->
            val (keySalt, key) = keyParts(storedKey)
            if (!salt.contentEquals(keySalt)) throw WrongPassword()
            key
        }

    private fun opening(
        input: java.io.InputStream,
        keyFor: (salt: ByteArray, rounds: Int) -> ByteArray,
    ): java.io.InputStream {
        val data = java.io.DataInputStream(input)
        val magic = ByteArray(4).also { data.readFully(it) }
        if (magic.contentEquals(MAGIC)) return (magic + data.readBytes()).let { open(it, keyFor) }.inputStream()
        require(magic.contentEquals(MAGIC2)) { "Not a locked backup" }
        val salt = ByteArray(16).also { data.readFully(it) }
        val rounds = data.readInt()
        if (rounds !in 1..10_000_000) throw WrongPassword()
        val id = ByteArray(16).also { data.readFully(it) }
        val key = keyFor(salt, rounds)
        return object : java.io.InputStream() {
            private var piece = ByteArray(0)
            private var pos = 0
            private var index = 0L
            private var ended = false

            /** Reads and opens the next piece; false at the end (after the last piece). */
            private fun next(): Boolean {
                if (ended) return false
                val len = runCatching { data.readInt() }.getOrElse { damaged("The backup file is cut short") }
                if (len !in 28..(PIECE + 28)) damaged("The backup file is damaged")
                val sealed = ByteArray(len).also { data.readFully(it) }
                // The first piece not opening means the wrong password; a later one, a damaged file.
                val opened = openPiece(sealed)
                    ?: if (index == 0L) throw WrongPassword() else damaged("The backup file is damaged")
                index++
                piece = opened.first
                pos = 0
                if (opened.second) {
                    ended = true
                    if (data.read() != -1) damaged("The backup file has more than expected")
                }
                return true
            }

            /** The piece's bytes and whether it is the last one, or null if it doesn't open. */
            private fun openPiece(sealed: ByteArray): Pair<ByteArray, Boolean>? =
                listOf(false, true).firstNotNullOfOrNull { last ->
                    runCatching {
                        val c = Cipher.getInstance("AES/GCM/NoPadding")
                        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed, 0, 12))
                        c.updateAAD(pieceData(id, index, last))
                        c.doFinal(sealed, 12, sealed.size - 12) to last
                    }.getOrNull()
                }

            private fun damaged(why: String): Nothing = throw java.io.IOException(why)

            override fun read(): Int {
                while (pos == piece.size) if (!next()) return -1
                return piece[pos++].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (pos == piece.size) if (!next()) return -1
                val k = minOf(len, piece.size - pos)
                System.arraycopy(piece, pos, b, off, k)
                pos += k
                return k
            }

            override fun close() = data.close()
        }
    }

    /** A new stored key for [password] (with a fresh random salt), to keep in the settings. */
    fun newStoredKey(password: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val b64 = Base64.getEncoder()
        return b64.encodeToString(salt) + ":" + b64.encodeToString(derive(password, salt, ROUNDS)) + ":" + ROUNDS
    }

    /** Encrypts [plain] with a key made by [newStoredKey]. */
    fun lock(plain: ByteArray, storedKey: String): ByteArray {
        val (salt, key) = keyParts(storedKey)
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        val body = c.doFinal(plain)
        return ByteBuffer.allocate(MAGIC.size + salt.size + 4 + nonce.size + body.size)
            .put(MAGIC).put(salt).putInt(roundsOf(storedKey)).put(nonce).put(body).array()
    }

    /** Decrypts a backup made by [lock]. A cut-short file gives an I/O error; a bad tag gives [WrongPassword]. */
    fun unlock(locked: ByteArray, password: String): ByteArray = open(locked) { salt, rounds ->
        derive(password, salt, rounds)
    }

    /**
     * Decrypts a backup made by [lock] with the key kept in the settings ([newStoredKey]), without asking for the
     * password: used to check a backup just written. Throws [WrongPassword] if it was locked with another password.
     */
    fun unlockWithKey(locked: ByteArray, storedKey: String): ByteArray = open(locked) { salt, _ ->
        val (keySalt, key) = keyParts(storedKey)
        if (!salt.contentEquals(keySalt)) throw WrongPassword()
        key
    }

    private fun open(locked: ByteArray, keyFor: (salt: ByteArray, rounds: Int) -> ByteArray): ByteArray {
        require(starts(locked, MAGIC)) { "Not an SBK1 backup" }
        if (locked.size < MAGIC.size + 16 + 4 + 12 + 16) {
            cutShort()
        }
        val buf = ByteBuffer.wrap(locked, MAGIC.size, locked.size - MAGIC.size)
        val salt = ByteArray(16).also { buf.get(it) }
        val rounds = buf.int
        if (rounds !in 1..10_000_000) throw WrongPassword()
        val nonce = ByteArray(12).also { buf.get(it) }
        val body = ByteArray(buf.remaining()).also { buf.get(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyFor(salt, rounds), "AES"), GCMParameterSpec(128, nonce))
        return try {
            c.doFinal(body)
        } catch (e: AEADBadTagException) {
            throw WrongPassword(e)
        }
    }

    private fun cutShort(): Nothing = throw java.io.IOException("The backup file is cut short")

    /** True if [password] is the backup password behind [storedKey] (made by [newStoredKey]); false if none is set. */
    fun matches(password: String, storedKey: String): Boolean = runCatching {
        if (storedKey.isBlank() || password.isEmpty()) return false
        val (salt, key) = keyParts(storedKey)
        java.security.MessageDigest.isEqual(derive(password, salt, roundsOf(storedKey)), key)
    }.getOrDefault(false)

    /**
     * The stored key ([newStoredKey]'s form) that [password] gives for a locked backup starting with [head] (its first
     * 24 bytes or more: magic, salt, rounds). Worked out once, it opens that backup and every other file locked with
     * the same key ([unlockingWithKey]) without repeating the slow key derivation for each. Whether the password is
     * right shows when a file is opened with it.
     */
    fun storedKeyFor(head: ByteArray, password: String): String {
        require(isLocked(head) && head.size >= MAGIC.size + 16 + 4) { "Not a locked backup" }
        val buf = ByteBuffer.wrap(head, MAGIC.size, 20)
        val salt = ByteArray(16).also { buf.get(it) }
        val rounds = buf.int
        if (rounds !in 1..10_000_000) throw WrongPassword()
        val b64 = Base64.getEncoder()
        return b64.encodeToString(salt) + ":" + b64.encodeToString(derive(password, salt, rounds)) + ":" + rounds
    }

    /** The salt and the derived key in a key made by [newStoredKey]. */
    fun keyParts(storedKey: String): Pair<ByteArray, ByteArray> {
        val parts = storedKey.split(':')
        return Base64.getDecoder().decode(parts[0]) to Base64.getDecoder().decode(parts[1])
    }

    /** The PBKDF2 rounds a stored key was made with: written into every file locked with it, so it opens again. */
    fun roundsOf(storedKey: String): Int =
        storedKey.split(':').getOrNull(2)?.toIntOrNull()?.takeIf { it in 1..10_000_000 } ?: OLD_ROUNDS

    fun derive(password: String, salt: ByteArray, rounds: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, rounds, 256)).encoded
}
