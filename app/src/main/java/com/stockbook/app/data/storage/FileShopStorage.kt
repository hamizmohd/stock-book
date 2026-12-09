package com.stockbook.app.data.storage

import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * The phone's files: `stockbook.json` (snapshot) and `stockbook.log` (journal) in [dir], plus the previous snapshot
 * as `stockbook.json.bak`. Writes run one after another on a single background thread, so saving never blocks the
 * screen and never reorders lines, and each write is forced onto the disk ([DiskWrite]) before the next.
 */
class FileShopStorage(
    override val dir: File,
    snapName: String = SNAPSHOT,
    logName: String = JOURNAL,
    /** Whether a journal line is complete, as reading it decides ([ShopFileReader] skips any other). */
    private val isWholeLine: (String) -> Boolean = ::isRecordLine,
) : ShopStorage {
    private val snap = File(dir, snapName)
    private val log = File(dir, logName)
    private val bak = File(dir, "$snapName.bak")

    override fun hasData() = snap.exists() || log.exists() || bak.exists()

    // No snapshot but a previous one: the power went off between moving the old snapshot aside and moving the new
    // one in. The journal still belongs to the previous snapshot then, so the two together are complete.
    override fun readSnapshot(line: (String) -> Unit): Boolean = when {
        snap.exists() && snap.length() > 0 -> readLines(snap, line)
        bak.exists() && bak.length() > 0 -> readLines(bak, line)
        else -> false
    }

    override fun readBackupSnapshot(line: (String) -> Unit): Boolean =
        snap.exists() && bak.exists() && bak.length() > 0 && readLines(bak, line)

    private fun readLines(f: File, line: (String) -> Unit): Boolean {
        f.bufferedReader(Charsets.UTF_8).useLines { lines -> lines.forEach(line) }
        return true
    }

    override fun readJournal(f: (String) -> Unit) {
        if (log.exists() && log.length() > 0) log.bufferedReader().useLines { lines -> lines.forEach(f) }
    }

    override fun journalLineCount(): Int =
        log.takeIf { it.exists() }?.let { f -> f.bufferedReader().useLines { it.count() } } ?: 0

    override fun keepUnreadable() {
        val tag = System.currentTimeMillis()
        runCatching { if (snap.exists()) snap.copyTo(File(dir, "${snap.name}.unreadable-$tag")) }
        runCatching { if (log.exists()) log.copyTo(File(dir, "${log.name}.unreadable-$tag")) }
    }

    override fun keepSkipped(lines: List<String>) {
        val copy = File(dir, "${snap.name}.skipped-${System.currentTimeMillis()}")
        runCatching { copy.writeText(lines.joinToString("\n")) }
    }

    override fun append(text: String, onError: (Throwable) -> Unit) {
        io.execute { runCatching { DiskWrite.append(log, text, isWholeLine) }.onFailure(onError) }
    }

    override fun writeSnapshot(write: (SnapshotWriter) -> Unit, onDone: (error: Throwable?) -> Unit) =
        writeSnapshot(write, onDone) { header -> JournalEpoch.ofHeader(header)?.let(JournalEpoch::line) }

    /**
     * As [writeSnapshot]; [journalStart] gives the journal's first line from the snapshot's first line (the
     * epoch, [JournalEpoch]), or null to leave the journal empty.
     */
    internal fun writeSnapshot(
        write: (SnapshotWriter) -> Unit,
        onDone: (error: Throwable?) -> Unit,
        journalStart: (header: String?) -> String?,
    ) {
        io.execute {
            val error = runCatching {
                // Write a new file, force it to disk and swap it in; the old snapshot stays as the .bak file. A power
                // cut leaves the old or the new snapshot (with its journal), never a half-written one. Only then is
                // the journal replaced by one line naming the new snapshot's epoch: a cut before that leaves the old
                // journal, which the epoch shows doesn't belong to the new snapshot. If the swap fails, the error is
                // reported and the old files stay as they were. Written line by line as the lines are made: a big
                // shop's snapshot is never one string in memory.
                var header: String? = null
                DiskWrite.replace(snap, keep = bak) { out ->
                    write { text ->
                        if (header == null) header = text
                        out.write(text)
                        out.write('\n'.code)
                    }
                }
                val start = journalStart(header)
                if (start == null) DiskWrite.empty(log) else DiskWrite.replace(log, start + "\n")
            }.exceptionOrNull()
            onDone(error)
        }
    }

    override fun flush() {
        io.submit { }.get()
    }

    /** Deletes the two files (after their data was written somewhere else and read back). */
    fun deleteFiles() {
        flush()
        snap.delete()
        log.delete()
        bak.delete()
    }

    companion object {
        const val SNAPSHOT = "stockbook.json"
        const val JOURNAL = "stockbook.log"

        /** One writer thread for the app, as before: a reopened shop's writes queue behind the old one's. */
        private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "db-writer").apply { isDaemon = true } }
    }
}

/** A plain journal line that reading takes in: one JSON record. */
internal fun isRecordLine(line: String): Boolean = runCatching { JSONObject(line) }.isSuccess
