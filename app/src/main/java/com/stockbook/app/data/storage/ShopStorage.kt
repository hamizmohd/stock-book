package com.stockbook.app.data.storage

import java.io.File

/**
 * Where the shop's data lives: a snapshot (the whole shop) and a journal (the changes since, one per line).
 *
 * ShopData decides what to write and how to read it back; a storage only keeps text. So tests can keep the data in memory
 * ([MemoryShopStorage]), and an encrypted storage can wrap [FileShopStorage] without touching ShopData.
 */
interface ShopStorage {
    /** Folder for files kept next to the data (item photos). */
    val dir: File

    /** Whether anything was ever saved here (an empty snapshot counts). */
    fun hasData(): Boolean

    /** The snapshot's text, or null if there is none (or it is empty). */
    fun readSnapshot(): String?

    /** Every journal line, oldest first. A torn last line (power cut) is passed on too; the reader skips it. */
    fun readJournal(f: (String) -> Unit)

    fun journalLineCount(): Int

    /**
     * The snapshot before the last one, when it is kept: opened instead (with the journal) if the current snapshot
     * is damaged. Null when there is none.
     */
    fun readBackupSnapshot(): String? = null

    /** The data could not be read: keep copies aside, never overwritten, so nothing is lost. */
    fun keepUnreadable()

    /** Damaged records skipped while reading: keep a copy of them aside. */
    fun keepSkipped(lines: List<String>) {}

    /** Appends [text] (whole lines) to the journal in the background; [onError] if that fails. */
    fun append(text: String, onError: (Throwable) -> Unit)

    /** Replaces the snapshot with [make]() (built in the background) and empties the journal. */
    fun writeSnapshot(make: () -> String, onDone: (error: Throwable?) -> Unit)

    /** Waits until every write has finished. */
    fun flush()
}
