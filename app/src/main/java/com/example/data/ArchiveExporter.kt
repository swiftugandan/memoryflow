package com.example.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ArchiveExportFormat(val label: String, val mimeType: String, val extension: String) {
    JSON("JSON Backup (.json)", "application/json", "json"),
    MARKDOWN_ZIP("Markdown Bundle (.zip)", "application/zip", "zip")
}

data class ArchiveExportSummary(
    val format: ArchiveExportFormat,
    val memoriesCount: Int,
    val projectsCount: Int
)

/**
 * Exports a user's complete MemoryFlow archive (memories + Project Lenses) as portable JSON
 * or a human-readable Markdown .zip bundle via Android's Storage Access Framework.
 */
object ArchiveExporter {

    suspend fun exportToUri(
        context: Context,
        outputUri: Uri,
        format: ArchiveExportFormat,
        items: List<MemoryItem>,
        projects: List<ProjectLens>
    ): Result<ArchiveExportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = when (format) {
                ArchiveExportFormat.JSON -> buildJsonExport(items, projects).toByteArray(Charsets.UTF_8)
                ArchiveExportFormat.MARKDOWN_ZIP -> buildMarkdownZipBytes(items, projects)
            }
            val stream = context.contentResolver.openOutputStream(outputUri)
                ?: throw IllegalStateException("Could not open export destination.")
            stream.use { out ->
                out.write(bytes)
                out.flush()
            }
            ArchiveExportSummary(
                format = format,
                memoriesCount = items.size,
                projectsCount = projects.size
            )
        }
    }

    internal fun buildJsonExport(items: List<MemoryItem>, projects: List<ProjectLens>): String {
        val root = JSONObject()
        root.put("schemaVersion", 1)
        root.put("app", "MemoryFlow")
        root.put("exportedAt", isoTimestamp(System.currentTimeMillis()))
        root.put("memoriesCount", items.size)
        root.put("projectsCount", projects.size)

        val memArray = JSONArray()
        items.forEach { item ->
            memArray.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("type", item.type)
                    put("title", item.title)
                    put("rawUrl", item.rawUrl ?: JSONObject.NULL)
                    put("sourceDomain", item.sourceDomain ?: JSONObject.NULL)
                    put("rawText", item.rawText ?: JSONObject.NULL)
                    put("userWhisper", item.userWhisper ?: JSONObject.NULL)
                    put("aiSummary", item.aiSummary)
                    put("aestheticOrTone", item.aestheticOrTone ?: JSONObject.NULL)
                    put("concepts", JSONArray(item.concepts))
                    put("entities", JSONArray(item.entities))
                    put("nuggets", JSONArray(item.nuggets))
                    put("relatedItemIds", JSONArray(item.relatedItemIds))
                    put("relatedBridges", JSONArray(item.relatedBridges))
                    put("enrichmentStatus", item.enrichmentStatus)
                    put("bookmarked", item.bookmarked)
                    put("categoryName", item.categoryName ?: JSONObject.NULL)
                    put("intent", item.intent ?: JSONObject.NULL)
                    put("classificationState", item.classificationState ?: JSONObject.NULL)
                    put("createdAt", item.createdAt?.toDate()?.time?.let(::isoTimestamp) ?: JSONObject.NULL)
                    put("updatedAt", item.updatedAt?.toDate()?.time?.let(::isoTimestamp) ?: JSONObject.NULL)
                }
            )
        }
        root.put("memories", memArray)

        val projArray = JSONArray()
        projects.forEach { proj ->
            projArray.put(
                JSONObject().apply {
                    put("id", proj.id)
                    put("title", proj.title)
                    put("subtitle", proj.subtitle)
                    put("status", proj.status)
                    put("coverStyle", proj.coverStyle)
                    put("brainDump", proj.brainDump)
                    put("notes", JSONArray(proj.notes))
                    put("aiSynthesis", proj.aiSynthesis)
                    put("pinnedItemIds", JSONArray(proj.pinnedItemIds))
                    put("matchedItemIds", JSONArray(proj.matchedItemIds))
                    put("matchedBridges", JSONArray(proj.matchedBridges))
                    put("createdAt", proj.createdAt?.toDate()?.time?.let(::isoTimestamp) ?: JSONObject.NULL)
                    put("updatedAt", proj.updatedAt?.toDate()?.time?.let(::isoTimestamp) ?: JSONObject.NULL)
                }
            )
        }
        root.put("projects", projArray)

        return root.toString(2)
    }

    internal fun buildMarkdownZipBytes(items: List<MemoryItem>, projects: List<ProjectLens>): ByteArray {
        val baos = ByteArrayOutputStream()
        val itemsById = items.associateBy { it.id }
        val usedNames = mutableSetOf<String>()

        ZipOutputStream(baos).use { zip ->
            val readme = buildString {
                appendLine("# MemoryFlow Archive Export")
                appendLine()
                appendLine("- Exported at: ${isoTimestamp(System.currentTimeMillis())}")
                appendLine("- Memories: ${items.size}")
                appendLine("- Project Lenses: ${projects.size}")
                appendLine()
                appendLine("Memories live in `memories/` and Project Lenses live in `projects/`.")
            }
            writeZipEntry(zip, "README.md", readme)

            items.forEachIndexed { idx, item ->
                val slug = uniqueSlug(item.title.ifBlank { "memory_${idx + 1}" }, "memories", usedNames)
                val md = buildString {
                    appendLine("---")
                    appendLine("id: ${yamlEscape(item.id)}")
                    appendLine("title: ${yamlEscape(item.title)}")
                    appendLine("type: ${item.type}")
                    if (!item.categoryName.isNullOrBlank()) appendLine("cluster: ${yamlEscape(item.categoryName)}")
                    if (!item.intent.isNullOrBlank()) appendLine("intent: ${item.intent}")
                    appendLine("bookmarked: ${item.bookmarked}")
                    item.createdAt?.toDate()?.time?.let { appendLine("created_at: ${isoTimestamp(it)}") }
                    if (!item.rawUrl.isNullOrBlank()) appendLine("source_url: ${yamlEscape(item.rawUrl)}")
                    if (item.concepts.isNotEmpty()) {
                        appendLine("concepts: [${item.concepts.joinToString(", ") { yamlEscape(it) }}]")
                    }
                    appendLine("---")
                    appendLine()
                    appendLine("# ${item.title}")
                    appendLine()
                    if (!item.userWhisper.isNullOrBlank()) {
                        appendLine("> **Why Whisper:** ${item.userWhisper}")
                        appendLine()
                    }
                    if (item.aiSummary.isNotBlank()) {
                        appendLine("## Summary")
                        appendLine(item.aiSummary)
                        appendLine()
                    }
                    if (item.nuggets.isNotEmpty()) {
                        appendLine("## Key Nuggets")
                        item.nuggets.forEach { appendLine("- $it") }
                        appendLine()
                    }
                    if (!item.rawText.isNullOrBlank()) {
                        appendLine("## Original Notes")
                        appendLine(item.rawText)
                        appendLine()
                    }
                    if (item.relatedItemIds.isNotEmpty()) {
                        appendLine("## Archive Bridges")
                        item.relatedItemIds.forEachIndexed { bIdx, relId ->
                            val relTitle = itemsById[relId]?.title ?: relId
                            val bridge = item.relatedBridges.getOrNull(bIdx).orEmpty()
                            appendLine("- **$relTitle**${if (bridge.isNotBlank()) " — $bridge" else ""}")
                        }
                    }
                }
                writeZipEntry(zip, "memories/$slug.md", md)
            }

            projects.forEachIndexed { idx, proj ->
                val slug = uniqueSlug(proj.title.ifBlank { "project_${idx + 1}" }, "projects", usedNames)
                val md = buildString {
                    appendLine("---")
                    appendLine("id: ${yamlEscape(proj.id)}")
                    appendLine("title: ${yamlEscape(proj.title)}")
                    appendLine("status: ${proj.status}")
                    proj.updatedAt?.toDate()?.time?.let { appendLine("updated_at: ${isoTimestamp(it)}") }
                    appendLine("---")
                    appendLine()
                    appendLine("# ${proj.title}")
                    if (proj.subtitle.isNotBlank()) {
                        appendLine("*${proj.subtitle}*")
                    }
                    appendLine()
                    if (proj.aiSynthesis.isNotBlank()) {
                        appendLine("## Project Lens Synthesis")
                        appendLine(proj.aiSynthesis)
                        appendLine()
                    }
                    if (proj.brainDump.isNotBlank()) {
                        appendLine("## Brain Dump")
                        appendLine(proj.brainDump)
                        appendLine()
                    }
                    if (proj.notes.isNotEmpty()) {
                        appendLine("## Quick Notes")
                        proj.notes.forEach { appendLine("- $it") }
                        appendLine()
                    }
                    val linkedIds = (proj.pinnedItemIds + proj.matchedItemIds).distinct()
                    if (linkedIds.isNotEmpty()) {
                        appendLine("## Connected Memories")
                        linkedIds.forEach { id ->
                            val title = itemsById[id]?.title ?: id
                            val badge = if (id in proj.pinnedItemIds) " (Pinned)" else ""
                            appendLine("- $title$badge")
                        }
                    }
                }
                writeZipEntry(zip, "projects/$slug.md", md)
            }
        }
        return baos.toByteArray()
    }

    private fun writeZipEntry(zip: ZipOutputStream, path: String, content: String) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun uniqueSlug(raw: String, folder: String, used: MutableSet<String>): String {
        val base = raw.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(48)
            .ifEmpty { "entry" }
        var candidate = base
        var suffix = 2
        while (!used.add("$folder/$candidate")) {
            candidate = "${base}_$suffix"
            suffix++
        }
        return candidate
    }

    private fun yamlEscape(value: String): String {
        val sanitized = value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
        return "\"$sanitized\""
    }

    private fun isoTimestamp(epochMs: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(epochMs))
    }
}
