package com.stockbook.app

import com.stockbook.app.util.Pbkdf2
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.HexFormat
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.random.Random

/**
 * The PIN, backup-password and pairing-code hash moved from Java's PBKDF2 to [Pbkdf2] (native HMAC, much faster in a
 * debug build). It must give exactly the same bytes, or PINs, backups and encrypted data files made before would no
 * longer open.
 */
class Pbkdf2Test {
    private fun hex(s: String) = HexFormat.of().parseHex(s.replace(" ", ""))

    private fun java(password: String, salt: ByteArray, rounds: Int, bytes: Int = 32) =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, rounds, bytes * 8)).encoded

    @Test fun publishedTestVectors() {
        val salt = "salt".toByteArray()
        assertArrayEquals(
            hex("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b"),
            Pbkdf2.sha256("password", salt, 1),
        )
        assertArrayEquals(
            hex("ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43"),
            Pbkdf2.sha256("password", salt, 2),
        )
        assertArrayEquals(
            hex("c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a"),
            Pbkdf2.sha256("password", salt, 4096),
        )
        // RFC 7914 section 11: two blocks of output.
        assertArrayEquals(
            hex(
                "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc" +
                    "49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783",
            ),
            Pbkdf2.sha256("passwd", salt, 1, bytes = 64),
        )
    }

    @Test fun sameBytesAsJavasPbkdf2ForPinsPasswordsAndCodes() {
        val r = Random(20261209)
        val samples = listOf("7391", "0000", "a", "correct horse battery", "पासवर्ड123", "café ☕ 🔐", "ABCD-EFGH-JK") +
            List(40) { String(CharArray(r.nextInt(1, 30)) { (r.nextInt(32, 0x2FFF)).toChar() }) }
        samples.forEachIndexed { i, pw ->
            val salt = r.nextBytes(if (i % 3 == 0) 12 else 16)
            val rounds = listOf(1, 2, 3, 1_000, 12_000)[i % 5]
            val bytes = listOf(32, 32, 16, 48, 64)[i % 5]
            val mine = Pbkdf2.sha256(pw, salt, rounds, bytes)
            assertArrayEquals("'$pw', $rounds rounds", java(pw, salt, rounds, bytes), mine)
        }
        // The real round counts: PINs (100,000) and backup passwords (600,000).
        val salt = r.nextBytes(16)
        assertArrayEquals(java("7391", salt, 100_000), Pbkdf2.sha256("7391", salt, 100_000))
        assertArrayEquals(java("my backup pw", salt, 600_000), Pbkdf2.sha256("my backup pw", salt, 600_000))
    }

    @Test fun anEmptyPasswordIsHashedLikeJavasToo() {
        val salt = ByteArray(16) { it.toByte() }
        assertArrayEquals(java("", salt, 5), Pbkdf2.sha256("", salt, 5))
        assertEquals(32, Pbkdf2.sha256("", salt, 1).size)
    }
}
