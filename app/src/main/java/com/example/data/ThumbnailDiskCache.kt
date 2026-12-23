package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Two-tier thumbnail cache (bounded in-memory [LruCache] + path-confined `cacheDir/thumb_cache`)
 * with:
 * - Bounded negative-miss caching so thumbnail-less items never spam Firestore reads on scroll
 * - Per-key in-flight request deduplication
 * - Atomic disk writes (temp file + rename) and bounded disk eviction
 */
class ThumbnailDiskCache(
    maxMemoryKb: Int = DEFAULT_MEMORY_CACHE_KB,
    private val maxDiskBytes: Long = DEFAULT_MAX_DISK_BYTES,
    private val missTtlMs: Long = DEFAULT_MISS_TTL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val memoryCache = object : LruCache<String, Bitmap>(maxMemoryKb.coerceAtLeast(1024)) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.byteCount / 1024).coerceAtLeast(1)
        }
    }

    private val missingLock = Any()
    private val missingMediaTimestamps = object : LinkedHashMap<String, Long>(
        MAX_MISSING_ENTRIES + 1,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean {
            return size > MAX_MISSING_ENTRIES
        }
    }

    private val inFlightLoads = ConcurrentHashMap<String, CompletableDeferred<Bitmap?>>()
    private val diskWriteCounter = AtomicInteger(0)

    fun getCachedInMemory(userId: String, itemId: String): Bitmap? {
        if (userId.isBlank() || itemId.isBlank()) return null
        val bmp = memoryCache.get(cacheKey(userId, itemId))
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    fun isKnownMissing(userId: String, itemId: String): Boolean {
        if (userId.isBlank() || itemId.isBlank()) return false
        return isKnownMissingKey(cacheKey(userId, itemId))
    }

    suspend fun putBase64Thumbnail(
        context: Context,
        userId: String,
        itemId: String,
        base64: String?
    ): Bitmap? {
        if (userId.isBlank() || itemId.isBlank() || base64.isNullOrBlank()) return null
        clearMissingKey(cacheKey(userId, itemId))
        return withContext(Dispatchers.IO) {
            decodeAndCache(context, userId, itemId, base64)
        }
    }

    suspend fun loadThumbnail(
        context: Context,
        userId: String,
        itemId: String,
        inlineBase64: String?,
        fetchRemoteMedia: suspend () -> String?
    ): Bitmap? {
        if (userId.isBlank() || itemId.isBlank()) {
            return if (!inlineBase64.isNullOrBlank()) {
                withContext(Dispatchers.IO) { ImageHelper.decodeBase64ToBitmap(inlineBase64) }
            } else {
                null
            }
        }

        val key = cacheKey(userId, itemId)
        getCachedInMemory(userId, itemId)?.let { return it }

        if (inlineBase64.isNullOrBlank() && isKnownMissingKey(key)) {
            return null
        }

        val existingInFlight = inFlightLoads[key]
        if (existingInFlight != null) {
            return existingInFlight.await()
        }

        val createdDeferred = CompletableDeferred<Bitmap?>()
        val raced = inFlightLoads.putIfAbsent(key, createdDeferred)
        if (raced != null) {
            return raced.await()
        }

        try {
            val loaded = loadUncached(
                context = context,
                userId = userId,
                itemId = itemId,
                key = key,
                inlineBase64 = inlineBase64,
                fetchRemoteMedia = fetchRemoteMedia
            )
            createdDeferred.complete(loaded)
            return loaded
        } finally {
            inFlightLoads.remove(key, createdDeferred)
            if (!createdDeferred.isCompleted) {
                createdDeferred.complete(null)
            }
        }
    }

    private suspend fun loadUncached(
        context: Context,
        userId: String,
        itemId: String,
        key: String,
        inlineBase64: String?,
        fetchRemoteMedia: suspend () -> String?
    ): Bitmap? {
        val fromDisk = withContext(Dispatchers.IO) {
            val file = resolveConfinedFile(context, userId, itemId)
            if (file != null && file.exists() && file.length() > 0L) {
                runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
            } else {
                null
            }
        }
        if (fromDisk != null) {
            clearMissingKey(key)
            memoryCache.put(key, fromDisk)
            return fromDisk
        }

        if (!inlineBase64.isNullOrBlank()) {
            clearMissingKey(key)
            return withContext(Dispatchers.IO) {
                decodeAndCache(context, userId, itemId, inlineBase64)
            }
        }

        if (isKnownMissingKey(key)) {
            return null
        }

        var fetchSucceeded = false
        val remoteBase64 = try {
            val fetched = fetchRemoteMedia()
            fetchSucceeded = true
            fetched
        } catch (_: Exception) {
            null
        }

        if (!remoteBase64.isNullOrBlank()) {
            clearMissingKey(key)
            return withContext(Dispatchers.IO) {
                decodeAndCache(context, userId, itemId, remoteBase64)
            }
        }

        if (fetchSucceeded) {
            recordMissingKey(key)
        }
        return null
    }

    fun deleteThumbnail(context: Context, userId: String, itemId: String) {
        if (userId.isBlank() || itemId.isBlank()) return
        val key = cacheKey(userId, itemId)
        memoryCache.remove(key)
        clearMissingKey(key)
        runCatching {
            resolveConfinedFile(context, userId, itemId)?.let { if (it.exists()) it.delete() }
        }
    }

    fun clearForUser(context: Context, userId: String) {
        if (userId.isBlank()) return
        val prefix = "${sanitizeSegment(userId)}:"
        val snapshot = memoryCache.snapshot()
        snapshot.keys.forEach { key ->
            if (key.startsWith(prefix)) {
                memoryCache.remove(key)
            }
        }
        synchronized(missingLock) {
            missingMediaTimestamps.keys.removeAll { it.startsWith(prefix) }
        }
        runCatching {
            val userDir = resolveUserDir(context, userId)
            if (userDir != null && userDir.exists()) {
                userDir.deleteRecursively()
            }
        }
    }

    private fun isKnownMissingKey(key: String): Boolean = synchronized(missingLock) {
        val ts = missingMediaTimestamps[key] ?: return false
        if (clockMs() - ts > missTtlMs) {
            missingMediaTimestamps.remove(key)
            false
        } else {
            true
        }
    }

    private fun recordMissingKey(key: String) {
        synchronized(missingLock) {
            missingMediaTimestamps[key] = clockMs()
        }
    }

    private fun clearMissingKey(key: String) {
        synchronized(missingLock) {
            missingMediaTimestamps.remove(key)
        }
    }

    private fun decodeAndCache(
        context: Context,
        userId: String,
        itemId: String,
        base64: String
    ): Bitmap? {
        val rawBytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
            ?: return null
        if (rawBytes.isEmpty()) return null
        val bitmap = runCatching {
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
        }.getOrNull() ?: return null

        memoryCache.put(cacheKey(userId, itemId), bitmap)

        runCatching {
            val target = resolveConfinedFile(context, userId, itemId) ?: return@runCatching
            val parent = target.parentFile ?: return@runCatching
            parent.mkdirs()
            val tempFile = File(parent, "${target.name}.tmp.${System.nanoTime()}")
            try {
                FileOutputStream(tempFile).use { out ->
                    out.write(rawBytes)
                    out.flush()
                }
                if (!tempFile.renameTo(target)) {
                    tempFile.copyTo(target, overwrite = true)
                    tempFile.delete()
                }
            } finally {
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
            if (diskWriteCounter.incrementAndGet() % DISK_PRUNE_EVERY_N_WRITES == 0) {
                pruneDiskCacheIfNeeded(File(context.cacheDir, CACHE_SUBDIR))
            }
        }
        return bitmap
    }

    internal fun pruneDiskCacheIfNeeded(baseDir: File) {
        if (!baseDir.exists()) return
        val files = baseDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".jpg") }
            .toList()
        var totalBytes = files.sumOf { it.length() }
        if (totalBytes <= maxDiskBytes) return
        val targetBytes = (maxDiskBytes * 3L) / 4L
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (totalBytes <= targetBytes) return
            val len = file.length()
            if (file.delete()) {
                totalBytes -= len
            }
        }
    }

    internal fun resolveConfinedFile(context: Context, userId: String, itemId: String): File? {
        val userDir = resolveUserDir(context, userId) ?: return null
        val safeItem = sanitizeSegment(itemId)
        if (safeItem.isEmpty()) return null
        val candidate = File(userDir, "$safeItem.jpg")
        val canonicalRoot = runCatching { userDir.canonicalPath }.getOrNull() ?: return null
        val canonicalTarget = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
        if (!canonicalTarget.startsWith(canonicalRoot + File.separator)) return null
        return candidate
    }

    private fun resolveUserDir(context: Context, userId: String): File? {
        val safeUid = sanitizeSegment(userId)
        if (safeUid.isEmpty()) return null
        val baseDir = File(context.cacheDir, CACHE_SUBDIR)
        val candidate = File(baseDir, safeUid)
        val canonicalBase = runCatching { baseDir.canonicalPath }.getOrNull() ?: return null
        val canonicalUser = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
        if (!canonicalUser.startsWith(canonicalBase + File.separator)) return null
        return candidate
    }

    private fun cacheKey(userId: String, itemId: String): String =
        "${sanitizeSegment(userId)}:${sanitizeSegment(itemId)}"

    companion object {
        private const val CACHE_SUBDIR = "thumb_cache"
        private const val DEFAULT_MEMORY_CACHE_KB = 8 * 1024
        private const val DEFAULT_MAX_DISK_BYTES = 24L * 1024L * 1024L
        private const val DEFAULT_MISS_TTL_MS = 10L * 60L * 1_000L
        private const val MAX_MISSING_ENTRIES = 1_000
        private const val DISK_PRUNE_EVERY_N_WRITES = 16
        private val SAFE_ID_REGEX = Regex("[^A-Za-z0-9_-]")

        internal fun sanitizeSegment(raw: String): String =
            raw.trim().replace(SAFE_ID_REGEX, "_").take(128)
    }
}
