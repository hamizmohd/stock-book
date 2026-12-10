package com.stockbook.app.util

import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.data.repo.StaffRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * PINs are never stored as typed: only a salted, slow hash ("p2:<rounds>:<salt>:<hash>", PBKDF2-HMAC-SHA256), so a
 * shared backup file doesn't reveal anyone's PIN at a glance. Wrong guesses on the lock screen are rate-limited:
 * after 5 wrong PINs the screen waits 30 s, doubling each further 5 wrong PINs (max 15 min); the count survives
 * restarting the app, and the wait is timed on the phone's uptime clock, so changing the date doesn't shorten it.
 *
 * What this does and doesn't protect: a 4-digit PIN has only 10,000 possibilities, so someone who has a copy of the
 * data file or a backup can still try them all on a computer; more rounds only make that slower (seconds became
 * minutes). The PIN is a lock for the app on a shared phone, not encryption of the data.
 *
 * Older hashes ("p1:<salt>:<hash>", 12,000 rounds) still open the app and are replaced by a current one the next
 * time that PIN is typed correctly ([strengthened]).
 */
object Pins {
    /**
     * Rounds for new hashes, eight times the first version's 12,000: about a seventh of a second per try on a budget
     * phone ([Pbkdf2], measured on a vivo V2507 in December 2026; a debug build is several times slower), so checks
     * run off the screen's thread ([matchAll]).
     */
    const val ROUNDS = 100_000
    private const val ROUNDS_V1 = 12_000
    private const val SALT_BYTES = 16
    private val rnd = SecureRandom()

    fun isHashed(stored: String) = stored.startsWith("p1:") || stored.startsWith("p2:")

    fun hash(pin: String): String {
        val salt = ByteArray(SALT_BYTES).also { rnd.nextBytes(it) }
        return "p2:$ROUNDS:" + b64(salt) + ":" + b64(derive(pin, salt, ROUNDS))
    }

    /** Rounds used by a stored hash (0 = not a hash this version understands). */
    private fun roundsOf(stored: String): Int = when {
        stored.startsWith("p1:") -> ROUNDS_V1

        // The count comes from the data file: refuse absurd values instead of hanging the lock screen on them.
        stored.startsWith("p2:") -> stored.split(':').getOrNull(1)?.toIntOrNull()?.takeIf { it in 1_000..5_000_000 }
            ?: 0

        else -> 0
    }

    /**
     * Call after [typed] opened [stored]: returns a current-strength hash to store instead when [stored] is an older
     * or plain one, or null when it is already current.
     */
    fun strengthened(typed: String, stored: String): String? =
        if (stored.startsWith("p2:") && roundsOf(stored) >= ROUNDS) null else hash(typed)

    /** True if [typed] is the PIN behind [stored] (also accepts old plain-text PINs until they are converted). */
    fun matches(typed: String, stored: String): Boolean = when {
        stored.isEmpty() || typed.isEmpty() -> false
        !isHashed(stored) -> MessageDigest.isEqual(typed.toByteArray(), stored.toByteArray())
        else -> matchesHash(typed, stored)
    }

    /**
     * Which of [stored] (the owner's and the staff's PINs) [typed] opens, one answer per hash, checked all at once on
     * the phone's cores. Each check is deliberately slow; one after another on the screen's thread, a shop with five
     * staff kept the lock screen frozen for seconds after the last digit (6.4 s in a debug build). Every hash is always checked, so how long it takes
     * doesn't tell whose PIN was typed. Suspends while the cores work: the screen keeps drawing.
     */
    suspend fun matchAll(typed: String, stored: List<String>): List<Boolean> = coroutineScope {
        stored.map { s -> async(Dispatchers.Default) { matches(typed, s) } }.awaitAll()
    }

    /** Loads the hashing code before the first PIN is typed (cold, the first check took half as long again). */
    fun warmUp() {
        runCatching { derive("0000", ByteArray(SALT_BYTES), 1) }
    }

    /** A typed PIN against a stored hash: p1:<salt>:<hash> or p2:<rounds>:<salt>:<hash>. */
    private fun matchesHash(typed: String, stored: String): Boolean {
        val rounds = roundsOf(stored)
        val p = stored.split(':')
        val parts = when {
            rounds == 0 -> null
            stored.startsWith("p1:") && p.size == 3 -> p[1] to p[2]
            stored.startsWith("p2:") && p.size == 4 -> p[2] to p[3]
            else -> null
        } ?: return false
        return runCatching {
            MessageDigest.isEqual(derive(typed, unb64(parts.first), rounds), unb64(parts.second))
        }.getOrDefault(false)
    }

    private fun derive(pin: String, salt: ByteArray, rounds: Int): ByteArray = Pbkdf2.sha256(pin, salt, rounds)

    private fun b64(b: ByteArray) = Base64.getEncoder().withoutPadding().encodeToString(b)
    private fun unb64(s: String) = Base64.getDecoder().decode(s)

    /** Converts any plain-text PINs (from older versions or old backups) into hashes. */
    fun upgradeStored(settings: SettingsRepository, staff: StaffRepository) {
        val s = settings.current
        if (s.pin.isNotEmpty() && !isHashed(s.pin)) settings.update { it.copy(pin = hash(it.pin)) }
        staff.all.filter {
            it.pin.isNotEmpty() && !isHashed(it.pin)
        }.forEach { staff.save(it.copy(pin = hash(it.pin))) }
    }

    // ---------- wrong-guess limit ----------

    /** The longest wait after wrong PINs. */
    const val MAX_WAIT_MS = 15 * 60_000L

    /**
     * The phone's uptime clock (time since it was switched on, counting sleep), which the user can't set. Plain JVM
     * tests have no Android clock and use the JVM's steady clock instead.
     */
    fun uptime(): Long = runCatching { android.os.SystemClock.elapsedRealtime() }
        .getOrElse { System.nanoTime() / 1_000_000 }

    /**
     * Milliseconds to wait before the next PIN may be tried (0 = may try now). Timed on the uptime clock ([up]), which
     * the user can't change, so setting the date forward doesn't end the wait. A restart sets the uptime clock back
     * to 0: when the phone's [boot] count shows one (T6), or the uptime is below the wait's start, the whole wait
     * starts again from now. No restart, date change or clock change makes a wait shorter.
     */
    fun waitMs(
        settings: SettingsRepository,
        now: Long = System.currentTimeMillis(),
        up: Long = uptime(),
        boot: Int = settings.bootCount(),
    ): Long {
        val s = settings.current
        val restarted = (boot >= 0 && s.pinLockBoot >= 0 && boot != s.pinLockBoot) || up < s.pinLockStart
        val left = when {
            s.pinLockUntil == 0L -> 0L

            // A wait started by an older version.
            s.pinLockMs == 0L -> (s.pinLockUntil - now).coerceAtMost(MAX_WAIT_MS)

            restarted -> {
                settings.update { it.copy(pinLockStart = up, pinLockBoot = boot, pinLockUntil = now + it.pinLockMs) }
                s.pinLockMs
            }

            else -> s.pinLockStart + s.pinLockMs - up
        }
        return left.coerceAtLeast(0)
    }

    fun recordFailure(
        settings: SettingsRepository,
        now: Long = System.currentTimeMillis(),
        up: Long = uptime(),
        boot: Int = settings.bootCount(),
    ) {
        val fails = settings.current.pinFails + 1
        if (fails % 5 == 0) {
            val rounds = fails / 5 // 1st round 30 s, then 60 s, 120 s … max 15 min
            val wait = (30_000L shl (rounds - 1).coerceAtMost(5)).coerceAtMost(MAX_WAIT_MS)
            settings.update {
                it.copy(
                    pinFails = fails,
                    pinLockUntil = now + wait,
                    pinLockMs = wait,
                    pinLockStart = up,
                    pinLockBoot = boot,
                )
            }
        } else {
            settings.update { it.copy(pinFails = fails) }
        }
    }

    /**
     * [who] ([com.stockbook.app.data.OWNER_PIN] or a staff id) just opened the app with [typed]: remembers whether that
     * PIN is too easy to guess, so Home can ask for a better one ([com.stockbook.app.data.Settings.easyPins]).
     */
    fun noteEasy(settings: SettingsRepository, who: String, typed: String) {
        val easy = EasyGuess.pin(typed)
        if (easy != who in settings.current.easyPins) {
            settings.update { it.copy(easyPins = if (easy) it.easyPins + who else it.easyPins - who) }
        }
    }

    /** [who]'s PIN was changed (to one that isn't easy: those are refused) or removed. */
    fun changed(settings: SettingsRepository, who: String) {
        if (who in settings.current.easyPins) settings.update { it.copy(easyPins = it.easyPins - who) }
    }

    fun recordSuccess(settings: SettingsRepository) {
        if (settings.current.pinFails != 0 || settings.current.pinLockUntil != 0L) {
            settings.update {
                it.copy(pinFails = 0, pinLockUntil = 0, pinLockMs = 0, pinLockStart = 0, pinLockBoot = -1)
            }
        }
    }
}
