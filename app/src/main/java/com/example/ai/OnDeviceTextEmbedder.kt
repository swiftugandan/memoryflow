package com.example.ai

import android.content.Context
import android.util.Base64
import android.util.Log
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private const val EMBEDDER_TAG = "OnDeviceTextEmbedder"
internal const val EMBEDDER_MODEL_VERSION = "mediapipe_use_fp32_v1"
private const val MODEL_FILE_NAME = "universal_sentence_encoder.tflite"
private const val MODEL_SHA256_SIDECAR = "universal_sentence_encoder.tflite.sha256"
private const val MODEL_DOWNLOAD_URL =
    "https://storage.googleapis.com/mediapipe-models/text_embedder/universal_sentence_encoder/float32/1/universal_sentence_encoder.tflite"
private const val MIN_VALID_MODEL_BYTES = 4_000_000L
private const val MAX_VALID_MODEL_BYTES = 25_000_000L
private const val IDLE_UNLOAD_TIMEOUT_MS = 180_000L

/**
 * On-device neural text embedder backed by MediaPipe Tasks Text (`universal_sentence_encoder.tflite`).
 *
 * - Downloads the ~6.1 MB TFLite model asset once to private app storage using atomic commit.
 * - Verifies in-transit GCS MD5 header (`x-goog-hash`), TFLite `"TFL3"` flatbuffer magic bytes,
 *   and at-rest SHA-256 sidecar digest on every load before memory-mapping.
 * - Gracefully degrades to `null` if offline prior to first download so lexical + World Map search never breaks.
 */
class OnDeviceTextEmbedder(
    private val appContext: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
) {
    private val initMutex = Mutex()
    private val embedLock = Any()
    private val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idleUnloadJob: Job? = null

    @Volatile
    private var textEmbedder: TextEmbedder? = null

    private val queryCache = object : LinkedHashMap<String, FloatArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?): Boolean =
            size > 64
    }

    private fun touchActivity() {
        idleUnloadJob?.cancel()
        idleUnloadJob = idleScope.launch {
            delay(IDLE_UNLOAD_TIMEOUT_MS)
            unloadInterpreter()
        }
    }

    private fun unloadInterpreter() {
        synchronized(embedLock) {
            try {
                textEmbedder?.close()
            } catch (_: Exception) {
            }
            textEmbedder = null
        }
    }

    private fun modelsDir(): File = File(appContext.filesDir, "models").apply {
        if (!exists()) mkdirs()
    }

    private fun modelFile(): File = File(modelsDir(), MODEL_FILE_NAME)

    private fun sha256SidecarFile(): File = File(modelsDir(), MODEL_SHA256_SIDECAR)

    fun isModelCached(): Boolean {
        val file = modelFile()
        val sidecar = sha256SidecarFile()
        if (!file.exists() || file.length() < MIN_VALID_MODEL_BYTES) return false
        return if (sidecar.exists()) {
            val expected = runCatching { sidecar.readText().trim() }.getOrNull()
            verifyModelFileIntegrity(file, expected)
        } else {
            hasValidTfliteMagic(file)
        }
    }

    fun isReady(): Boolean = textEmbedder != null

    /**
     * Ensures the model file exists locally (downloading once if missing), verifies cryptographic
     * integrity and TFLite header magic bytes, and initializes MediaPipe.
     */
    suspend fun ensureInitialized(
        onStageChanged: (SemanticIndexStage) -> Unit = {}
    ): Result<Unit> = initMutex.withLock {
        if (textEmbedder != null) return Result.success(Unit)

        return try {
            val file = modelFile()
            val sidecar = sha256SidecarFile()
            val needsDownload = if (!file.exists() || file.length() < MIN_VALID_MODEL_BYTES || !hasValidTfliteMagic(file)) {
                true
            } else if (sidecar.exists()) {
                val expectedSha = runCatching { sidecar.readText().trim() }.getOrNull()
                !verifyModelFileIntegrity(file, expectedSha)
            } else {
                // Backfill verified SHA-256 sidecar for an existing valid TFLite file
                val computed = computeSha256Hex(file)
                runCatching { sidecar.writeText(computed) }
                false
            }

            if (needsDownload) {
                runCatching { file.delete() }
                runCatching { sidecar.delete() }
                onStageChanged(SemanticIndexStage.DOWNLOADING_MODEL)
                downloadModelAtomically(file, sidecar)
            }

            withContext(Dispatchers.Default) {
                val mappedBuffer = FileInputStream(file).use { fis ->
                    fis.channel.use { channel ->
                        channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size())
                    }
                }
                val baseOptions = BaseOptions.builder()
                    .setModelAssetBuffer(mappedBuffer)
                    .build()
                val options = TextEmbedder.TextEmbedderOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setL2Normalize(true)
                    .build()
                textEmbedder = TextEmbedder.createFromOptions(appContext, options)
            }
            touchActivity()
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(EMBEDDER_TAG, "On-device embedder unavailable; falling back to lexical mode", e)
            val file = modelFile()
            if (file.exists() && (file.length() < MIN_VALID_MODEL_BYTES || !hasValidTfliteMagic(file))) {
                runCatching { file.delete() }
                runCatching { sha256SidecarFile().delete() }
            }
            Result.failure(e)
        }
    }

    private suspend fun downloadModelAtomically(targetFile: File, sidecarFile: File) = withContext(Dispatchers.IO) {
        val tempFile = File.createTempFile("use_model_", ".tmp", targetFile.parentFile)
        try {
            val request = Request.Builder()
                .url(MODEL_DOWNLOAD_URL)
                .header("User-Agent", "MemoryFlow-Android/1.0")
                .build()

            val sha256 = MessageDigest.getInstance("SHA-256")
            val md5 = MessageDigest.getInstance("MD5")
            var expectedMd5Base64: String? = null
            var totalBytes = 0L

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Model download failed (HTTP ${response.code})")
                }
                expectedMd5Base64 = extractGcsMd5Header(response.headers("x-goog-hash"))
                val body = response.body ?: throw IllegalStateException("Empty model response body")
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            totalBytes += read
                            if (totalBytes > MAX_VALID_MODEL_BYTES) {
                                throw IllegalStateException("Model download exceeded maximum allowed size")
                            }
                            sha256.update(buffer, 0, read)
                            md5.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                        }
                        output.fd.sync()
                    }
                }
            }

            if (totalBytes < MIN_VALID_MODEL_BYTES) {
                throw IllegalStateException("Downloaded model file was incomplete ($totalBytes bytes)")
            }
            if (!hasValidTfliteMagic(tempFile)) {
                throw IllegalStateException("Downloaded model failed TFLite format header check")
            }
            if (!expectedMd5Base64.isNullOrBlank()) {
                val actualMd5 = Base64.encodeToString(md5.digest(), Base64.NO_WRAP)
                if (actualMd5 != expectedMd5Base64) {
                    throw IllegalStateException("Downloaded model failed cryptographic digest verification")
                }
            }

            val verifiedSha256Hex = sha256.digest().joinToString("") { "%02x".format(it) }
            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
            }
            sidecarFile.writeText(verifiedSha256Hex)
        } finally {
            if (tempFile.exists()) {
                runCatching { tempFile.delete() }
            }
        }
    }

    suspend fun embedText(text: String, useQueryCache: Boolean = false): FloatArray? {
        val normalized = text.trim().take(2_800)
        if (normalized.isEmpty()) return null

        if (useQueryCache) {
            synchronized(queryCache) {
                queryCache[normalized]?.let { return it }
            }
        }

        val embedder = textEmbedder ?: return null
        touchActivity()
        return withContext(Dispatchers.Default) {
            try {
                val raw = synchronized(embedLock) {
                    val active = textEmbedder ?: return@synchronized null
                    val result = active.embed(normalized)
                    val first = result.embeddingResult().embeddings().firstOrNull()
                    first?.floatEmbedding()
                } ?: return@withContext null

                if (raw.isEmpty()) return@withContext null
                val l2 = HybridMemoryRetriever.l2Normalize(raw)
                if (useQueryCache) {
                    synchronized(queryCache) {
                        queryCache[normalized] = l2
                    }
                }
                l2
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(EMBEDDER_TAG, "Embedding inference failed: ${e.message}")
                null
            }
        }
    }

    fun clearQueryCache() {
        synchronized(queryCache) {
            queryCache.clear()
        }
    }

    fun close() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        unloadInterpreter()
        clearQueryCache()
    }

    companion object {
        internal fun hasValidTfliteMagic(file: File): Boolean {
            if (!file.exists() || file.length() < 8L) return false
            return runCatching {
                FileInputStream(file).use { fis ->
                    val header = ByteArray(8)
                    val read = fis.read(header)
                    read == 8 &&
                        header[4] == 'T'.code.toByte() &&
                        header[5] == 'F'.code.toByte() &&
                        header[6] == 'L'.code.toByte() &&
                        header[7] == '3'.code.toByte()
                }
            }.getOrDefault(false)
        }

        internal fun computeSha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = fis.read(buf)
                    if (read < 0) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        internal fun verifyModelFileIntegrity(file: File, expectedSha256Hex: String?): Boolean {
            if (!file.exists() || expectedSha256Hex.isNullOrBlank()) return false
            if (!hasValidTfliteMagic(file)) return false
            val actual = runCatching { computeSha256Hex(file) }.getOrNull() ?: return false
            return actual.equals(expectedSha256Hex.trim(), ignoreCase = true)
        }

        internal fun extractGcsMd5Header(hashHeaders: List<String>): String? {
            for (header in hashHeaders) {
                header.split(',').forEach { part ->
                    val trimmed = part.trim()
                    if (trimmed.startsWith("md5=", ignoreCase = true)) {
                        return trimmed.substring(4).trim().takeIf { it.isNotEmpty() }
                    }
                }
            }
            return null
        }
    }
}
