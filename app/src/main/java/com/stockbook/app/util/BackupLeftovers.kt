package com.stockbook.app.util

import android.content.Context
import java.io.File
import java.nio.file.Files

/**
 * Temporary files that a backup or restore deletes when it ends, but that stay behind when Android closes the app in
 * the middle: a big shop's photos or data, so they must not pile up. Deleted when the app next opens a shop.
 */
internal object BackupLeftovers {
    private const val DAY_MS = 24 * 3_600_000L
    private const val SHARED = "backup-"
    private val RESTORING = listOf("images-restoring-", "cloud-restoring-", "images.restoring")

    /** A new folder for one shared backup: an app still reading the last one never sees it change. */
    fun newShareFolder(ctx: Context): File =
        Files.createTempDirectory(shareDir(ctx).apply { mkdirs() }.toPath(), SHARED).toFile()

    /**
     * Deletes what was left before [startedAt], when this run of the app began: anything newer may be in use. Shared
     * backups stay a day, as the app they were sent to may still be reading them. Call off the main thread.
     */
    fun clear(ctx: Context, startedAt: Long) {
        val photoParents = listOf(ctx.filesDir, File(ctx.filesDir, "business_images"))
        val photos = photoParents.flatMap { files(it) }.filter { f -> RESTORING.any { f.name.startsWith(it) } }
        val downloads = files(File(ctx.cacheDir, "cloud")).filter { it.name.startsWith("restore-") }
        val daily = files(AutoBackup.baseDir(ctx))
        val halfWritten = (daily + daily.filter { it.isDirectory }.flatMap { files(it) })
            .filter { it.isFile && it.name.endsWith(".part") }
        val shared = files(shareDir(ctx)).filter { it.isDirectory && it.name.startsWith(SHARED) }
        (photos + downloads + halfWritten).filter { it.lastModified() < startedAt }.forEach { it.deleteRecursively() }
        shared.filter { it.lastModified() < startedAt - DAY_MS }.forEach { it.deleteRecursively() }
    }

    private fun shareDir(ctx: Context) = File(ctx.cacheDir, "share")

    private fun files(dir: File): List<File> = dir.listFiles().orEmpty().toList()
}
