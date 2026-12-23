package com.example.ai.agent

import com.example.ai.CitationFormatter
import com.example.ai.LocalMemoryRetriever
import com.example.ai.WorldChatReply
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.data.WorldChatMessage
import com.google.firebase.Timestamp
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import java.text.SimpleDateFormat
import java.util.Locale

private const val DIGEST_CHAR_BUDGET = 18_000
private const val HISTORY_CHAR_BUDGET = 6_500

private val SOURCES_TRAILER_REGEX = Regex(
    """\[\[\s*SOURCES\s*:\s*([^\]]*)\]\]""",
    RegexOption.IGNORE_CASE
)
private val IDEA_TRAILER_REGEX = Regex(
    """\[\[\s*IDEA\s*:\s*([^\]]*)\]\]""",
    RegexOption.IGNORE_CASE
)
private val PARTIAL_TRAILER_SUFFIX_REGEX = Regex(
    """\n*\[\[(?:SOURCES|IDEA)?[^\]]*$""",
    RegexOption.IGNORE_CASE
)

/**
 * Pure prompt, history, trailer-stripping, and citation parsing helpers for Talk to Your World.
 */
internal object GroundingContextBuilder {

    fun buildSystemPrompt(
        initialCandidates: List<MemoryItem>,
        projects: List<ProjectLens>,
        smartCategories: List<SmartCategory>,
        queryText: String,
        totalArchiveSize: Int,
        worldMap: String
    ): String {
        val digest = buildBudgetedArchiveDigest(initialCandidates, queryText)
        val projectBlock = if (projects.isNotEmpty()) {
            buildString {
                appendLine("\nActive Project Lenses:")
                projects.take(6).forEach { p ->
                    appendLine("- ${p.title} (${p.status}): ${p.subtitle.take(100)} | ${p.brainDump.take(140)}")
                }
            }
        } else {
            ""
        }
        val categoryBlock = if (smartCategories.isNotEmpty()) {
            buildString {
                appendLine("\nEmergent Smart Clusters:")
                smartCategories.take(12).forEach { c ->
                    appendLine("- ${c.name}: ${c.description.take(120)}")
                }
            }
        } else {
            ""
        }

        return """
            You are MemoryFlow's 'Talk to Your World' thinking partner. You know the user through the links, Keep notes, screenshots, quotes, and 'Why' Whispers they chose to keep (full corpus size: $totalArchiveSize memories).

            Quality & Grounding Rules:
            - Ground your answer directly in the user's actual saved items. Weave their human-readable titles, eras, nuggets, and 'Why' Whispers naturally into clear, scannable Markdown (use **bold** for titles or key concepts and short bullet lists when comparing multiple ideas).
            - NEVER write raw IDs, [id=...], [Ref 1], (Ref 2), or bracketed reference numbers anywhere in your prose. Always refer to items solely by their human-readable titles.
            - Connect dots across multiple saves instead of merely listing items one by one. If the archive has a genuine gap, say so candidly while synthesizing what IS there.
            - You have local full-corpus tools (`semantic_search_archive`, `browse_category`, `browse_intent`, `browse_concept`, `browse_entity`, `find_similar_items`, `browse_timeline`, `read_full_memory`, `inspect_project`) covering all $totalArchiveSize memories. The pre-loaded digest below holds the top ${initialCandidates.size} candidates; whenever the user asks about a specific person/book/tool/brand/place call `browse_entity`, whenever they ask what else connects to or echoes a memory call `find_similar_items` (use `mode="cross_domain"` for surprising cross-cluster echoes), and whenever they ask about a Smart Cluster, intent type, concept, or era not deeply represented in the digest, proactively call the relevant tool before answering. If the pre-loaded digest already answers a focused question completely, respond immediately.
            - On the VERY LAST LINE of your response, append a compact machine-readable source line with the 1-based Ref numbers you genuinely used (for example: `[[SOURCES: 1, 4]]`).
            - ONLY when proposing a concrete buildable project or creative experiment, also append a single final line: `[[IDEA: Crisp Short Title | Concrete 2-sentence mini-blueprint inspired by the saves | tag1, tag2, tag3]]`.

            Archive World Map (entire corpus overview):
            $worldMap
            $categoryBlock

            Pre-Loaded Semantic & Anchor Digest (${initialCandidates.size} of $totalArchiveSize memories):
            ${digest.ifBlank { "(Archive is currently empty)" }}
            $projectBlock
        """.trimIndent()
    }

    private fun buildBudgetedArchiveDigest(
        items: List<MemoryItem>,
        queryText: String
    ): String = buildString {
        items.forEachIndexed { idx, item ->
            val era = formatEraWithMonth(item.createdAt)
            val line = buildString {
                append("[Ref ${idx + 1}] (${item.type}, saved $era) \"${item.title}\"")
                if (!item.categoryName.isNullOrBlank()) append(" | Cluster: ${item.categoryName}")
                item.intentEnum()?.let { append(" | Intent: ${it.label}") }
                if (!item.userWhisper.isNullOrBlank()) append(" | Why: ${item.userWhisper.take(160)}")
                if (item.aiSummary.isNotBlank()) append(" | Summary: ${item.aiSummary.take(220)}")
                if (item.nuggets.isNotEmpty()) append(" | Nuggets: ${item.nuggets.take(2).joinToString("; ").take(200)}")
                val snippet = LocalMemoryRetriever.extractRelevantSnippet(item.rawText, queryText, 180)
                if (!snippet.isNullOrBlank() && !item.aiSummary.contains(snippet.take(40), ignoreCase = true)) {
                    append(" | Excerpt: $snippet")
                }
                if (!item.aestheticOrTone.isNullOrBlank()) append(" | Vibe: ${item.aestheticOrTone.take(80)}")
                if (item.concepts.isNotEmpty()) append(" | Concepts: ${item.concepts.take(5).joinToString(", ")}")
            }
            if (length + line.length + 1 <= DIGEST_CHAR_BUDGET) {
                appendLine(line)
            }
        }
    }

    fun formatEraWithMonth(timestamp: Timestamp?): String {
        val date = timestamp?.toDate() ?: return "recently"
        val diffSec = ((System.currentTimeMillis() - date.time) / 1000L).coerceAtLeast(0L)
        val rel = when {
            diffSec < 3_600L -> "today"
            diffSec < 86_400L -> "${diffSec / 3_600L}h ago"
            diffSec < 604_800L -> "${diffSec / 86_400L}d ago"
            diffSec < 2_592_000L -> "${diffSec / 604_800L}w ago"
            diffSec < 31_536_000L -> "${diffSec / 2_592_000L}mo ago"
            else -> "${diffSec / 31_536_000L}y ago"
        }
        val monthYear = SimpleDateFormat("MMM yyyy", Locale.US).format(date)
        return "$rel, $monthYear"
    }

    fun buildMultiTurnHistory(
        threadHistory: List<WorldChatMessage>,
        currentQuestion: String,
        allItemsById: Map<String, MemoryItem>
    ): List<Content> {
        val cleaned = threadHistory
            .filter { msg ->
                msg.text.isNotBlank() &&
                    !msg.text.startsWith("I hit a snag synthesizing") &&
                    (msg.role == "user" || msg.role == "model")
            }
            .toMutableList()

        val normalizedPrompt = currentQuestion.trim()
        while (cleaned.isNotEmpty() && cleaned.last().role == "user") {
            if (cleaned.last().text.trim().equals(normalizedPrompt, ignoreCase = true) || cleaned.last().role == "user") {
                cleaned.removeAt(cleaned.lastIndex)
            }
        }

        val normalizedTurns = mutableListOf<Pair<String, String>>()
        val recentSlice = cleaned.takeLast(10)
        recentSlice.forEachIndexed { idx, msg ->
            val isRecent = idx >= (recentSlice.size - 4).coerceAtLeast(0)
            val perTurnCap = if (isRecent) 1_400 else 600
            val text = CitationFormatter.cleanProse(msg.text, allItemsById).take(perTurnCap)
            if (text.isBlank()) return@forEachIndexed

            if (normalizedTurns.isEmpty()) {
                if (msg.role == "user") {
                    normalizedTurns.add("user" to text)
                }
            } else if (normalizedTurns.last().first == msg.role) {
                val prev = normalizedTurns.removeAt(normalizedTurns.lastIndex)
                normalizedTurns.add(prev.first to "${prev.second}\n\n$text".take(perTurnCap))
            } else {
                normalizedTurns.add(msg.role to text)
            }
        }

        if (normalizedTurns.isNotEmpty() && normalizedTurns.last().first != "model") {
            normalizedTurns.removeAt(normalizedTurns.lastIndex)
        }

        val budgeted = ArrayDeque<Pair<String, String>>()
        var totalChars = 0
        var i = normalizedTurns.lastIndex
        while (i >= 1) {
            val modelTurn = normalizedTurns[i]
            val userTurn = normalizedTurns[i - 1]
            val pairChars = modelTurn.second.length + userTurn.second.length
            if (totalChars + pairChars > HISTORY_CHAR_BUDGET && budgeted.isNotEmpty()) break
            budgeted.addFirst(modelTurn)
            budgeted.addFirst(userTurn)
            totalChars += pairChars
            i -= 2
        }

        return budgeted.map { (role, text) ->
            content(role) { text(text) }
        }
    }

    fun stripStreamingTrailer(raw: String): String {
        if (raw.isEmpty()) return ""
        var cleaned = SOURCES_TRAILER_REGEX.replace(raw, "")
        cleaned = IDEA_TRAILER_REGEX.replace(cleaned, "")
        cleaned = PARTIAL_TRAILER_SUFFIX_REGEX.replace(cleaned, "")
        return cleaned.trimEnd()
    }

    fun parseFinalReply(
        rawText: String,
        refTable: List<MemoryItem>,
        allItemsById: Map<String, MemoryItem>,
        accessedItemIds: Set<String> = emptySet()
    ): WorldChatReply {
        val citedIds = linkedSetOf<String>()

        SOURCES_TRAILER_REGEX.findAll(rawText).forEach { match ->
            val rawNums = match.groupValues.getOrNull(1).orEmpty()
            Regex("""\d+""").findAll(rawNums).forEach { numMatch ->
                val refNum = numMatch.value.toIntOrNull()
                if (refNum != null) {
                    refTable.getOrNull(refNum - 1)?.id?.let { citedIds.add(it) }
                }
            }
        }

        var ideaTitle: String? = null
        var ideaBody: String? = null
        var ideaTags: List<String> = emptyList()
        IDEA_TRAILER_REGEX.find(rawText)?.let { match ->
            val parts = match.groupValues.getOrNull(1).orEmpty()
                .split("|")
                .map { it.trim() }
            if (parts.isNotEmpty() && parts[0].isNotBlank()) {
                ideaTitle = CitationFormatter.cleanProse(parts[0], allItemsById).take(140)
            }
            if (parts.size >= 2 && parts[1].isNotBlank()) {
                ideaBody = CitationFormatter.cleanProse(parts[1], allItemsById).take(1200)
            }
            if (parts.size >= 3 && parts[2].isNotBlank()) {
                ideaTags = parts[2]
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(5)
            }
        }

        val stripped = stripStreamingTrailer(rawText)
        val cleanReply = CitationFormatter.cleanProse(stripped, allItemsById)

        val lowerReply = cleanReply.lowercase()
        refTable.forEach { item ->
            if (citedIds.size < 6 && item.title.length >= 4 && lowerReply.contains(item.title.lowercase())) {
                citedIds.add(item.id)
            }
        }
        accessedItemIds.forEach { id ->
            if (citedIds.size < 6 && id in allItemsById) {
                citedIds.add(id)
            }
        }

        return WorldChatReply(
            reply = cleanReply.ifBlank { "Here is how your saved ideas connect to your question." },
            citedItemIds = citedIds.take(6),
            ideaTitle = ideaTitle?.takeIf { it.isNotBlank() },
            ideaBody = ideaBody?.takeIf { it.isNotBlank() },
            ideaTags = ideaTags
        )
    }
}
