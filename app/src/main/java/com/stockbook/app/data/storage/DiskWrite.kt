package com.stockbook.app.data.storage

import java.io.File
import java.io.FileOutputStream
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

    /** Adds [text] to the end of [file] and forces it to disk (a millisecond or a few, on the writer thread). */
    fun append(file: File, text: String) {
        at(Step.START, file)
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

    /** Empties [file] (creating it if needed) and forces that to disk. */
    fun empty(file: File) {
        at(Step.START, file)
        FileOutputStream(file).use { it.fd.sync() }
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** Makes the folder's list of files (the renames) permanent too. Folders can't be opened this way on Windows. */
    private fun syncFolder(dir: File?) {
        dir ?: return
        runCatching { FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }
}
