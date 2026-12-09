package com.stockbook.app.data.cloud

import com.stockbook.app.util.BackupCrypto
import java.security.SecureRandom

/**
 * The recovery code: opens the shop's Drive copies when the backup password is forgotten. 20 characters (100 bits)
 * from letters and digits that can't be mistaken for each other (no I, O, 0 or 1), shown in four groups of five.
 */
object RecoveryCode {
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val LENGTH = 20
    private const val GROUP = 5

    /** A new random code, grouped for reading: "ABCDE-FGHJK-LMNPQ-RSTUV". */
    fun generate(random: SecureRandom = SecureRandom()): String =
        (1..LENGTH).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("").chunked(GROUP).joinToString("-")

    /** The code as typed, made comparable: capitals, without spaces or dashes. */
    fun normalize(typed: String): String = typed.uppercase().filter { it.isLetterOrDigit() }

    /** Whether [typed] could be a code (right length, only its characters), to say so before anything is tried. */
    fun looksValid(typed: String): Boolean =
        normalize(typed).let { c -> c.length == LENGTH && c.all { it in ALPHABET } }

    /** The key the recovery file is locked with ([CloudBackup]), made from the code as [normalize] gives it. */
    fun storedKey(code: String): String = BackupCrypto.newStoredKey(normalize(code))
}
