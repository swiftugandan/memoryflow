package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class ExtractedDocument(
    val fileName: String,
    val mimeType: String,
    val isPdf: Boolean,
    val pageCount: Int,
    val extractedText: String?,
    val pdfPageBitmaps: List<Bitmap>,
    val thumbnailBase64: String?
) {
    fun recycleBitmaps() {
        pdfPageBitmaps.forEach { runCatching { it.recycle() } }
    }
}

/**
 * Extracts bounded text from Markdown/plain-text documents or renders key pages of PDF files
 * via Android's built-in PdfRenderer for multimodal Gemini synthesis.
 */
object DocumentExtractor {
    private const val MAX_TEXT_BYTES = 180_000
    private const val MAX_PDF_PAGES_FOR_AI = 4
    private const val MAX_PDF_PAGE_DIM_PX = 1200

    suspend fun extract(context: Context, uri: Uri): ExtractedDocument? = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
        val fileName = resolveDisplayName(context, uri)
        val isPdf = mime.contains("pdf") || fileName.endsWith(".pdf", ignoreCase = true)

        if (isPdf) {
            extractPdf(context, uri, fileName, mime.ifBlank { "application/pdf" })
        } else {
            extractTextFile(context, uri, fileName, mime.ifBlank { "text/plain" })
        }
    }

    private fun extractPdf(
        context: Context,
        uri: Uri,
        fileName: String,
        mimeType: String
    ): ExtractedDocument? {
        val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            ?: return null
        val bitmaps = mutableListOf<Bitmap>()
        var pageCount = 0
        var thumbBase64: String? = null
        try {
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    pageCount = renderer.pageCount
                    val pagesToRender = pageCount.coerceAtMost(MAX_PDF_PAGES_FOR_AI)
                    for (idx in 0 until pagesToRender) {
                        renderer.openPage(idx).use { page ->
                            val scale = computeRenderScale(page.width, page.height, MAX_PDF_PAGE_DIM_PX)
                            val targetW = (page.width * scale).roundToInt().coerceAtLeast(1)
                            val targetH = (page.height * scale).roundToInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            if (idx == 0) {
                                thumbBase64 = encodeThumbnail(bmp)
                            }
                            bitmaps.add(bmp)
                        }
                    }
                }
            }
            if (bitmaps.isEmpty()) return null
            return ExtractedDocument(
                fileName = fileName,
                mimeType = mimeType,
                isPdf = true,
                pageCount = pageCount,
                extractedText = null,
                pdfPageBitmaps = bitmaps,
                thumbnailBase64 = thumbBase64
            )
        } catch (_: Exception) {
            bitmaps.forEach { runCatching { it.recycle() } }
            return null
        }
    }

    private fun extractTextFile(
        context: Context,
        uri: Uri,
        fileName: String,
        mimeType: String
    ): ExtractedDocument? {
        val rawText = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                UrlMetadataExtractor.readBoundedUtf8(stream, MAX_TEXT_BYTES)
            }
        }.getOrNull()?.trim().orEmpty()
        if (rawText.isEmpty()) return null
        return ExtractedDocument(
            fileName = fileName,
            mimeType = mimeType,
            isPdf = false,
            pageCount = 1,
            extractedText = rawText.take(12_000),
            pdfPageBitmaps = emptyList(),
            thumbnailBase64 = null
        )
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)?.trim()
                        if (!name.isNullOrEmpty()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "Imported Document"
    }

    private fun computeRenderScale(width: Int, height: Int, maxDim: Int): Float {
        val largest = max(width, height).coerceAtLeast(1)
        return (maxDim.toFloat() / largest.toFloat()).coerceIn(0.5f, 2.5f)
    }

    private fun encodeThumbnail(source: Bitmap): String {
        val maxDim = 420
        val largest = max(source.width, source.height)
        val scaled = if (largest > maxDim) {
            val ratio = maxDim.toFloat() / largest.toFloat()
            Bitmap.createScaledBitmap(
                source,
                (source.width * ratio).roundToInt().coerceAtLeast(1),
                (source.height * ratio).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            source
        }
        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            if (scaled !== source) runCatching { scaled.recycle() }
        }
    }
}
