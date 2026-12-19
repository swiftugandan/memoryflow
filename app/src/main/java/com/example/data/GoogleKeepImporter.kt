package com.example.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

data class ImportedKeepNote(
    val stableId: String,
    val title: String,
    val body: String,
    val url: String?,
    val labels: List<String>,
    val createdEpochMillis: Long?,
    val isSubstantive: Boolean,
    val attachmentRef: String? = null,
    val imageAttachmentBytes: ByteArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ImportedKeepNote) return false
        return stableId == other.stableId &&
            title == other.title &&
            body == other.body &&
            url == other.url &&
            labels == other.labels &&
            createdEpochMillis == other.createdEpochMillis &&
            isSubstantive == other.isSubstantive &&
            attachmentRef == other.attachmentRef &&
            (imageAttachmentBytes?.contentEquals(other.imageAttachmentBytes) ?: (other.imageAttachmentBytes == null))
    }

    override fun hashCode(): Int {
        var result = stableId.hashCode()
        result = 31 * result + title.hashCode()
        result = 31 * result + body.hashCode()
        result = 31 * result + (url?.hashCode() ?: 0)
        result = 31 * result + labels.hashCode()
        result = 31 * result + (createdEpochMillis?.hashCode() ?: 0)
        result = 31 * result + isSubstantive.hashCode()
        result = 31 * result + (attachmentRef?.hashCode() ?: 0)
        result = 31 * result + (imageAttachmentBytes?.contentHashCode() ?: 0)
        return result
    }
}

object GoogleKeepImporter {
    private const val MAX_ZIP_ENTRY_BYTES = 2 * 1024 * 1024
    private const val MAX_IMAGE_ENTRY_BYTES = 4 * 1024 * 1024
    private const val MAX_IMAGE_ATTACHMENTS = 60
    private const val MAX_SINGLE_FILE_BYTES = 10 * 1024 * 1024

    private val IMAGE_EXTENSIONS = setOf(".jpg", ".jpeg", ".png", ".webp")
    private val HTML_TITLE_REGEX = Regex("""<div[^>]*class=["'][^"']*title[^"']*["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HTML_CONTENT_REGEX = Regex("""<div[^>]*class=["'][^"']*content[^"']*["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HTML_LABEL_REGEX = Regex("""<span[^>]*class=["'][^"']*label-name[^"']*["'][^>]*>(.*?)</span>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HTML_IMG_SRC_REGEX = Regex("""<img[^>]*src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val HTML_TAG_REGEX = Regex("<[^>]+>")

    suspend fun parseFromUri(
        context: Context,
        uri: Uri,
        maxNotes: Int = 2500
    ): List<ImportedKeepNote> = withContext(Dispatchers.IO) {
        val notes = linkedMapOf<String, ImportedKeepNote>()
        val zipImageMap = linkedMapOf<String, ByteArray>()
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
        val pathHint = uri.toString().lowercase(Locale.US)
        val looksLikeZip = mime.contains("zip") || pathHint.endsWith(".zip")

        if (looksLikeZip) {
            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val safeName = entry.name.orEmpty()
                        val isPathSafe = !entry.isDirectory && !safeName.contains("..") && !safeName.startsWith("/")
                        if (isPathSafe) {
                            val lower = safeName.lowercase(Locale.US)
                            val baseName = safeName.substringAfterLast('/').lowercase(Locale.US)
                            when {
                                notes.size < maxNotes && lower.endsWith(".json") -> {
                                    val jsonText = readBoundedBytes(zip, MAX_ZIP_ENTRY_BYTES)?.toString(Charsets.UTF_8)
                                    if (!jsonText.isNullOrBlank()) {
                                        parseKeepJsonContent(jsonText).forEach { note ->
                                            if (notes.size < maxNotes && note.stableId !in notes) {
                                                notes[note.stableId] = note
                                            }
                                        }
                                    }
                                }
                                notes.size < maxNotes && (lower.endsWith(".html") || lower.endsWith(".htm")) &&
                                    baseName != "index.html" && baseName != "archive_browser.html" -> {
                                    val htmlText = readBoundedBytes(zip, MAX_ZIP_ENTRY_BYTES)?.toString(Charsets.UTF_8)
                                    if (!htmlText.isNullOrBlank()) {
                                        parseKeepHtmlContent(htmlText, fallbackTitle = baseName.substringBeforeLast('.'))?.let { note ->
                                            if (notes.size < maxNotes && note.stableId !in notes) {
                                                notes[note.stableId] = note
                                            }
                                        }
                                    }
                                }
                                zipImageMap.size < MAX_IMAGE_ATTACHMENTS && IMAGE_EXTENSIONS.any { lower.endsWith(it) } -> {
                                    val bytes = readBoundedBytes(zip, MAX_IMAGE_ENTRY_BYTES)
                                    if (bytes != null && bytes.isNotEmpty()) {
                                        zipImageMap[baseName] = bytes
                                    }
                                }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }
        }

        if (notes.isEmpty()) {
            val rawText = context.contentResolver.openInputStream(uri)?.use { stream ->
                readBoundedBytes(stream, MAX_SINGLE_FILE_BYTES)?.toString(Charsets.UTF_8)
            }.orEmpty()
            if (rawText.isNotBlank()) {
                parseKeepJsonContent(rawText).take(maxNotes).forEach { note ->
                    notes[note.stableId] = note
                }
                if (notes.isEmpty() && (mime.contains("html") || pathHint.endsWith(".html") || rawText.contains("<html", ignoreCase = true))) {
                    parseKeepHtmlContent(rawText, fallbackTitle = "Keep Note")?.let { note ->
                        notes[note.stableId] = note
                    }
                }
                if (notes.isEmpty()) {
                    val cleaned = rawText.trim()
                    if (cleaned.isNotEmpty()) {
                        val title = cleaned.lines().first().take(72)
                        val url = UrlMetadataExtractor.extractFirstUrl(cleaned)
                        val id = computeStableId(title, cleaned, null)
                        notes[id] = ImportedKeepNote(
                            stableId = id,
                            title = title,
                            body = cleaned.take(5000),
                            url = url,
                            labels = emptyList(),
                            createdEpochMillis = null,
                            isSubstantive = cleaned.length >= 35 || url != null
                        )
                    }
                }
            }
        }

        // Link extracted ZIP image attachments onto matching notes
        val enrichedNotes = if (zipImageMap.isEmpty()) {
            notes.values.toList()
        } else {
            notes.values.map { note ->
                val ref = note.attachmentRef?.substringAfterLast('/')?.lowercase(Locale.US)
                val matchedBytes = ref?.let { zipImageMap[it] }
                if (matchedBytes != null) {
                    note.copy(imageAttachmentBytes = matchedBytes, isSubstantive = true)
                } else {
                    note
                }
            }
        }

        // Sort newest first so the most recent substantive notes are enriched first
        enrichedNotes.sortedByDescending { it.createdEpochMillis ?: Long.MAX_VALUE }
    }

    internal fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                return null
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    internal fun parseKeepHtmlContent(rawHtml: String, fallbackTitle: String = "Keep Note"): ImportedKeepNote? {
        if (rawHtml.isBlank()) return null
        if (Regex("""class=["'][^"']*\btrashed\b[^"']*["']""", RegexOption.IGNORE_CASE).containsMatchIn(rawHtml)) return null

        val cleaner = UrlMetadataExtractor()
        val titleMatch = HTML_TITLE_REGEX.find(rawHtml)?.groupValues?.getOrNull(1)
        val rawTitle = titleMatch?.let { stripHtml(it, cleaner) }.orEmpty().ifBlank { fallbackTitle.trim() }

        val contentMatch = HTML_CONTENT_REGEX.find(rawHtml)?.groupValues?.getOrNull(1)
        val body = contentMatch?.let {
            val withNewlines = it.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("</li>", RegexOption.IGNORE_CASE), "\n")
            stripHtml(withNewlines, cleaner)
        }.orEmpty()

        val labels = HTML_LABEL_REGEX.findAll(rawHtml)
            .mapNotNull { m -> stripHtml(m.groupValues[1], cleaner).takeIf { it.isNotBlank() } }
            .distinct()
            .take(6)
            .toList()

        val imgRef = HTML_IMG_SRC_REGEX.find(rawHtml)?.groupValues?.getOrNull(1)?.trim()
            ?.takeIf { ref ->
                !ref.startsWith("http", ignoreCase = true) &&
                    !ref.startsWith("data:", ignoreCase = true) &&
                    !ref.contains("..")
            }

        if (rawTitle.isBlank() && body.isBlank() && imgRef == null) return null

        val firstUrl = UrlMetadataExtractor.extractFirstUrl(body)
        val finalTitle = rawTitle.ifBlank { body.lines().firstOrNull()?.take(72) ?: "Keep Note" }.take(120)
        val finalBody = body.ifBlank { finalTitle }.take(5000)
        val substantive = finalBody.length >= 35 || firstUrl != null || imgRef != null

        return ImportedKeepNote(
            stableId = computeStableId(finalTitle, finalBody, null),
            title = finalTitle,
            body = finalBody,
            url = firstUrl,
            labels = labels,
            createdEpochMillis = null,
            isSubstantive = substantive,
            attachmentRef = imgRef
        )
    }

    private fun stripHtml(fragment: String, cleaner: UrlMetadataExtractor): String {
        val noTags = HTML_TAG_REGEX.replace(fragment, " ")
        return cleaner.cleanHtmlText(noTags)
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    internal fun parseKeepJsonContent(rawJson: String): List<ImportedKeepNote> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        val results = mutableListOf<ImportedKeepNote>()
        runCatching {
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let(::extractSingleKeepObject)?.let(results::add)
                }
            } else if (trimmed.startsWith("{")) {
                extractSingleKeepObject(JSONObject(trimmed))?.let(results::add)
            }
        }
        return results
    }

    private fun extractSingleKeepObject(obj: JSONObject): ImportedKeepNote? {
        if (obj.optBoolean("isTrashed", false)) return null
        val title = obj.optString("title").trim()
        val textContent = obj.optString("textContent").trim()
        val checklistBuilder = StringBuilder()
        var checklistItemsCount = 0
        val listContent = obj.optJSONArray("listContent")
        if (listContent != null) {
            for (i in 0 until listContent.length()) {
                val item = listContent.optJSONObject(i) ?: continue
                val line = item.optString("text").trim()
                if (line.isNotEmpty()) {
                    checklistItemsCount++
                    val mark = if (item.optBoolean("isChecked", false)) "[x]" else "[ ]"
                    checklistBuilder.appendLine("$mark $line")
                }
            }
        }
        val body = buildString {
            if (textContent.isNotEmpty()) appendLine(textContent)
            if (checklistBuilder.isNotEmpty()) append(checklistBuilder.toString().trim())
        }.trim()

        var attachmentRef: String? = null
        val attachments = obj.optJSONArray("attachments")
        if (attachments != null) {
            for (i in 0 until attachments.length()) {
                val att = attachments.optJSONObject(i) ?: continue
                val mime = att.optString("mimetype").lowercase(Locale.US)
                val filePath = att.optString("filePath").trim()
                if (filePath.isNotEmpty() && !filePath.contains("..") &&
                    (mime.startsWith("image/") || IMAGE_EXTENSIONS.any { filePath.lowercase(Locale.US).endsWith(it) })
                ) {
                    attachmentRef = filePath
                    break
                }
            }
        }

        if (title.isEmpty() && body.isEmpty() && attachmentRef == null) return null

        val labels = mutableListOf<String>()
        val labelsArr = obj.optJSONArray("labels")
        if (labelsArr != null) {
            for (i in 0 until labelsArr.length()) {
                val labelName = labelsArr.optJSONObject(i)?.optString("name")?.trim()
                if (!labelName.isNullOrEmpty()) labels.add(labelName)
            }
        }

        val annotations = obj.optJSONArray("annotations")
        var firstUrl = UrlMetadataExtractor.extractFirstUrl(body)
        if (firstUrl == null && annotations != null) {
            for (i in 0 until annotations.length()) {
                val candidate = annotations.optJSONObject(i)?.optString("url")?.trim()
                if (!candidate.isNullOrEmpty()) {
                    firstUrl = candidate
                    break
                }
            }
        }

        val createdUsec = obj.optLong("createdTimestampUsec", 0L)
            .takeIf { it > 0L }
            ?: obj.optLong("userEditedTimestampUsec", 0L).takeIf { it > 0L }
        val maxSafeMillis = System.currentTimeMillis() - 2_000L
        val createdMillis = createdUsec?.div(1000L)?.coerceAtMost(maxSafeMillis)?.takeIf { it > 946_684_800_000L }

        val finalTitle = title.ifEmpty { body.lines().firstOrNull()?.take(72) ?: "Keep Note" }
        val finalBody = body.ifEmpty { finalTitle }.take(5000)

        // Skip LLM enrichment for trivial short errands/checklists to save cost while keeping full text searchable
        val looksLikeShortErrandList = textContent.isEmpty() && checklistItemsCount <= 4 && finalBody.length < 90 && firstUrl == null && attachmentRef == null
        val substantive = !looksLikeShortErrandList && (finalBody.length >= 35 || firstUrl != null || attachmentRef != null)

        return ImportedKeepNote(
            stableId = computeStableId(finalTitle, finalBody, createdMillis),
            title = finalTitle,
            body = finalBody,
            url = firstUrl,
            labels = labels.distinct().take(6),
            createdEpochMillis = createdMillis,
            isSubstantive = substantive,
            attachmentRef = attachmentRef
        )
    }

    internal fun computeStableId(title: String, body: String, createdMillis: Long?): String {
        val raw = "${title.lowercase()}|${body.take(400)}|${createdMillis ?: 0L}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val hex = digest.take(8).joinToString("") { "%02x".format(it) }
        return "keep_$hex"
    }
}
