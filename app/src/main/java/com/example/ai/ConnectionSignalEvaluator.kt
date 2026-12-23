package com.example.ai

import com.example.data.EnrichmentStatus
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import kotlin.math.abs

/**
 * Result of multi-signal corroboration analysis between two memories.
 */
data class PairCorroboration(
    val sharedEntities: Set<String>,
    val sharedConcepts: Set<String>,
    val sharedDistinctiveTokens: Set<String>
) {
    val hasStrongCorroboration: Boolean
        get() = sharedEntities.isNotEmpty() ||
            sharedConcepts.isNotEmpty() ||
            sharedDistinctiveTokens.size >= 2

    val signalStrengthBonus: Double
        get() = sharedEntities.size * 0.06 +
            sharedConcepts.size * 0.04 +
            (sharedDistinctiveTokens.size.coerceAtMost(4) * 0.015)
}

/**
 * Pure Kotlin centralized signal-quality gate shared across all connection-surfacing pipelines:
 * - Semantic neighborhoods (`CorpusNeighborhoodEngine`)
 * - Keep local bridge backfill (`LocalBridgeBackfillEngine`)
 * - Daily Dot cards (`DailyDotEngine`)
 * - Discover recurring themes & cross-cluster bridges (`CorpusInsightsStore`)
 * - Weekly Collision pool & LLM validation (`HybridMemoryRetriever`, `MemoryAiService`, `SingleItemEnrichmentOrchestrator`)
 *
 * Ensures surfaced connections are substantive, corroborated or statistically standout against
 * embedding anisotropy, non-duplicate, and backed by specific human-readable rationales.
 */
object ConnectionSignalEvaluator {

    private const val MIN_CORPUS_FOR_BASELINE_GUARD = 8
    private const val MIN_CORPUS_FOR_UBIQUITY_GUARD = 10
    private const val MAX_UBIQUITOUS_SHARE = 0.45
    private const val MAX_BASELINE_SAMPLE = 96

    /**
     * Generic meta/format concepts that describe *what kind of save* something is rather than
     * a real domain thread. Sharing `"notes"` or `"inspiration"` is never a meaningful connection.
     */
    private val GENERIC_STOP_CONCEPTS = setOf(
        "action", "advice", "app", "archive", "article", "articles", "blog", "bookmark",
        "bookmarks", "checklist", "content", "document", "essay", "general", "guide",
        "idea", "ideas", "image", "info", "information", "inspiration", "interesting",
        "item", "items", "keep", "link", "links", "list", "lists", "media", "memo",
        "memories", "memory", "misc", "miscellaneous", "note", "notes", "other",
        "overview", "page", "personal", "photo", "post", "quote", "quotes", "random",
        "reading", "reference", "references", "reflection", "reflections", "reminder",
        "reminders", "resource", "resources", "saved", "saves", "screenshot", "snippet",
        "stuff", "summary", "task", "tasks", "text", "thing", "things", "thought",
        "thoughts", "tip", "tips", "todo", "todos", "topic", "tutorial", "uncategorized",
        "untitled", "update", "useful", "video", "web", "website"
    )

    private val PLACEHOLDER_TITLES = setOf(
        "untitled", "saved memory", "captured memory", "new note", "quick note",
        "note", "memo", "voice memo", "screenshot", "photo", "image", "link",
        "groceries", "shopping list", "todo", "to-do", "to do", "reminders", "checklist"
    )

    private val GENERIC_BRIDGE_PHRASES = listOf(
        "relates to your project",
        "related to your project",
        "good inspiration for",
        "great inspiration for",
        "useful for your project",
        "connected semantically",
        "auto-linked from capture",
        "combine these two ideas for innovation",
        "both are interesting",
        "both discuss interesting",
        "similar theme in your archive",
        "shares similar themes",
        "shares similar concepts",
        "echo from another corner",
        "worth exploring together",
        "could inspire your project"
    )

    /**
     * Normalizes a concept tag for deduplication and matching, returning empty for
     * generic meta-tags or single-character noise.
     */
    fun normalizeSpecificConcept(raw: String): String {
        val cleaned = EntityIndexEngine.cleanSurfaceLabel(raw).lowercase()
        if (cleaned.length < 2) return ""
        if (cleaned in GENERIC_STOP_CONCEPTS) return ""
        return cleaned
    }

    fun isGenericConcept(raw: String): Boolean = normalizeSpecificConcept(raw).isEmpty()

    /**
     * Determines whether a memory has enough semantic substance to participate in surfaced
     * connections (neighborhoods, collisions, time-capsule echoes, project bridges, backfill).
     * Filters out failed enrichment stubs, untitled shells, and trivial errands/checklists.
     */
    fun isSubstantiveForConnections(item: MemoryItem): Boolean {
        val status = item.enrichmentStatusEnum()
        val titleTrim = item.title.trim()
        val titleLower = titleTrim.lowercase()
        val summaryTrim = item.aiSummary.trim()
        val whisperTrim = item.userWhisper?.trim().orEmpty()
        val rawTrim = item.rawText?.trim().orEmpty()

        val hasSpecificConcept = item.concepts.any { normalizeSpecificConcept(it).isNotEmpty() }
        val hasSpecificEntity = item.entities.any { EntityIndexEngine.normalizeKey(it).isNotEmpty() }
        val hasMeaningfulSummary = summaryTrim.length >= 32 &&
            !summaryTrim.startsWith("Saved in archive.", ignoreCase = true) &&
            !summaryTrim.startsWith("Saved to your MemoryFlow archive", ignoreCase = true)
        val hasMeaningfulWhisper = whisperTrim.length >= 12
        val hasMeaningfulNugget = item.nuggets.any { it.trim().length >= 16 }
        val hasSubstantiveRaw = rawTrim.length >= 60

        if (status == EnrichmentStatus.FAILED &&
            !hasMeaningfulWhisper &&
            !hasSubstantiveRaw &&
            !hasSpecificConcept &&
            !hasSpecificEntity
        ) {
            return false
        }

        if (titleLower in PLACEHOLDER_TITLES &&
            !hasMeaningfulSummary &&
            !hasSpecificConcept &&
            !hasSpecificEntity &&
            !hasMeaningfulWhisper &&
            !hasSubstantiveRaw
        ) {
            return false
        }

        if (hasMeaningfulSummary ||
            hasSpecificConcept ||
            hasSpecificEntity ||
            hasMeaningfulWhisper ||
            hasMeaningfulNugget ||
            hasSubstantiveRaw
        ) {
            return true
        }

        // Allow cleanly titled memories (e.g., categorized notes or concise fixtures) that have
        // at least 2 meaningful non-stopword title tokens and aren't trivial grocery/stub titles.
        val titleTokens = LocalMemoryRetriever.tokenize(titleTrim)
        return titleTrim.length >= 8 && titleTokens.size >= 2 && titleLower !in PLACEHOLDER_TITLES
    }

    /**
     * Returns true when two items are likely duplicates/near-duplicates rather than distinct
     * ideas worth linking as bridges or colliding.
     */
    fun isLikelyDuplicate(
        a: MemoryItem,
        b: MemoryItem,
        cosine: Float?
    ): Boolean {
        val urlA = a.rawUrl?.trim()?.lowercase()?.removeSuffix("/")
        val urlB = b.rawUrl?.trim()?.lowercase()?.removeSuffix("/")
        if (!urlA.isNullOrBlank() && urlA == urlB) return true

        val titleA = a.title.trim().lowercase()
        val titleB = b.title.trim().lowercase()
        if (cosine != null && cosine >= 0.93f) return true
        if (titleA.isNotEmpty() && titleA == titleB && (cosine == null || cosine >= 0.80f)) return true

        if (cosine != null && cosine >= 0.84f) {
            val tokA = LocalMemoryRetriever.tokenize(a.title)
            val tokB = LocalMemoryRetriever.tokenize(b.title)
            if (tokA.isNotEmpty() && tokB.isNotEmpty()) {
                val inter = tokA.intersect(tokB).size.toDouble()
                val union = (tokA.size + tokB.size - inter).coerceAtLeast(1.0)
                if (inter / union >= 0.72) return true
            }
        }
        return false
    }

    /**
     * Computes corpus-level ubiquitous keys (entities/concepts appearing in >45% of a >=10-item
     * archive) so broad catch-all tags never create noisy hub connections across every item.
     */
    fun computeUbiquitousKeys(archive: List<MemoryItem>): Pair<Set<String>, Set<String>> {
        if (archive.size < MIN_CORPUS_FOR_UBIQUITY_GUARD) return emptySet<String>() to emptySet()
        val maxAllowed = (archive.size * MAX_UBIQUITOUS_SHARE).toInt().coerceAtLeast(5)
        val entityDocCounts = HashMap<String, Int>()
        val conceptDocCounts = HashMap<String, Int>()

        for (item in archive) {
            val seenE = HashSet<String>()
            for (raw in item.entities) {
                val k = EntityIndexEngine.normalizeKey(raw)
                if (k.isNotEmpty() && seenE.add(k)) {
                    entityDocCounts[k] = (entityDocCounts[k] ?: 0) + 1
                }
            }
            val seenC = HashSet<String>()
            for (raw in item.concepts) {
                val k = normalizeSpecificConcept(raw)
                if (k.isNotEmpty() && seenC.add(k)) {
                    conceptDocCounts[k] = (conceptDocCounts[k] ?: 0) + 1
                }
            }
        }

        val ubiquitousEntities = entityDocCounts.filterValues { it > maxAllowed }.keys
        val ubiquitousConcepts = conceptDocCounts.filterValues { it > maxAllowed }.keys
        return ubiquitousEntities to ubiquitousConcepts
    }

    /**
     * Computes the local median cosine similarity of [sourceVec] against a bounded sample of
     * other vectors in the corpus. Defeats embedding-space anisotropy/hubness where generic
     * text sits artificially close to everything.
     * Returns `null` for small corpora (`< 8` embedded items).
     */
    fun computeLocalBaselineCosine(
        sourceId: String,
        sourceVec: FloatArray,
        itemVectors: Map<String, FloatArray>
    ): Float? {
        if (itemVectors.size < MIN_CORPUS_FOR_BASELINE_GUARD || sourceVec.isEmpty()) return null
        val sims = ArrayList<Float>(minOf(itemVectors.size, MAX_BASELINE_SAMPLE))
        val step = (itemVectors.size / MAX_BASELINE_SAMPLE).coerceAtLeast(1)
        var index = 0
        for ((id, vec) in itemVectors) {
            if (id == sourceId) continue
            if (index++ % step != 0) continue
            if (vec.size != sourceVec.size) continue
            sims.add(HybridMemoryRetriever.dotProduct(sourceVec, vec))
            if (sims.size >= MAX_BASELINE_SAMPLE) break
        }
        if (sims.size < MIN_CORPUS_FOR_BASELINE_GUARD - 1) return null
        sims.sort()
        return sims[sims.size / 2]
    }

    /**
     * Checks whether [cosine] meaningfully exceeds the source item's local corpus baseline.
     * When [baselineMedian] is null (small corpus), returns true.
     */
    fun exceedsLocalBaseline(
        cosine: Float,
        baselineMedian: Float?,
        requiredMargin: Float
    ): Boolean {
        if (baselineMedian == null) return true
        return cosine >= baselineMedian + requiredMargin
    }

    /**
     * Computes multi-signal corroboration (shared specific entities, specific concepts, and
     * distinctive stemmed content tokens) between two memories.
     */
    fun computePairCorroboration(
        a: MemoryItem,
        b: MemoryItem,
        ubiquitousEntities: Set<String> = emptySet(),
        ubiquitousConcepts: Set<String> = emptySet()
    ): PairCorroboration {
        val entitiesA = a.entities.mapNotNull { EntityIndexEngine.normalizeKey(it).ifEmpty { null } }
            .filter { it !in ubiquitousEntities }
            .toSet()
        val entitiesB = b.entities.mapNotNull { EntityIndexEngine.normalizeKey(it).ifEmpty { null } }
            .filter { it !in ubiquitousEntities }
            .toSet()

        val conceptsA = a.concepts.mapNotNull { normalizeSpecificConcept(it).ifEmpty { null } }
            .filter { it !in ubiquitousConcepts }
            .toSet()
        val conceptsB = b.concepts.mapNotNull { normalizeSpecificConcept(it).ifEmpty { null } }
            .filter { it !in ubiquitousConcepts }
            .toSet()

        val tokensA = distinctiveContentTokens(a)
        val tokensB = distinctiveContentTokens(b)

        return PairCorroboration(
            sharedEntities = entitiesA.intersect(entitiesB),
            sharedConcepts = conceptsA.intersect(conceptsB),
            sharedDistinctiveTokens = tokensA.intersect(tokensB)
        )
    }

    /**
     * Extracts distinctive non-stopword tokens from a memory's high-signal fields
     * (title, Why Whisper, summary, nuggets) for lexical corroboration & crisp rationales.
     */
    fun distinctiveContentTokens(item: MemoryItem): Set<String> {
        val raw = buildString {
            append(item.title)
            if (!item.userWhisper.isNullOrBlank()) {
                append(' ')
                append(item.userWhisper)
            }
            if (item.aiSummary.isNotBlank()) {
                append(' ')
                append(item.aiSummary.take(260))
            }
            if (item.nuggets.isNotEmpty()) {
                append(' ')
                append(item.nuggets.take(2).joinToString(" "))
            }
        }
        return LocalMemoryRetriever.tokenize(raw)
            .filter { it.length >= 4 && it !in GENERIC_STOP_CONCEPTS }
            .toSet()
    }

    /**
     * Returns true when a stored bridge rationale matches known generic boilerplate filler.
     */
    fun isGenericFillerRationale(reason: String): Boolean {
        val lower = reason.trim().lowercase()
        if (lower.isEmpty()) return false
        return GENERIC_BRIDGE_PHRASES.any { phrase -> phrase in lower }
    }

    /**
     * Validates that an LLM-authored bridge rationale or synthesis is concrete and specific
     * rather than generic boilerplate filler.
     */
    fun isHighSignalRationale(reason: String, minLength: Int = 20): Boolean {
        val cleaned = reason.trim()
        if (cleaned.length < minLength) return false
        val wordCount = cleaned.split(Regex("""\s+""")).count { it.length >= 2 }
        if (wordCount < 4) return false
        if (isGenericFillerRationale(cleaned)) return false
        return true
    }

    /**
     * Validates an LLM-proposed capture bridge against signal strength, rationale specificity,
     * near-duplicate rejection, and optional geometric/corroboration grounding.
     */
    fun isHighSignalLlmBridge(
        source: MemoryItem?,
        target: MemoryItem,
        reason: String,
        llmStrength: Double?,
        sourceVector: FloatArray? = null,
        targetVector: FloatArray? = null,
        minStrength: Double = 0.72
    ): Boolean {
        if (!isHighSignalRationale(reason)) return false
        if (!isSubstantiveForConnections(target)) return false
        if (llmStrength != null && llmStrength < minStrength) return false

        val cos = if (sourceVector != null && targetVector != null &&
            sourceVector.isNotEmpty() && sourceVector.size == targetVector.size
        ) {
            HybridMemoryRetriever.dotProduct(sourceVector, targetVector)
        } else null

        if (source != null && isLikelyDuplicate(source, target, cos)) return false

        // When both embeddings exist and cosine is very low (< 0.30), require either
        // concrete lexical/entity/concept corroboration or very high LLM conviction (>= 0.88).
        if (cos != null && cos < 0.30f) {
            val corroborated = source != null && computePairCorroboration(source, target).hasStrongCorroboration
            val highConviction = (llmStrength ?: 0.0) >= 0.88
            if (!corroborated && !highConviction) return false
        }
        return true
    }

    /**
     * Calibrates Gemini's self-reported project match confidence against real geometric and
     * lexical alignment between the capture and the Project Lens (title, vision, brain dump,
     * notes, and pinned item centroid). Prevents tenuous captures from auto-linking to projects.
     */
    fun calibrateProjectConfidence(
        llmConfidence: Double,
        captureText: String,
        captureVector: FloatArray?,
        project: ProjectLens,
        itemVectors: Map<String, FloatArray>
    ): Double {
        val clampedLlm = llmConfidence.coerceIn(0.0, 1.0)
        val projectText = HybridMemoryRetriever.buildProjectQueryText(project)
        val projectTokens = LocalMemoryRetriever.tokenize(projectText)
            .filter { it.length >= 3 && it !in GENERIC_STOP_CONCEPTS }
            .toSet()
        val captureTokens = LocalMemoryRetriever.tokenize(captureText)
            .filter { it.length >= 3 && it !in GENERIC_STOP_CONCEPTS }
            .toSet()

        val sharedTokens = if (projectTokens.isNotEmpty() && captureTokens.isNotEmpty()) {
            projectTokens.intersect(captureTokens).size
        } else 0
        val lexicalSignal = (sharedTokens / 3.0).coerceIn(0.0, 1.0)

        val linkedVecs = (project.pinnedItemIds + project.matchedItemIds)
            .distinct()
            .mapNotNull { itemVectors[it] }
            .filter { it.isNotEmpty() }

        val vectorSignal: Double? = if (captureVector != null && captureVector.isNotEmpty() && linkedVecs.isNotEmpty()) {
            val dim = captureVector.size
            val sum = FloatArray(dim)
            var count = 0
            for (v in linkedVecs) {
                if (v.size == dim) {
                    for (i in 0 until dim) sum[i] += v[i]
                    count++
                }
            }
            if (count > 0) {
                val centroid = HybridMemoryRetriever.l2Normalize(sum)
                val cos = HybridMemoryRetriever.dotProduct(
                    HybridMemoryRetriever.l2Normalize(captureVector),
                    centroid
                ).toDouble()
                ((cos - 0.22) / 0.48).coerceIn(0.0, 1.0)
            } else null
        } else null

        val evidence = when {
            vectorSignal != null -> maxOf(vectorSignal, lexicalSignal * 0.85)
            projectTokens.isNotEmpty() -> lexicalSignal
            else -> return clampedLlm * 0.85
        }

        // Blend LLM judgment (60%) with grounded evidence (40%), and cap when evidence is near zero.
        val blended = (0.60 * clampedLlm + 0.40 * evidence).coerceIn(0.0, 1.0)
        return if (evidence < 0.15) {
            minOf(blended, 0.58)
        } else {
            blended
        }
    }

    /**
     * Checks whether a cosine similarity value is within a valid high-signal range and not NaN.
     */
    fun isFiniteCosine(cos: Float): Boolean = !cos.isNaN() && !cos.isInfinite() && abs(cos) <= 1.001f
}
