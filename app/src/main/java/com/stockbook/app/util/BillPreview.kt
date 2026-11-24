package com.stockbook.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.stockbook.app.data.Settings
import com.stockbook.app.data.repo.SampleBill

/**
 * The real bill PDF for a sample sale ([SampleBill]) with [settings] as typed, its first page drawn [widthPx] wide:
 * exactly what a customer would get. Null if it can't be made (the phone can't draw PDFs). Call off the main thread.
 */
fun billPreview(ctx: Context, settings: Settings, widthPx: Int): Bitmap? = runCatching {
    val (shop, sale) = SampleBill.make(settings)
    val file = billPdf(shop, ctx, sale)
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
}.getOrNull()
