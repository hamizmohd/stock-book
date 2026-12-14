package com.stockbook.app.data.storage

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * Writes that survive a power cut. The phone keeps recent writes in memory for a while; [FileOutputStream.getFD]
 * `.sync()` makes it put them on the disk before the app carries on, and an atomic move swaps a finished file in
 * so the old or the new one is always there, never half of each.
 */
internal object DiskWrite {
    /** The points a power cut is tested at (G3): see [powerCut]. */
    enum class Step { START, TEMP_WRITTEN, OLD_KEPT, NEW_MOVED_IN, HALF_APPENDED }

    /**
     * Tests only (G3): called at each [Step] with the file being written; throwing there stops the write as a power
     * cut would, leaving the files as they are at that point. Null in the app.
     */
    @Volatile var powerCut: ((Step, File) -> Unit)? = null

    private fun at(step: Step, f: File) = powerCut?.invoke(step, f)

    /**
     * Replaces [target] with [text]: written to a temporary file, forced to disk, then moved over [target]. When
     * [keep] is given, the old [target] is moved there first (a power cut between the two moves leaves [keep] and
     * no [target]; readers fall back to [keep]). If a move fails the error is thrown and the old file stays.
     */
    fun replace(target: File, text: String, keep: File? = null) = replace(target, keep) { it.write(text) }

    /** As [replace], with the new content written by [write] as it goes (a big snapshot is never one string). */
    fun replace(target: File, keep: File? = null, write: (java.io.Writer) -> Unit) {
        at(Step.START, target)
        val tmp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            val w = out.bufferedWriter(Charsets.UTF_8)
            write(w)
            w.flush()
            out.fd.sync()
        }
        at(Step.TEMP_WRITTEN, target)
        if (keep != null && target.exists()) {
            move(target, keep)
            at(Step.OLD_KEPT, target)
        }
        move(tmp, target)
        syncFolder(target.parentFile)
        at(Step.NEW_MOVED_IN, target)
    }

    /**
     * Adds [text] (whole lines, each ending in a line break) to the end of [file] and forces it to disk (a millisecond
     * or a few, on the writer thread). [isWholeLine] tells whether a last line left without its line break (a power
     * cut) is still a complete line, the way the file's reader decides it.
     */
    fun append(file: File, text: String, isWholeLine: (String) -> Boolean = { false }) {
        at(Step.START, file)
        endLastLine(file, isWholeLine)
        val bytes = text.toByteArray()
        FileOutputStream(file, true).use { out ->
            if (powerCut == null) {
                out.write(bytes)
            } else {
                // Tests: half the text first, so a cut leaves a torn last line.
                out.write(bytes, 0, bytes.size / 2)
                out.fd.sync()
                at(Step.HALF_APPENDED, file)
                out.write(bytes, bytes.size / 2, bytes.size - bytes.size / 2)
            }
            out.fd.sync()
        }
    }

    /**
     * Every line is added with its line break, so a file that doesn't end in one was cut by a power cut (or a full
     * disk) during an append. Without this, the next line added ran on from that last line, making both one
     * unreadable line: the next save after the cut was lost when the app opened again (found by
     * JournalCutPropertyTest). Now the last line is ended first: given its line break when it is complete (the
     * reader already took it in, so the shop stays as the owner saw it), or cut off when it is torn (the reader
     * skipped it).
     */
    private fun endLastLine(file: File, isWholeLine: (String) -> Boolean) {
        if (!file.exists() || file.length() == 0L) return
        RandomAccessFile(file, "rw").use { f ->
            val length = f.length()
            f.seek(length - 1)
            if (f.read() == NEWLINE) return
            val start = lastLineStart(f, length)
            val last = ByteArray((length - start).toInt()).also {
                f.seek(start)
                f.readFully(it)
            }
            if (isWholeLine(String(last, Charsets.UTF_8))) {
                f.seek(length)
                f.write(NEWLINE)
            } else {
                f.setLength(start)
            }
            f.fd.sync()
        }
    }

    /** Where the last line of [f] ([length] bytes) starts: just after the last line break, or at 0. */
    private fun lastLineStart(f: RandomAccessFile, length: Long): Long {
        val buf = ByteArray(TAIL_CHUNK)
        var end = length
        while (end > 0) {
            val from = maxOf(0L, end - buf.size)
            val n = (end - from).toInt()
            f.seek(from)
            f.readFully(buf, 0, n)
            val at = (n - 1 downTo 0).firstOrNull { buf[it].toInt() == NEWLINE }
            if (at != null) return from + at + 1
            end = from
        }
        return 0L
    }

    private const val NEWLINE = '\n'.code
    private const val TAIL_CHUNK = 8_192

    /** Empties [file] (creating it if needed) and forces that to disk. */
    fun empty(file: File) {
        at(Step.START, file)
        FileOutputStream(file).use { it.fd.sync() }
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** Makes the folder's list of files (the renames) permanent too. Folders can't be opened this way on Windows. */
    internal fun syncFolder(dir: File?) {
        dir ?: return
        runCatching { FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }
}
