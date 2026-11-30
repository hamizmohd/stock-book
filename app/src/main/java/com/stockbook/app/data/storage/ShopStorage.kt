package com.stockbook.app.data.storage

import java.io.File

/**
 * Receives a snapshot one line at a time (the header first). A big shop's snapshot is tens of MB of text: writing it
 * line by line means it is never all in memory at once.
 */
fun interface SnapshotWriter {
    fun line(text: String)
}

/**
 * Where the shop's data lives: a snapshot (the whole shop) and a journal (the changes since, one per line).
 *
 * ShopData decides what to write and how to read it back; a storage only keeps lines of text. So tests can keep the
 * data in memory ([MemoryShopStorage]), and an encrypted storage can wrap [FileShopStorage] without touching ShopData.
 * Snapshots are read and written line by line, never as one string, so a big shop fits in a phone's memory.
 */
interface ShopStorage {
    /** Folder for files kept next to the data (item photos). */
    val dir: File

    /** Whether anything was ever saved here (an empty snapshot counts). */
    fun hasData(): Boolean

    /** Passes each line of the snapshot to [line], first to last. False if there is none (or it is empty). */
    fun readSnapshot(line: (String) -> Unit): Boolean

    /** Every journal line, oldest first. A torn last line (power cut) is passed on too; the reader skips it. */
    fun readJournal(f: (String) -> Unit)

    fun journalLineCount(): Int

    /**
     * The snapshot before the last one, when it is kept, line by line: opened instead (with the journal) if the
     * current snapshot is damaged. False when there is none.
     */
    fun readBackupSnapshot(line: (String) -> Unit): Boolean = false

    /** The data could not be read: keep copies aside, never overwritten, so nothing is lost. */
    fun keepUnreadable()

    /** Damaged records skipped while reading: keep a copy of them aside. */
    fun keepSkipped(lines: List<String>) {}

    /** Appends [text] (whole lines) to the journal in the background; [onError] if that fails. */
    fun append(text: String, onError: (Throwable) -> Unit)

    /**
     * Replaces the snapshot with the lines [write] writes (in the background, so it must work on copies of the data)
     * and empties the journal.
     */
    fun writeSnapshot(write: (SnapshotWriter) -> Unit, onDone: (error: Throwable?) -> Unit)

    /** Waits until every write has finished. */
    fun flush()
}
