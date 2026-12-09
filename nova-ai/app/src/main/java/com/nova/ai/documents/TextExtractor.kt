package com.nova.ai.documents

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.googlecode.tesseract.android.TessBaseAPI
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Extracts text from Office Open XML files without third-party libraries. Pure JVM. */
object OfficeText {
    private val tag = Regex("<[^>]+>")

    fun extract(input: InputStream, name: String, maxChars: Int = 50_000): String {
        val lower = name.lowercase()
        val wanted: (String) -> Boolean = when {
            lower.endsWith(".docx") -> { n -> n == "word/document.xml" }
            lower.endsWith(".xlsx") -> { n -> n == "xl/sharedStrings.xml" }
            lower.endsWith(".pptx") -> { n -> n.startsWith("ppt/slides/slide") && n.endsWith(".xml") }
            lower.endsWith(".odt") -> { n -> n == "content.xml" }
            else -> return ""
        }
        val sb = StringBuilder()
        ZipInputStream(input).use { zip ->
            var e = zip.nextEntry
            while (e != null && sb.length < maxChars) {
                if (wanted(e.name)) {
                    val xml = zip.readBytes().toString(Charsets.UTF_8)
                        .replace("</w:p>", "\n").replace("</a:p>", "\n").replace("</si>", "\n").replace("</text:p>", "\n")
                    sb.append(decodeEntities(tag.replace(xml, ""))).append('\n')
                }
                e = zip.nextEntry
            }
        }
        return sb.toString().take(maxChars).trim()
    }

    private fun decodeEntities(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}

/**
 * Hebrew + English OCR using Tesseract (tessdata_fast heb + eng models bundled in assets).
 * Tesseract is a verified Hebrew-capable engine; ML Kit text recognition does not support Hebrew.
 */
@Singleton
class OcrEngine @Inject constructor(@ApplicationContext private val context: Context) {
    private val mutex = Mutex()
    private var api: TessBaseAPI? = null

    private fun ensureData(): File {
        val dir = File(context.filesDir, "tesseract/tessdata").apply { mkdirs() }
        for (lang in listOf("heb", "eng")) {
            val f = File(dir, "$lang.traineddata")
            if (!f.exists() || f.length() == 0L) context.assets.open("tessdata/$lang.traineddata").use { i -> f.outputStream().use { i.copyTo(it) } }
        }
        return dir.parentFile!!
    }

    suspend fun recognize(bitmap: Bitmap): String = mutex.withLock {
        withContext(Dispatchers.Default) {
            val a = api ?: TessBaseAPI().also {
                check(it.init(ensureData().absolutePath, "heb+eng")) { "Tesseract init failed" }
                api = it
            }
            a.setImage(bitmap)
            val text = a.utF8Text.orEmpty()
            a.clear()
            text
        }
    }
}

@Singleton
class TextExtractor @Inject constructor(@ApplicationContext private val context: Context, private val ocr: OcrEngine) {

    suspend fun extract(uri: Uri, name: String, mime: String?, maxPages: Int = 3): String = withContext(Dispatchers.IO) {
        val lower = name.lowercase()
        val r = context.contentResolver
        when {
            lower.endsWith(".txt") || lower.endsWith(".csv") || mime?.startsWith("text/") == true ->
                r.openInputStream(uri)?.use { it.readBytes().take(100_000).toByteArray().toString(Charsets.UTF_8) }.orEmpty()
            lower.endsWith(".docx") || lower.endsWith(".xlsx") || lower.endsWith(".pptx") || lower.endsWith(".odt") ->
                r.openInputStream(uri)?.use { OfficeText.extract(it, name) }.orEmpty()
            lower.endsWith(".pdf") || mime == "application/pdf" -> r.openFileDescriptor(uri, "r")?.use { pdfOcr(it, maxPages) }.orEmpty()
            mime?.startsWith("image/") == true || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") -> {
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }?.let { b -> ocr.recognize(b).also { b.recycle() } }.orEmpty()
            }
            else -> ""
        }
    }

    /** Renders the first pages at ~150 dpi and OCRs them (works for scanned and digital PDFs, Hebrew included). */
    private suspend fun pdfOcr(pfd: ParcelFileDescriptor, maxPages: Int): String {
        val sb = StringBuilder()
        PdfRenderer(pfd).use { pdf ->
            for (i in 0 until minOf(maxPages, pdf.pageCount)) {
                pdf.openPage(i).use { page ->
                    val scale = 150f / 72f
                    val w = (page.width * scale).toInt().coerceAtMost(2000)
                    val h = (page.height * scale).toInt().coerceAtMost(2800)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    sb.append(ocr.recognize(bmp)).append('\n')
                    bmp.recycle()
                }
            }
        }
        return sb.toString()
    }
}
