package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Private on-device high-resolution image store (max 1600px JPEG, 150 MB per-user LRU cap).
 * Keeps sharp local copies for zoomable inspection while Cloud Firestore syncs compact thumbnails.
 */
object HighResImageStore {
    private const val ROOT_DIR_NAME = "memory_images"
    private const val MAX_DIMENSION_PX = 1600
    private const val JPEG_QUALITY = 88
    internal const val DEFAULT_MAX_BYTES = 150L * 1024L * 1024L

    private val SAFE_ID_REGEX = Regex("[^A-Za-z0-9_-]")

    private fun sanitizeSegment(raw: String): String? {
        val cleaned = SAFE_ID_REGEX.replace(raw.trim(), "")
        return cleaned.takeIf { it.isNotEmpty() && it.length <= 128 }
    }

    internal fun resolveUserDir(context: Context, userId: String): File? {
        val safeUser = sanitizeSegment(userId) ?: return null
        val root = File(context.filesDir, ROOT_DIR_NAME).apply { if (!exists()) mkdirs() }
        val rootCanonical = runCatching { root.canonicalPath }.getOrNull() ?: return null
        val userDir = File(root, safeUser)
        val userCanonical = runCatching { userDir.canonicalPath }.getOrNull() ?: return null
        if (!userCanonical.startsWith("$rootCanonical${File.separator}")) return null
        if (!userDir.exists()) userDir.mkdirs()
        return userDir
    }

    internal fun resolveImageFile(context: Context, userId: String, itemId: String): File? {
        val userDir = resolveUserDir(context, userId) ?: return null
        val safeItem = sanitizeSegment(itemId) ?: return null
        val dirCanonical = runCatching { userDir.canonicalPath }.getOrNull() ?: return null
        val target = File(userDir, "$safeItem.jpg")
        val targetCanonical = runCatching { target.canonicalPath }.getOrNull() ?: return null
        return target.takeIf { targetCanonical.startsWith("$dirCanonical${File.separator}") }
    }

    fun getExistingImageFile(context: Context, userId: String, itemId: String): File? {
        val file = resolveImageFile(context, userId, itemId) ?: return null
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        runCatching { file.setLastModified(System.currentTimeMillis()) }
        return file
    }

    suspend fun saveBitmap(
        context: Context,
        userId: String,
        itemId: String,
        bitmap: Bitmap,
        maxCacheBytes: Long = DEFAULT_MAX_BYTES
    ): File? = withContext(Dispatchers.IO) {
        val target = resolveImageFile(context, userId, itemId) ?: return@withContext null
        val userDir = target.parentFile ?: return@withContext null
        val scaled = scaleDownIfNeeded(bitmap, MAX_DIMENSION_PX)
        try {
            FileOutputStream(target).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            pruneLruIfNeeded(userDir, maxCacheBytes)
            target
        } catch (_: Exception) {
            runCatching { target.delete() }
            null
        } finally {
            if (scaled !== bitmap) {
                runCatching { scaled.recycle() }
            }
        }
    }

    suspend fun saveFromUri(
        context: Context,
        userId: String,
        itemId: String,
        uri: Uri,
        maxCacheBytes: Long = DEFAULT_MAX_BYTES
    ): File? = withContext(Dispatchers.IO) {
        val decoded = decodeBoundedOrientedBitmap(context, uri, MAX_DIMENSION_PX) ?: return@withContext null
        try {
            saveBitmap(context, userId, itemId, decoded, maxCacheBytes)
        } finally {
            runCatching { decoded.recycle() }
        }
    }

    suspend fun saveFromBytes(
        context: Context,
        userId: String,
        itemId: String,
        bytes: ByteArray,
        maxCacheBytes: Long = DEFAULT_MAX_BYTES
    ): File? = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) return@withContext null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, MAX_DIMENSION_PX)
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return@withContext null
        try {
            saveBitmap(context, userId, itemId, decoded, maxCacheBytes)
        } finally {
            runCatching { decoded.recycle() }
        }
    }

    fun deleteImage(context: Context, userId: String, itemId: String) {
        val target = resolveImageFile(context, userId, itemId) ?: return
        if (target.exists()) {
            runCatching { target.delete() }
        }
    }

    fun clearForUser(context: Context, userId: String) {
        val userDir = resolveUserDir(context, userId) ?: return
        runCatching {
            userDir.listFiles()?.forEach { file ->
                if (file.isFile) file.delete()
            }
            userDir.delete()
        }
    }

    internal fun pruneLruIfNeeded(userDir: File, maxTotalBytes: Long) {
        val files = userDir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxTotalBytes) return
        for (file in files) {
            if (total <= maxTotalBytes) break
            val size = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) {
                total -= size
            }
        }
    }

    private fun decodeBoundedOrientedBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            }
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val exifRotation = try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    when (ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                } ?: 0f
            } catch (_: Exception) {
                0f
            }

            if (exifRotation != 0f) {
                val matrix = Matrix().apply { postRotate(exifRotation) }
                val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                if (rotated !== raw) raw.recycle()
                rotated
            } else {
                raw
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun computeInSampleSize(width: Int, height: Int, targetMax: Int): Int {
        var sample = 1
        val largest = max(width, height)
        while (largest / sample > targetMax * 2) {
            sample *= 2
        }
        return sample
    }

    private fun scaleDownIfNeeded(source: Bitmap, maxDim: Int): Bitmap {
        val largest = max(source.width, source.height)
        if (largest <= maxDim) return source
        val scale = maxDim.toFloat() / largest.toFloat()
        val w = (source.width * scale).roundToInt().coerceAtLeast(1)
        val h = (source.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }
}
