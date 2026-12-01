package com.stockbook.app.data.storage

import java.io.File
import java.nio.file.Files

/** Keeps the snapshot and journal in memory (tests). Writes happen at once, so there is nothing to wait for. */
class MemoryShopStorage : ShopStorage {
    var snapshot: String? = null
    val journal = StringBuilder()

    override val dir: File by lazy { Files.createTempDirectory("shop").toFile() }

    override fun hasData() = snapshot != null || journal.isNotEmpty()

    override fun readSnapshot(line: (String) -> Unit): Boolean {
        val text = snapshot?.takeIf { it.isNotEmpty() } ?: return false
        text.lineSequence().forEach(line)
        return true
    }

    override fun readJournal(f: (String) -> Unit) = journal.lines().filter { it.isNotEmpty() }.forEach(f)

    override fun journalLineCount() = journal.lines().count { it.isNotEmpty() }

    override fun keepUnreadable() = Unit

    override fun append(text: String, onError: (Throwable) -> Unit) {
        journal.append(text)
    }

    override fun writeSnapshot(write: (SnapshotWriter) -> Unit, onDone: (error: Throwable?) -> Unit) {
        snapshot = buildString { write { append(it).append('\n') } }
        journal.clear()
        JournalEpoch.ofHeader(snapshot?.substringBefore('\n'))?.let {
            journal.append(JournalEpoch.line(it)).append('\n')
        }
        onDone(null)
    }

    override fun flush() = Unit
}
