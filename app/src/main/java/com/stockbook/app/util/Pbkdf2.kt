package com.stockbook.app.util

import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * PBKDF2-HMAC-SHA256 (RFC 8018), the slow hash behind PINs, backup passwords and pairing codes. It gives exactly the
 * bytes of Java's `SecretKeyFactory("PBKDF2WithHmacSHA256")` with the password as UTF-8 (Pbkdf2Test checks this
 * against it and against published test vectors), so every PIN, backup and data file made before still opens.
 *
 * Why not that SecretKeyFactory: on Android it is Bouncy Castle written in Java, which a debug build runs several
 * times slower; a PIN check took about a second there. This computes each round with the phone's own HMAC
 * (BoringSSL, native code), the same number of rounds and the same strength, in a fraction of the time.
 */
object Pbkdf2 {
    private const val ALGORITHM = "HmacSHA256"
    private const val HASH_BYTES = 32

    /** [bytes] bytes of PBKDF2-HMAC-SHA256 of [password] (UTF-8) with [salt], [rounds] rounds. */
    fun sha256(password: String, salt: ByteArray, rounds: Int, bytes: Int = HASH_BYTES): ByteArray {
        require(rounds >= 1 && bytes >= 1) { "rounds and length must be positive" }
        // HMAC pads a short key with zero bytes, so an empty password is the same key as one zero byte (which
        // SecretKeySpec, unlike an empty array, accepts).
        val key = password.toByteArray(Charsets.UTF_8).takeIf { it.isNotEmpty() } ?: ByteArray(1)
        val mac = Mac.getInstance(ALGORITHM).apply { init(SecretKeySpec(key, ALGORITHM)) }
        val out = ByteArray(bytes)
        val blocks = (bytes + HASH_BYTES - 1) / HASH_BYTES
        for (block in 1..blocks) {
            val t = block(mac, salt, rounds, block)
            val at = (block - 1) * HASH_BYTES
            t.copyInto(out, at, 0, minOf(HASH_BYTES, bytes - at))
        }
        return out
    }

    /** T_i = U_1 xor U_2 xor … xor U_rounds, where U_1 = HMAC(salt || i) and U_j = HMAC(U_j-1). */
    private fun block(mac: Mac, salt: ByteArray, rounds: Int, index: Int): ByteArray {
        mac.update(salt)
        mac.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(index).array())
        val u = mac.doFinal()
        // The running xor is kept as four 8-byte numbers: four steps a round instead of thirty-two.
        val words = ByteBuffer.wrap(u).asLongBuffer()
        val t = LongArray(HASH_BYTES / Long.SIZE_BYTES) { words.get(it) }
        repeat(rounds - 1) {
            mac.update(u)
            mac.doFinal(u, 0)
            t[0] = t[0] xor words.get(0)
            t[1] = t[1] xor words.get(1)
            t[2] = t[2] xor words.get(2)
            t[3] = t[3] xor words.get(3)
        }
        return ByteBuffer.allocate(HASH_BYTES).apply { t.forEach(::putLong) }.array()
    }
}
