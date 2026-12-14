package com.stockbook.app.util

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.InputStream
import java.io.OutputStream

/**
 * The daily backup's copy in the folder the owner chose (Settings → Choose backup folder): Google Drive, Downloads, a
 * USB drive. One copy a day; a new one is read back before anything older is removed. The last [KEEP] days are kept
 * and older daily copies deleted, so a big shop's copies don't fill the folder. Other files there are never touched.
 */
object BackupFolder {
    /** Days of copies kept in the folder: a month, as it is the copy that outlives the phone. */
    const val KEEP = 30

    /** A daily copy's name, and the "(1)" a folder adds when one of that name is already there. */
    private val DAILY = Regex("""(StockBook_auto_(?:[A-Za-z0-9_-]+_)?)(\d{4}-\d{2}-\d{2})( \(\d+\))?\.json""")

    /**
     * Writes a new copy called [name] in [tree] with [write], has [check] read it back (it throws if the copy is
     * unreadable), then tidies the folder ([toDelete]). Throws if the copy can't be written or read back; a failed
     * tidy-up is left for the next day.
     */
    fun write(
        ctx: Context,
        tree: Uri,
        name: String,
        write: (OutputStream) -> Unit,
        check: (open: () -> InputStream) -> Unit,
    ) {
        val r = ctx.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(r, parent, "application/json", name)
            ?: error("could not create file")
        val out = r.openOutputStream(doc) ?: error("could not open file")
        out.use(write)
        check { r.openInputStream(doc) ?: error("could not read the copy") }
        runCatching {
            toDelete(children(ctx, tree), DocumentsContract.getDocumentId(doc)).forEach { id ->
                DocumentsContract.deleteDocument(r, DocumentsContract.buildDocumentUriUsingTree(tree, id))
            }
        }
    }

    /** A file in the folder: its name and document id (Google Drive allows two files of the same name). */
    data class File(val name: String, val id: String)

    /**
     * Of the [files] in the folder, the ids of the daily copies to delete now that the copy [newestId] was written and
     * checked: the same day's earlier copies, and every day's past the newest [keep] days. Other files never are.
     */
    fun toDelete(files: List<File>, newestId: String, keep: Int = KEEP): List<String> {
        val namespace = files.firstOrNull { it.id == newestId }?.let { DAILY.matchEntire(it.name)?.groupValues?.get(1) }
            ?: return emptyList()
        val daily = files.mapNotNull { f ->
            DAILY.matchEntire(f.name)?.takeIf { it.groupValues[1] == namespace }?.let { f to it.groupValues[2] }
        }
        val today = daily.firstOrNull { it.first.id == newestId }?.second
        val kept = daily.map { it.second }.distinct().sortedDescending().take(keep).toSet()
        return daily.filter { (f, day) -> f.id != newestId && (day == today || day !in kept) }.map { it.first.id }
    }

    /** The files directly in [tree]. */
    private fun children(ctx: Context, tree: Uri): List<File> {
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
        return ctx.contentResolver.query(kids, cols, null, null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(File(c.getString(1).orEmpty(), c.getString(0))) }
        }.orEmpty()
    }
}
