package com.example.data

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Records compact AAC/M4A voice memos into a private, path-confined cache directory
 * for Gemini multimodal audio transcription and memory enrichment.
 */
class VoiceMemoRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var activeFile: File? = null

    fun start(): Result<File> {
        stopSilently()
        return runCatching {
            val dir = memosDirectory(context)
            val file = File(dir, "memo_${System.currentTimeMillis()}.m4a")
            val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(22_050)
                setAudioEncodingBitRate(64_000)
                setMaxDuration(MAX_DURATION_MS)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = mediaRecorder
            activeFile = file
            file
        }.onFailure {
            stopSilently()
        }
    }

    fun currentAmplitudeNormalized(): Float {
        val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
        return (amp.toFloat() / 18_000f).coerceIn(0.08f, 1f)
    }

    fun stop(): File? {
        val current = activeFile
        return try {
            recorder?.stop()
            recorder?.release()
            recorder = null
            activeFile = null
            current?.takeIf { it.exists() && it.length() > 0L }
        } catch (_: Exception) {
            stopSilently()
            runCatching { current?.delete() }
            null
        }
    }

    fun cancel() {
        val current = activeFile
        stopSilently()
        if (current != null) {
            deleteConfinedMemo(context, current)
        }
    }

    private fun stopSilently() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        activeFile = null
    }

    companion object {
        const val MAX_DURATION_MS = 180_000 // 3 minutes
        private const val MAX_AUDIO_BYTES = 4 * 1024 * 1024
        private const val VOICE_MEMOS_DIR = "voice_memos"

        private fun memosDirectory(context: Context): File =
            File(context.cacheDir, VOICE_MEMOS_DIR).apply { if (!exists()) mkdirs() }

        suspend fun copyUriToConfinedMemo(context: Context, uri: android.net.Uri): File? = withContext(Dispatchers.IO) {
            val dir = memosDirectory(context)
            val target = File(dir, "shared_audio_${System.currentTimeMillis()}.audio")
            try {
                val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_AUDIO_BYTES) {
                                return@use -1L
                            }
                            output.write(buffer, 0, read)
                        }
                        total
                    }
                } ?: -1L
                if (copied <= 0L) {
                    runCatching { target.delete() }
                    null
                } else {
                    target
                }
            } catch (_: Exception) {
                runCatching { target.delete() }
                null
            }
        }

        suspend fun readBoundedAudioBytes(context: Context, file: File): ByteArray? = withContext(Dispatchers.IO) {
            val confined = resolveConfinedFile(context, file) ?: return@withContext null
            if (!confined.exists() || confined.length() <= 0L || confined.length() > MAX_AUDIO_BYTES) {
                return@withContext null
            }
            runCatching { confined.readBytes() }.getOrNull()
        }

        fun deleteConfinedMemo(context: Context, file: File?) {
            if (file == null) return
            val confined = resolveConfinedFile(context, file) ?: return
            if (confined.exists()) {
                runCatching { confined.delete() }
            }
        }

        fun cleanupStaleMemos(context: Context, maxAgeMs: Long = 2L * 60L * 60L * 1000L) {
            runCatching {
                val dir = File(context.cacheDir, VOICE_MEMOS_DIR)
                if (!dir.exists() || !dir.isDirectory) return
                val cutoff = System.currentTimeMillis() - maxAgeMs
                dir.listFiles()?.forEach { file ->
                    if (file.isFile && file.lastModified() < cutoff) {
                        runCatching { file.delete() }
                    }
                }
            }
        }

        private fun resolveConfinedFile(context: Context, candidate: File): File? {
            val baseCanonical = runCatching { memosDirectory(context).canonicalPath }.getOrNull() ?: return null
            val candidateCanonical = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
            return candidate.takeIf { candidateCanonical.startsWith("$baseCanonical${File.separator}") }
        }
    }
}
