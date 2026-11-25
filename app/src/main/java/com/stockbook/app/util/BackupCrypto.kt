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
 * the password) in the shop settings as "salt:key". That key only travels inside encrypted backups.
 */
object BackupCrypto {
    private val MAGIC = "SBK1".toByteArray()
    const val ROUNDS = 100_000
    const val MIN_PASSWORD = 6

    class WrongPassword : Exception("Wrong backup password")

    class NeedsPassword : Exception("This backup is locked with a password")

    /** Whether [bytes] is a password-protected backup. */
    fun isLocked(bytes: ByteArray): Boolean = bytes.size > MAGIC.size && MAGIC.indices.all { bytes[it] == MAGIC[it] }

    /** A new stored key for [password] (with a fresh random salt), to keep in the settings. */
    fun newStoredKey(password: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val b64 = Base64.getEncoder()
        return b64.encodeToString(salt) + ":" + b64.encodeToString(derive(password, salt, ROUNDS))
    }

    /** Encrypts [plain] with a key made by [newStoredKey]. */
    fun lock(plain: ByteArray, storedKey: String): ByteArray {
        val (saltB64, keyB64) = storedKey.split(':', limit = 2)
        val salt = Base64.getDecoder().decode(saltB64)
        val key = Base64.getDecoder().decode(keyB64)
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        val body = c.doFinal(plain)
        return ByteBuffer.allocate(MAGIC.size + salt.size + 4 + nonce.size + body.size)
            .put(MAGIC).put(salt).putInt(ROUNDS).put(nonce).put(body).array()
    }

    /** Decrypts a backup made by [lock]. Throws [WrongPassword] for a wrong password or a damaged file. */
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
        require(isLocked(locked)) { "Not a locked backup" }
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
            throw WrongPassword()
        }
    }

    /** True if [password] is the backup password behind [storedKey] (made by [newStoredKey]); false if none is set. */
    fun matches(password: String, storedKey: String): Boolean = runCatching {
        if (storedKey.isBlank() || password.isEmpty()) return false
        val (salt, key) = keyParts(storedKey)
        java.security.MessageDigest.isEqual(derive(password, salt, ROUNDS), key)
    }.getOrDefault(false)

    /** The salt and the derived key in a key made by [newStoredKey]. */
    fun keyParts(storedKey: String): Pair<ByteArray, ByteArray> {
        val (saltB64, keyB64) = storedKey.split(':', limit = 2)
        return Base64.getDecoder().decode(saltB64) to Base64.getDecoder().decode(keyB64)
    }

    fun derive(password: String, salt: ByteArray, rounds: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, rounds, 256)).encoded
}
