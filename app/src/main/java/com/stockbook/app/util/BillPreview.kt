package com.stockbook.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.stockbook.app.data.Settings
import com.stockbook.app.data.repo.SampleBill
import java.io.File
import java.util.UUID

/**
 * The real bill PDF for a sample sale ([SampleBill]) with [settings] as typed, its first page drawn [widthPx] wide:
 * exactly what a customer would get. Null if it can't be made (the phone can't draw PDFs). Call off the main thread.
 *
 * One preview is drawn at a time, each in its own temporary file deleted afterwards (T10): typing quickly in Bill
 * Settings used to start renders that wrote the same file at once and showed "Preview not available" for a moment.
 */
fun billPreview(ctx: Context, settings: Settings, widthPx: Int): Bitmap? = runCatching {
    OnePreviewAtATime.run(File(ctx.cacheDir, "share")) { file ->
        val (shop, sale) = SampleBill.make(settings)
        inEnglish { drawBillCopies(shop, sale) }.writeTo(file)
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                pdf.openPage(0).use { page ->
                    val bmp = Bitmap.createBitmap(widthPx, widthPx * page.height / page.width, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    }
}.getOrNull()

/** Runs one preview render at a time, each with its own temporary file, deleted when the render is done. */
internal object OnePreviewAtATime {
    private val lock = Any()

    fun <T> run(dir: File, render: (File) -> T): T = synchronized(lock) {
        dir.mkdirs()
        val file = File(dir, "preview_${UUID.randomUUID()}.pdf")
        try {
            render(file)
        } finally {
            file.delete()
        }
    }
}
