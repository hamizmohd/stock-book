package com.stockbook.app.util

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper

/** Connects PDF statement reading (PdfBox for Android) to [StatementReader]. Call once at start-up. */
object PdfText {
    fun install(ctx: Context) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        StatementReader.pdfText = { bytes, password -> lines(bytes, password) }
    }

    fun lines(bytes: ByteArray, password: String?): List<String> {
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
