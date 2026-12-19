package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedImage(
    val aiBitmap: Bitmap,
    val base64Thumbnail: String
)

object ImageHelper {

    private const val CAMERA_CAPTURES_DIR = "camera_captures"
    private const val STALE_CAPTURE_MAX_AGE_MS = 2L * 60L * 60L * 1000L

    private fun capturesDirectory(context: Context): File =
        File(context.cacheDir, CAMERA_CAPTURES_DIR).apply {
            if (!exists()) mkdirs()
        }

    fun createTempCameraImageUri(context: Context): Uri {
        val capturesDir = capturesDirectory(context)
        val imageFile = File(capturesDir, "capture_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            imageFile
        )
    }

    /**
     * Persists a prepared 1024px AI bitmap inside the private camera_captures cache folder
     * so WorkManager background enrichment can process it reliably even after ShareReceiverActivity closes.
     */
    suspend fun saveTempAiImage(context: Context, bitmap: Bitmap): String? = withContext(Dispatchers.IO) {
        runCatching {
            val capturesDir = capturesDirectory(context)
            val file = File(capturesDir, "work_ai_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
            file.canonicalPath
        }.getOrNull()
    }

    /**
     * Loads a previously saved temp AI bitmap strictly confined to the app's camera_captures cache directory.
     */
    suspend fun loadTempAiBitmap(context: Context, canonicalPath: String?): Bitmap? = withContext(Dispatchers.IO) {
        val file = resolveConfinedCaptureFile(context, canonicalPath) ?: return@withContext null
        if (!file.exists()) return@withContext null
        runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    /**
     * Deletes a temp file inside cacheDir/camera_captures by file path or FileProvider Uri.
     */
    fun deleteTempCapture(context: Context, pathOrUri: String?) {
        if (pathOrUri.isNullOrBlank()) return
        val file = resolveConfinedCaptureFile(context, pathOrUri)
        if (file != null && file.exists()) {
            runCatching { file.delete() }
        }
    }

    /**
     * Deletes abandoned temp camera/worker image files older than 2 hours.
     */
    fun cleanupStaleCaptures(context: Context, maxAgeMs: Long = STALE_CAPTURE_MAX_AGE_MS) {
        runCatching {
            val dir = File(context.cacheDir, CAMERA_CAPTURES_DIR)
            if (!dir.exists() || !dir.isDirectory) return
            val cutoff = System.currentTimeMillis() - maxAgeMs
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < cutoff) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    internal fun resolveConfinedCaptureFile(context: Context, pathOrUri: String?): File? {
        if (pathOrUri.isNullOrBlank()) return null
        val baseDir = File(context.cacheDir, CAMERA_CAPTURES_DIR)
        val baseCanonical = runCatching { baseDir.canonicalPath }.getOrNull() ?: return null
        val candidate = if (pathOrUri.startsWith("content://")) {
            val parsed = runCatching { Uri.parse(pathOrUri) }.getOrNull() ?: return null
            if (parsed.authority != "${context.packageName}.fileprovider") return null
            val name = parsed.lastPathSegment?.takeIf { it.isNotBlank() && !it.contains("..") && !it.contains("/") }
                ?: return null
            File(baseDir, name)
        } else {
            File(pathOrUri)
        }
        val candidateCanonical = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
        return if (candidateCanonical.startsWith("$baseCanonical${File.separator}")) {
            candidate
        } else {
            null
        }
    }

    suspend fun loadAndPrepare(context: Context, uri: Uri): PreparedImage? = withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            val maxDim = max(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (maxDim / sampleSize > 1280) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val rawBitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@withContext null

            val orientedBitmap = applyExifOrientation(context, uri, rawBitmap)
            val aiBitmap = scaleBitmap(orientedBitmap, 1024)
            val thumbBitmap = scaleBitmap(aiBitmap, 360)

            val output = ByteArrayOutputStream()
            thumbBitmap.compress(Bitmap.CompressFormat.JPEG, 72, output)
            val encoded = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)

            if (thumbBitmap != aiBitmap) thumbBitmap.recycle()
            if (orientedBitmap != aiBitmap) orientedBitmap.recycle()
            if (rawBitmap != orientedBitmap && rawBitmap != aiBitmap) rawBitmap.recycle()

            PreparedImage(aiBitmap = aiBitmap, base64Thumbnail = encoded)
        } catch (_: Exception) {
            null
        }
    }

    fun decodeBase64ToBitmap(encoded: String?): Bitmap? {
        if (encoded.isNullOrBlank()) return null
        return runCatching {
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    fun encodeThumbnailFromBytes(bytes: ByteArray, maxEdge: Int = 420): String? {
        if (bytes.isEmpty()) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val largest = max(bounds.outWidth, bounds.outHeight)
            while (largest / sample > maxEdge * 2) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            val scaled = scaleBitmap(decoded, maxEdge)
            try {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            } finally {
                if (scaled !== decoded) runCatching { scaled.recycle() }
                runCatching { decoded.recycle() }
            }
        }.getOrNull()
    }

    private fun applyExifOrientation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun scaleBitmap(source: Bitmap, maxEdge: Int): Bitmap {
        val largest = max(source.width, source.height)
        if (largest <= maxEdge) return source
        val ratio = maxEdge.toFloat() / largest.toFloat()
        val targetW = (source.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (source.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }
}
