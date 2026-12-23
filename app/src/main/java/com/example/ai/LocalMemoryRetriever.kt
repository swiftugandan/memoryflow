package com.example.ai

import com.example.data.MemoryItem
import com.example.data.ProjectLens
import kotlin.math.ln
import kotlin.random.Random

/**
 * Zero-cost on-device candidate retriever combining weighted BM25/TF-IDF lexical scoring,
 * lightweight English stemming, sticky thread anchors, query-focused raw-text snippets,
 * and cross-era diversity so Gemini receives the highest-signal memories even across large archives.
 */
object LocalMemoryRetriever {

    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "your", "about",
        "what", "when", "where", "which", "would", "could", "should", "into", "their",
        "there", "these", "those", "been", "were", "will", "just", "like", "more",
        "some", "than", "then", "them", "they", "here", "how", "why", "can", "are",
        "was", "not", "but", "all", "any", "our", "out", "use", "using", "make", "saved",
        "tell", "give", "show", "find", "look", "want", "need", "help", "thing", "things"
    )

    /**
     * Thread-aware retrieval for Talk to Your World:
     * preserves up to 5 recently cited memories from the current thread as sticky anchors so
     * follow-up questions never lose context, then fills remaining slots with highest-relevance
     * matches and cross-era serendipity anchors.
     */
    fun selectForChat(
        queryText: String,
        archive: List<MemoryItem>,
        anchoredItemIds: List<String> = emptyList(),
        maxResults: Int = 36
    ): List<MemoryItem> {
        if (archive.isEmpty()) return emptyList()
        if (archive.size <= maxResults) return archive

        val byId = archive.associateBy { it.id }
        val merged = linkedMapOf<String, MemoryItem>()

        // 1. Keep up to 5 recently cited items from this thread as sticky conversational anchors
        anchoredItemIds.distinct().take(5).mapNotNull { byId[it] }.forEach { item ->
            merged[item.id] = item
        }

        // 2. Fill remaining slots with query-ranked + diverse items excluding already-anchored ones
        val remaining = (maxResults - merged.size).coerceAtLeast(1)
        val retrieved = selectForQuery(
            queryText = queryText,
            archive = archive,
            maxResults = remaining,
            excludeIds = merged.keys
        )
        retrieved.forEach { item ->
            if (merged.size < maxResults) {
                merged[item.id] = item
            }
        }
        return merged.values.toList()
    }

    fun selectForQuery(
        queryText: String,
        archive: List<MemoryItem>,
        maxResults: Int = 26,
        excludeIds: Set<String> = emptySet()
    ): List<MemoryItem> {
        val pool = archive.filter { it.id !in excludeIds }
        if (pool.size <= maxResults) return pool

        val queryTokens = tokenize(queryText)
        if (queryTokens.isEmpty()) {
            return selectDiverseSample(pool, maxResults)
        }

        // Document frequency across archive for IDF weighting
        val docFreq = mutableMapOf<String, Int>()
        val itemTokensByField = pool.map { item ->
            val fields = ItemTokenFields(
                title = tokenize(item.title),
                whisper = tokenize(item.userWhisper.orEmpty()),
                concepts = item.concepts.flatMap(::tokenize).toSet(),
                entities = item.entities.flatMap(::tokenize).toSet(),
                nuggets = item.nuggets.flatMap(::tokenize).toSet(),
                summary = tokenize(item.aiSummary),
                tone = tokenize(item.aestheticOrTone.orEmpty()),
                raw = tokenize(item.rawText.orEmpty().take(1800))
            )
            val allUnique = buildSet {
                addAll(fields.title)
                addAll(fields.whisper)
                addAll(fields.concepts)
                addAll(fields.entities)
                addAll(fields.nuggets)
                addAll(fields.summary)
                addAll(fields.tone)
                addAll(fields.raw)
            }
            allUnique.forEach { tok -> docFreq[tok] = (docFreq[tok] ?: 0) + 1 }
            item to fields
        }

        val totalDocs = pool.size.toDouble()
        val scored = itemTokensByField.map { (item, fields) ->
            var score = 0.0
            for (qTok in queryTokens) {
                val df = docFreq[qTok] ?: 0
                val idf = if (df > 0) ln(1.0 + (totalDocs - df + 0.5) / (df + 0.5)) else 1.0
                if (matchesTokenSet(qTok, fields.whisper)) score += 3.6 * idf
                if (matchesTokenSet(qTok, fields.title)) score += 3.2 * idf
                if (matchesTokenSet(qTok, fields.concepts)) score += 3.0 * idf
                if (matchesTokenSet(qTok, fields.entities)) score += 2.6 * idf
                if (matchesTokenSet(qTok, fields.nuggets)) score += 2.2 * idf
                if (matchesTokenSet(qTok, fields.tone)) score += 1.6 * idf
                if (matchesTokenSet(qTok, fields.summary)) score += 1.5 * idf
                if (matchesTokenSet(qTok, fields.raw)) score += 0.8 * idf
            }
            // Slight quality bonus for items with a user Why Whisper or extracted nuggets
            if (!item.userWhisper.isNullOrBlank()) score += 0.35
            if (item.nuggets.isNotEmpty()) score += 0.20
            if (item.bookmarked) score += 0.25
            item to score
        }.sortedByDescending { it.second }

        val topRelevantCount = (maxResults * 4 / 5).coerceAtLeast(1)
        val selected = linkedMapOf<String, MemoryItem>()

        // 1. Highest-relevance semantic/lexical matches across ALL eras
        scored.take(topRelevantCount).forEach { (item, _) ->
            selected[item.id] = item
        }

        // 2. Fill remaining slots with diverse/serendipitous anchors from different eras & concepts
        val remainingNeeded = maxResults - selected.size
        if (remainingNeeded > 0) {
            val remainingPool = pool.filter { it.id !in selected }
            selectDiverseSample(remainingPool, remainingNeeded).forEach { item ->
                selected[item.id] = item
            }
        }

        return selected.values.toList()
    }

    fun selectForProject(
        project: ProjectLens,
        archive: List<MemoryItem>,
        maxResults: Int = 28
    ): List<MemoryItem> {
        val query = buildString {
            appendLine(project.title)
            appendLine(project.subtitle)
            appendLine(project.brainDump)
            project.notes.takeLast(12).forEach { appendLine(it) }
        }
        val retrieved = selectForQuery(query, archive, maxResults)
        // Always include already-pinned items so synthesis stays aware of the user's explicit anchors
        val byId = archive.associateBy { it.id }
        val merged = linkedMapOf<String, MemoryItem>()
        project.pinnedItemIds.take(6).mapNotNull { byId[it] }.forEach { merged[it.id] = it }
        retrieved.forEach { if (merged.size < maxResults) merged[it.id] = it }
        return merged.values.toList()
    }

    /**
     * Selects a cross-era, cross-category, cross-concept pool specifically designed to maximize
     * serendipitous contrast for Weekly Collisions while penalizing already-featured memories.
     */
    fun selectForCollision(
        archive: List<MemoryItem>,
        maxResults: Int = 24,
        itemUsageCounts: Map<String, Int> = emptyMap(),
        random: Random? = null
    ): List<MemoryItem> {
        if (archive.size <= maxResults) {
            return if (random != null) archive.shuffled(random) else archive
        }
        val sampled = selectDiverseSample(
            pool = archive,
            count = maxResults,
            itemUsageCounts = itemUsageCounts,
            random = random
        )
        return if (random != null) sampled.shuffled(random) else sampled
    }

    /**
     * Multi-term weighted search across titles, Why Whispers, concepts, entities, nuggets,
     * aesthetic tone, AI summaries, and archived text. Supports exact substring matches,
     * multi-word queries, and stemmed/prefix variants (e.g., "habits" matches "habit").
     */
    fun rankSearch(
        query: String,
        items: List<MemoryItem>
    ): List<MemoryItem> {
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) return items

        val queryTokens = trimmed
            .split(NON_WORD_REGEX)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .flatMap { rawTok ->
                val stemmed = stem(rawTok)
                if (stemmed != rawTok && stemmed.length >= 3) listOf(rawTok, stemmed) else listOf(rawTok)
            }
            .distinct()

        return items.mapNotNull { item ->
            val titleL = item.title.lowercase()
            val whisperL = item.userWhisper.orEmpty().lowercase()
            val summaryL = item.aiSummary.lowercase()
            val toneL = item.aestheticOrTone.orEmpty().lowercase()
            val conceptsL = item.concepts.joinToString(" ").lowercase()
            val entitiesL = item.entities.joinToString(" ").lowercase()
            val nuggetsL = item.nuggets.joinToString(" ").lowercase()
            val rawL = item.rawText.orEmpty().take(4000).lowercase()

            var score = 0.0
            // Exact phrase boost
            if (titleL.contains(trimmed)) score += 12.0
            if (whisperL.contains(trimmed)) score += 11.0
            if (conceptsL.contains(trimmed)) score += 10.0
            if (entitiesL.contains(trimmed)) score += 8.0
            if (nuggetsL.contains(trimmed)) score += 7.0
            if (toneL.contains(trimmed)) score += 6.0
            if (summaryL.contains(trimmed)) score += 5.0
            if (rawL.contains(trimmed)) score += 3.0

            // Multi-word token matching
            var matchedTokenCount = 0
            for (tok in queryTokens) {
                var tokScore = 0.0
                if (whisperL.contains(tok)) tokScore += 4.0
                if (titleL.contains(tok)) tokScore += 3.5
                if (conceptsL.contains(tok)) tokScore += 3.2
                if (entitiesL.contains(tok)) tokScore += 2.6
                if (nuggetsL.contains(tok)) tokScore += 2.2
                if (toneL.contains(tok)) tokScore += 1.8
                if (summaryL.contains(tok)) tokScore += 1.6
                if (rawL.contains(tok)) tokScore += 0.9
                if (tokScore > 0.0) {
                    matchedTokenCount++
                    score += tokScore
                }
            }

            // Bonus when ALL query words are represented across the memory
            if (queryTokens.size > 1 && matchedTokenCount == queryTokens.size) {
                score += 6.0
            }

            if (score > 0.0) item to score else null
        }.sortedByDescending { it.second }.map { it.first }
    }

    /**
     * Extracts the most query-relevant excerpt from a long rawText (e.g., imported Keep note
     * or scraped article) so chat context isn't blind past the first 200 characters.
     */
    fun extractRelevantSnippet(
        rawText: String?,
        queryText: String,
        maxChars: Int = 220
    ): String? {
        val cleaned = rawText?.trim().orEmpty()
        if (cleaned.length <= 40) return null

        val queryTokens = tokenize(queryText)
        if (queryTokens.isEmpty()) return cleaned.take(maxChars)

        val segments = cleaned
            .split(Regex("""\n{2,}|(?<=[.!?])\s+"""))
            .map { it.trim() }
            .filter { it.length >= 20 }

        if (segments.isEmpty()) return cleaned.take(maxChars)

        val bestSegment = segments.maxByOrNull { seg ->
            val segTokens = tokenize(seg)
            queryTokens.count { q -> matchesTokenSet(q, segTokens) }
        } ?: return cleaned.take(maxChars)

        val bestMatches = queryTokens.count { q -> matchesTokenSet(q, tokenize(bestSegment)) }
        if (bestMatches == 0) return null
        return bestSegment.take(maxChars)
    }

    private fun selectDiverseSample(
        pool: List<MemoryItem>,
        count: Int,
        itemUsageCounts: Map<String, Int> = emptyMap(),
        random: Random? = null
    ): List<MemoryItem> {
        if (pool.size <= count) return pool

        // Sort chronologically (oldest -> newest) so we sample evenly across every era
        val chronological = pool.sortedBy { it.createdAt?.toDate()?.time ?: 0L }
        val chosen = linkedMapOf<String, MemoryItem>()
        val seenPrimaryConcepts = mutableSetOf<String>()
        val seenCategoryIds = mutableSetOf<String>()

        // Stride across eras while strongly preferring fresh (unused) items, distinct clusters, and distinct concepts
        val step = (chronological.size.toDouble() / count.toDouble()).coerceAtLeast(1.0)
        var cursor = 0.0
        while (chosen.size < count && cursor < chronological.size) {
            val windowStart = cursor.toInt().coerceIn(0, chronological.lastIndex)
            val windowEnd = (cursor + step).toInt().coerceIn(windowStart + 1, chronological.size)
            val window = chronological.subList(windowStart, windowEnd)

            val best = window.maxByOrNull { item ->
                val usage = itemUsageCounts[item.id] ?: 0
                val freshness = -3.0 * usage
                val conceptKey = item.concepts.firstOrNull()?.lowercase().orEmpty()
                val conceptNovelty = if (conceptKey.isNotEmpty() && conceptKey !in seenPrimaryConcepts) 1.8 else 0.0
                val categoryKey = item.categoryId?.takeIf { it.isNotBlank() }
                val categoryNovelty = if (categoryKey != null && categoryKey !in seenCategoryIds) 1.5 else 0.0
                val richness = (if (!item.userWhisper.isNullOrBlank()) 0.9 else 0.0) +
                    (if (item.nuggets.isNotEmpty()) 0.6 else 0.0) +
                    (if (item.aiSummary.length > 40) 0.4 else 0.0)
                val jitter = random?.nextDouble(0.0, 1.0) ?: 0.0
                freshness + conceptNovelty + categoryNovelty + richness + jitter
            }
            if (best != null && best.id !in chosen) {
                chosen[best.id] = best
                best.concepts.firstOrNull()?.lowercase()?.let(seenPrimaryConcepts::add)
                best.categoryId?.takeIf { it.isNotBlank() }?.let(seenCategoryIds::add)
            }
            cursor += step
        }

        // Top off if any slots left, preferring least-used items first
        if (chosen.size < count) {
            val remainingOrdered = chronological.sortedBy { itemUsageCounts[it.id] ?: 0 }
            for (item in remainingOrdered) {
                if (chosen.size >= count) break
                if (item.id !in chosen) chosen[item.id] = item
            }
        }
        return chosen.values.toList()
    }

    private fun matchesTokenSet(queryTok: String, fieldTokens: Set<String>): Boolean {
        if (queryTok in fieldTokens) return true
        if (queryTok.length < 4) return false
        return fieldTokens.any { ft ->
            ft.length >= 4 && (ft.startsWith(queryTok) || queryTok.startsWith(ft))
        }
    }

    internal fun stem(word: String): String {
        val w = word.lowercase()
        if (w.length < 5) return w
        return when {
            w.endsWith("ies") && w.length >= 6 -> w.dropLast(3) + "y"
            w.endsWith("ing") && w.length >= 6 -> {
                val base = w.dropLast(3)
                if (base.length >= 3 && base.last() == base[base.length - 2]) base.dropLast(1) else base
            }
            w.endsWith("ed") && w.length >= 5 -> {
                val base = w.dropLast(2)
                if (base.length >= 3 && base.last() == base[base.length - 2]) base.dropLast(1) else base
            }
            w.endsWith("es") && w.length >= 5 && (w.endsWith("ses") || w.endsWith("ches") || w.endsWith("shes") || w.endsWith("xes")) -> w.dropLast(2)
            w.endsWith("s") && !w.endsWith("ss") && w.length >= 5 -> w.dropLast(1)
            else -> w
        }
    }

    internal fun tokenize(text: String): Set<String> {
        if (text.isBlank()) return emptySet()
        return text.lowercase()
            .split(NON_WORD_REGEX)
            .asSequence()
            .map { it.trim() }
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .map(::stem)
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()
    }

    private data class ItemTokenFields(
        val title: Set<String>,
        val whisper: Set<String>,
        val concepts: Set<String>,
        val entities: Set<String>,
        val nuggets: Set<String>,
        val summary: Set<String>,
        val tone: Set<String>,
        val raw: Set<String>
    )

    private val NON_WORD_REGEX = Regex("""[^a-z0-9]+""")
}
