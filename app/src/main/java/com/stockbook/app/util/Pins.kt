package com.stockbook.app.util

import com.stockbook.app.data.Db
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PINs are never stored as typed: only a salted, slow hash ("p1:<salt>:<hash>"), so a shared backup file doesn't
 * reveal anyone's PIN. Wrong guesses on the lock screen are rate-limited: after 5 wrong PINs the screen waits
 * 30 s, doubling each further 5 wrong PINs (max 15 min); the count survives restarting the app.
 */
object Pins {
    private const val ITER = 12_000
    private val rnd = SecureRandom()

    fun isHashed(stored: String) = stored.startsWith("p1:")

    fun hash(pin: String): String {
        val salt = ByteArray(12).also { rnd.nextBytes(it) }
        return "p1:" + b64(salt) + ":" + b64(derive(pin, salt))
    }

    /** True if [typed] is the PIN behind [stored] (also accepts old plain-text PINs until they are converted). */
    fun matches(typed: String, stored: String): Boolean {
        if (stored.isEmpty() || typed.isEmpty()) return false
        if (!isHashed(stored)) return MessageDigest.isEqual(typed.toByteArray(), stored.toByteArray())
        val p = stored.split(':'); if (p.size != 3) return false
        return MessageDigest.isEqual(derive(typed, unb64(p[1])), unb64(p[2]))
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, ITER, 256)).encoded

    private fun b64(b: ByteArray) = Base64.getEncoder().withoutPadding().encodeToString(b)
    private fun unb64(s: String) = Base64.getDecoder().decode(s)

    /** Converts any plain-text PINs (from older versions or old backups) into hashes. */
    fun upgradeStored() {
        val s = Db.settings
        if (s.pin.isNotEmpty() && !isHashed(s.pin)) Db.updateSettings { it.copy(pin = hash(it.pin)) }
        Db.staff.filter { it.pin.isNotEmpty() && !isHashed(it.pin) }.forEach { Db.saveStaff(it.copy(pin = hash(it.pin))) }
    }

    // ---------- wrong-guess limit ----------

    /** Milliseconds to wait before the next PIN may be tried (0 = may try now). */
    fun waitMs(now: Long = System.currentTimeMillis()): Long = (Db.settings.pinLockUntil - now).coerceAtLeast(0)

    fun recordFailure(now: Long = System.currentTimeMillis()) {
        val fails = Db.settings.pinFails + 1
        val lock = if (fails % 5 == 0) {
            val rounds = fails / 5 // 1st round 30 s, then 60 s, 120 s … max 15 min
            now + (30_000L shl (rounds - 1).coerceAtMost(5)).coerceAtMost(15 * 60_000L)
        } else Db.settings.pinLockUntil
        Db.updateSettings { it.copy(pinFails = fails, pinLockUntil = lock) }
    }

    fun recordSuccess() { if (Db.settings.pinFails != 0) Db.updateSettings { it.copy(pinFails = 0, pinLockUntil = 0) } }
}
