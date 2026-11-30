package com.stockbook.app

import com.stockbook.app.data.storage.EncryptedShopStorage
import com.stockbook.app.data.storage.SnapshotWriter
import com.stockbook.app.util.DataCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The encrypted data file written and read in sealed pieces (a big shop is never one string in memory): a snapshot
 * round-trips through many pieces, a file cut short or with pieces moved or swapped in from another snapshot is
 * refused (so the previous snapshot opens instead), and files sealed as one piece by older versions still open.
 */
class SealedSnapshotTest {
    private val key = DataCrypto.newKey()

    private fun dir(): File = Files.createTempDirectory("sealed").toFile()

    /** About 3 MB of snapshot lines: a dozen sealed pieces. */
    private val lines = listOf("""{"version":3,"settings":{}}""") +
        (1..12_000).map { "entries\t$it\t$it\t" + """{"id":"e$it","remark":"${"x".repeat(220)}"}""" }

    private fun EncryptedShopStorage.write(lines: List<String>) {
        var err: Throwable? = null
        writeSnapshot({ out -> lines.forEach(out::line) }) { err = it }
        flush()
        err?.let { throw it }
    }

    private fun EncryptedShopStorage.lines(): List<String> = buildList {
        readSnapshot { if (it.isNotEmpty()) add(it) }
    }

    private fun file(d: File) = File(d, EncryptedShopStorage.SNAPSHOT)

    @Test fun aBigSnapshotRoundTripsThroughManyPieces() {
        val s = EncryptedShopStorage(dir(), key)
        s.write(lines)
        val raw = file(s.dir).readLines()
        assertTrue("sealed in pieces", raw.size > 10)
        assertTrue(raw.first().startsWith("SBENC2 "))
        assertFalse("nothing readable on disk", raw.any { it.contains("entries\t") })
        assertEquals(lines, s.lines())
    }

    @Test fun aFileCutShortIsRefusedAndThePreviousSnapshotIsKept() {
        val d = dir()
        val s = EncryptedShopStorage(d, key)
        s.write(listOf("""{"version":3}""", "old"))
        s.write(lines)
        // Lose the end marker and the last piece, as a disk failure might.
        val raw = file(d).readLines()
        file(d).writeText(raw.dropLast(2).joinToString("\n"))
        assertTrue(runCatching { s.lines() }.isFailure)
        assertEquals(
            listOf("""{"version":3}""", "old"),
            buildList {
                s.readBackupSnapshot { if (it.isNotEmpty()) add(it) }
            },
        )
    }

    @Test fun piecesMovedOrTakenFromAnotherSnapshotAreRefused() {
        val d = dir()
        val s = EncryptedShopStorage(d, key)
        s.write(lines)
        val raw = file(d).readLines().toMutableList()
        val swapped = raw.toMutableList().apply { add(1, removeAt(2)) }
        file(d).writeText(swapped.joinToString("\n"))
        assertTrue("two pieces swapped", runCatching { s.lines() }.isFailure)
        val other = EncryptedShopStorage(dir(), key).apply { write(lines) }
        val mixed = raw.toMutableList().apply { this[1] = file(other.dir).readLines()[1] }
        file(d).writeText(mixed.joinToString("\n"))
        assertTrue("a piece from another snapshot", runCatching { s.lines() }.isFailure)
    }

    @Test fun aSnapshotSealedAsOnePieceByAnOlderVersionStillOpens() {
        val d = dir()
        val text = lines.joinToString("\n", postfix = "\n")
        file(d).writeText(DataCrypto.seal(key, text.toByteArray(), "snapshot"))
        assertEquals(lines, EncryptedShopStorage(d, key).lines())
    }

    @Test fun nothingIsReadWithAnotherKey() {
        val d = dir()
        EncryptedShopStorage(d, key).write(lines)
        assertTrue(runCatching { EncryptedShopStorage(d, DataCrypto.newKey()).lines() }.isFailure)
        // The writer hands out lines one at a time.
        val seen = ArrayList<String>()
        val w = SnapshotWriter { seen += it }
        w.line("a")
        assertEquals(listOf("a"), seen)
    }
}
