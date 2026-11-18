package com.stockbook.app.data.storage

import java.io.File
import java.util.concurrent.Executors

/**
 * The phone's files: `stockbook.json` (snapshot) and `stockbook.log` (journal) in [dir]. Writes run one after
 * another on a single background thread, so saving never blocks the screen and never reorders lines.
 */
class FileShopStorage(override val dir: File, snapName: String = SNAPSHOT, logName: String = JOURNAL) : ShopStorage {
    private val snap = File(dir, snapName)
    private val log = File(dir, logName)

    override fun hasData() = snap.exists() || log.exists()

    override fun readSnapshot(): String? = if (snap.exists() && snap.length() > 0) snap.readText() else null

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

    override fun append(text: String, onError: (Throwable) -> Unit) {
        io.execute {
            try {
                log.appendText(text)
            } catch (e: Throwable) {
                onError(e)
            }
        }
    }

    override fun writeSnapshot(make: () -> String, onDone: (error: Throwable?) -> Unit) {
        io.execute {
            try {
                // Write a new file and swap it in, so a power cut leaves either the old or the new snapshot.
                val tmp = File(dir, snap.name + ".tmp")
                tmp.writeText(make())
                if (!tmp.renameTo(snap)) {
                    snap.delete()
                    if (!tmp.renameTo(snap)) error("could not replace the data file")
                }
                log.writeText("")
                onDone(null)
            } catch (e: Throwable) {
                onDone(e)
            }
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
    }

    companion object {
        const val SNAPSHOT = "stockbook.json"
        const val JOURNAL = "stockbook.log"

        /** One writer thread for the app, as before: a reopened shop's writes queue behind the old one's. */
        private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "db-writer").apply { isDaemon = true } }
    }
}
