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
    /**
     * Replaces [target] with [text]: written to a temporary file, forced to disk, then moved over [target]. When
     * [keep] is given, the old [target] is moved there first (a power cut between the two moves leaves [keep] and
     * no [target]; readers fall back to [keep]). If a move fails the error is thrown and the old file stays.
     */
    fun replace(target: File, text: String, keep: File? = null) = replace(target, keep) { it.write(text) }

    /** As [replace], with the new content written by [write] as it goes (a big snapshot is never one string). */
    fun replace(target: File, keep: File? = null, write: (java.io.Writer) -> Unit) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            val w = out.bufferedWriter(Charsets.UTF_8)
            write(w)
            w.flush()
            out.fd.sync()
        }
        if (keep != null && target.exists()) move(target, keep)
        move(tmp, target)
        syncFolder(target.parentFile)
    }

    /** Adds [text] to the end of [file] and forces it to disk (a millisecond or a few, on the writer thread). */
    fun append(file: File, text: String) {
        FileOutputStream(file, true).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
    }

    /** Empties [file] (creating it if needed) and forces that to disk. */
    fun empty(file: File) {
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
