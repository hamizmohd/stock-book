package com.stockbook.app.util

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper

/** Connects PDF statement reading (PdfBox for Android) to [StatementReader]. Call once at start-up. */
object PdfText {
    fun install(ctx: Context) {
        StatementReader.pdfText = PdfTextReader(ctx.applicationContext)::lines
    }
}

/** The PDF reader's one-time setup lives with the installed reader, not in process-global mutable state. */
private class PdfTextReader(private val appContext: Context) {
    @Volatile private var initialized = false

    fun lines(bytes: ByteArray, password: String?): List<String> {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    PDFBoxResourceLoader.init(appContext)
                    initialized = true
                }
            }
        }
        val doc = try {
            PDDocument.load(bytes, password ?: "")
        } catch (e: InvalidPasswordException) {
            throw StatementReader.PdfPasswordException(e)
        }
        doc.use {
            val stripper = PDFTextStripper().apply { sortByPosition = true }
            return stripper.getText(it).lines()
        }
    }
}
