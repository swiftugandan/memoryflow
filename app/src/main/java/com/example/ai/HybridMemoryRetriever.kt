package com.example.ai

import com.example.data.MemoryCollision
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure Kotlin Tier 2 hybrid semantic retrieval engine combining:
 * 1. Dense on-device vector cosine similarity (pre-L2-normalized FloatArrays)
 * 2. Sparse BM25/TF-IDF + English stemming via [LocalMemoryRetriever]
 * 3. Weighted Reciprocal Rank Fusion (RRF) with sticky conversational anchors
 * 4. Goldilocks semantic band pairing (0.36–0.62 cosine) for Weekly Collisions
 * 5. Global Archive World Map + concept/timeline browsers for AgentX tools
 */
object HybridMemoryRetriever {

    private const val RRF_K = 40.0
    private const val WEIGHT_VECTOR = 1.35
    private const val WEIGHT_LEXICAL = 1.00
    private const val DEFAULT_MIN_COSINE_FOR_SEMANTIC_ONLY = 0.24f
    private const val GOLDILOCKS_MIN_COSINE = 0.36f
    private const val GOLDILOCKS_MAX_COSINE = 0.62f
    private const val GOLDILOCKS_TARGET_COSINE = 0.48f

    /**
     * Builds the canonical text document fed into the on-device neural embedder.
     * Prioritizes user intent (title + Why Whisper + concepts) while including up to 2,400 chars of raw text.
     */
    fun buildEmbeddingDocument(item: MemoryItem): String = buildString {
        if (item.title.isNotBlank()) appendLine(item.title.trim())
        if (!item.categoryName.isNullOrBlank()) appendLine("Cluster: ${item.categoryName.trim()}")
        item.intentEnum()?.let { appendLine("Intent: ${it.label}") }
        if (!item.userWhisper.isNullOrBlank()) appendLine("Why saved: ${item.userWhisper.trim()}")
        if (item.concepts.isNotEmpty()) appendLine("Concepts: ${item.concepts.joinToString(", ")}")
        if (item.entities.isNotEmpty()) appendLine("Entities: ${item.entities.joinToString(", ")}")
        if (!item.aestheticOrTone.isNullOrBlank()) appendLine("Tone: ${item.aestheticOrTone.trim()}")
        if (item.aiSummary.isNotBlank()) appendLine(item.aiSummary.trim())
        if (item.nuggets.isNotEmpty()) appendLine(item.nuggets.joinToString(". "))
        if (!item.rawText.isNullOrBlank()) {
            val rawExcerpt = item.rawText.trim().take(2_400)
            if (!item.aiSummary.contains(rawExcerpt.take(60), ignoreCase = true)) {
                appendLine(rawExcerpt)
            }
        }
    }.trim().take(2_800)

    /**
     * Deterministic SHA-256 content hash used to detect when a memory needs re-embedding.
     */
    fun contentHashFor(item: MemoryItem): String {
        val doc = buildEmbeddingDocument(item)
        val digest = MessageDigest.getInstance("SHA-256").digest(doc.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun l2Normalize(vector: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vector) {
            sumSq += (v * v).toDouble()
        }
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-8f) return vector.copyOf()
        return FloatArray(vector.size) { i -> vector[i] / norm }
    }

    /**
     * Cosine similarity for L2-normalized vectors (fast allocation-free dot product).
     */
    fun dotProduct(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var sum = 0f
        for (i in a.indices) {
            sum += a[i] * b[i]
        }
        return sum.coerceIn(-1f, 1f)
    }

    /**
     * Full-corpus Hybrid RRF search combining dense semantic vectors with BM25 lexical matching.
     * Gracefully degrades to pure BM25 lexical ranking when `queryVector == null` or `itemVectors.isEmpty()`.
     */
    fun hybridSearch(
        query: String,
        archive: List<MemoryItem>,
        queryVector: FloatArray?,
        itemVectors: Map<String, FloatArray>,
        minCosineForSemanticOnly: Float = DEFAULT_MIN_COSINE_FOR_SEMANTIC_ONLY,
        maxResults: Int = 100,
        ftsRankedIds: List<String> = emptyList()
    ): List<HybridSearchHit> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return archive.take(maxResults).map { item ->
                HybridSearchHit(
                    item = item,
                    rrfScore = 0.0,
                    cosineSimilarity = null,
                    lexicalMatched = true,
                    isSemanticOnly = false
                )
            }
        }

        val lexicalRanked = LocalMemoryRetriever.rankSearch(trimmed, archive)
        val lexicalRankById = HashMap<String, Int>(lexicalRanked.size)
        lexicalRanked.forEachIndexed { idx, item -> lexicalRankById[item.id] = idx + 1 }

        val byId = archive.associateBy { it.id }
        val ftsRankById = HashMap<String, Int>(ftsRankedIds.size)
        var ftsRankCounter = 1
        for (ftsId in ftsRankedIds) {
            if (ftsId in byId && ftsId !in ftsRankById) {
                ftsRankById[ftsId] = ftsRankCounter++
            }
        }

        if (queryVector == null || queryVector.isEmpty() || itemVectors.isEmpty()) {
            val candidateIds = linkedSetOf<String>()
            lexicalRanked.forEach { candidateIds.add(it.id) }
            ftsRankById.keys.forEach { candidateIds.add(it) }
            return candidateIds.mapNotNull { id ->
                val item = byId[id] ?: return@mapNotNull null
                val lexRank = lexicalRankById[id]
                val ftsRank = ftsRankById[id]
                var rrf = 0.0
                if (lexRank != null) {
                    rrf += WEIGHT_LEXICAL / (RRF_K + lexRank)
                }
                if (ftsRank != null) {
                    rrf += (WEIGHT_LEXICAL * 0.85) / (RRF_K + ftsRank)
                }
                if (item.title.contains(trimmed, ignoreCase = true)) rrf += 0.015
                HybridSearchHit(
                    item = item,
                    rrfScore = rrf,
                    cosineSimilarity = null,
                    lexicalMatched = true,
                    isSemanticOnly = false
                )
            }.sortedByDescending { it.rrfScore }.take(maxResults)
        }

        // Dense cosine scan across all indexed corpus items
        val vectorScored = ArrayList<Pair<MemoryItem, Float>>(archive.size)
        val cosineById = HashMap<String, Float>(archive.size)
        for (item in archive) {
            val vec = itemVectors[item.id] ?: continue
            val cos = dotProduct(queryVector, vec)
            cosineById[item.id] = cos
            if (cos >= minCosineForSemanticOnly || item.id in lexicalRankById || item.id in ftsRankById) {
                vectorScored.add(item to cos)
            }
        }
        vectorScored.sortByDescending { it.second }

        val vectorRankById = HashMap<String, Int>(vectorScored.size)
        vectorScored.forEachIndexed { idx, (item, _) -> vectorRankById[item.id] = idx + 1 }

        val candidateIds = linkedSetOf<String>()
        lexicalRanked.forEach { candidateIds.add(it.id) }
        ftsRankById.keys.forEach { candidateIds.add(it) }
        vectorScored.take(maxResults.coerceAtLeast(40)).forEach { (item, cos) ->
            if (cos >= minCosineForSemanticOnly) {
                candidateIds.add(item.id)
            }
        }

        val hits = candidateIds.mapNotNull { id ->
            val item = byId[id] ?: return@mapNotNull null
            val lexRank = lexicalRankById[id]
            val ftsRank = ftsRankById[id]
            val vecRank = vectorRankById[id]
            val cos = cosineById[id]

            var rrf = 0.0
            if (vecRank != null && (cos ?: 0f) >= minCosineForSemanticOnly) {
                rrf += WEIGHT_VECTOR / (RRF_K + vecRank)
                // Extra lift for very strong semantic hits
                if ((cos ?: 0f) >= 0.50f) rrf += 0.008
            }
            if (lexRank != null) {
                rrf += WEIGHT_LEXICAL / (RRF_K + lexRank)
            }
            if (ftsRank != null) {
                rrf += (WEIGHT_LEXICAL * 0.85) / (RRF_K + ftsRank)
            }
            val lexicalMatched = lexRank != null || ftsRank != null
            if (lexicalMatched && item.title.contains(trimmed, ignoreCase = true)) {
                rrf += 0.015
            }

            val isSemanticOnly = !lexicalMatched && (cos ?: 0f) >= minCosineForSemanticOnly
            HybridSearchHit(
                item = item,
                rrfScore = rrf,
                cosineSimilarity = cos,
                lexicalMatched = lexicalMatched,
                isSemanticOnly = isSemanticOnly
            )
        }.sortedByDescending { it.rrfScore }

        return hits.take(maxResults)
    }

    /**
     * Thread-aware hybrid retrieval for Talk to Your World:
     * preserves up to 5 sticky cited anchors, fills ~75% with Hybrid RRF semantic+lexical hits,
     * and reserves remaining slots for cross-era serendipity anchors.
     */
    fun selectForChat(
        queryText: String,
        archive: List<MemoryItem>,
        queryVector: FloatArray?,
        itemVectors: Map<String, FloatArray>,
        anchoredItemIds: List<String> = emptyList(),
        maxResults: Int = 36
    ): List<MemoryItem> {
        if (archive.isEmpty()) return emptyList()
        if (archive.size <= maxResults) return archive

        if (queryVector == null || itemVectors.isEmpty()) {
            return LocalMemoryRetriever.selectForChat(
                queryText = queryText,
                archive = archive,
                anchoredItemIds = anchoredItemIds,
                maxResults = maxResults
            )
        }

        val byId = archive.associateBy { it.id }
        val merged = linkedMapOf<String, MemoryItem>()

        // 1. Sticky thread anchors
        anchoredItemIds.distinct().take(5).mapNotNull { byId[it] }.forEach { item ->
            merged[item.id] = item
        }

        // 2. Hybrid RRF top matches
        val remaining = (maxResults - merged.size).coerceAtLeast(1)
        val rrfSlots = (remaining * 4 / 5).coerceAtLeast(1)
        val hits = hybridSearch(
            query = queryText,
            archive = archive.filter { it.id !in merged },
            queryVector = queryVector,
            itemVectors = itemVectors,
            minCosineForSemanticOnly = 0.18f,
            maxResults = rrfSlots + 4
        )
        hits.take(rrfSlots).forEach { hit ->
            if (merged.size < maxResults) merged[hit.item.id] = hit.item
        }

        // 3. Cross-era diversity top-off
        val diversitySlots = maxResults - merged.size
        if (diversitySlots > 0) {
            val leftover = archive.filter { it.id !in merged }
            LocalMemoryRetriever.selectForCollision(leftover, maxResults = diversitySlots).forEach { item ->
                if (merged.size < maxResults) merged[item.id] = item
            }
        }
        return merged.values.toList()
    }

    /**
     * Full-corpus hybrid retrieval for Project Lenses:
     * pins up to 6 user-pinned items, then fills remaining slots with Hybrid RRF matches.
     */
    fun selectForProject(
        project: ProjectLens,
        archive: List<MemoryItem>,
        queryVector: FloatArray?,
        itemVectors: Map<String, FloatArray>,
        maxResults: Int = 26
    ): List<MemoryItem> {
        val pinnedSet = project.pinnedItemIds.toSet()
        val eligibleArchive = archive.filter {
            it.id in pinnedSet || ConnectionSignalEvaluator.isSubstantiveForConnections(it)
        }.ifEmpty { archive }

        if (eligibleArchive.isEmpty()) return emptyList()
        if (eligibleArchive.size <= maxResults) return eligibleArchive

        val query = buildProjectQueryText(project)
        val byId = eligibleArchive.associateBy { it.id }
        val merged = linkedMapOf<String, MemoryItem>()
        project.pinnedItemIds.take(6).mapNotNull { byId[it] }.forEach { merged[it.id] = it }

        if (queryVector == null || itemVectors.isEmpty()) {
            val remaining = eligibleArchive.filter { it.id !in merged }
            LocalMemoryRetriever.rankSearch(query, remaining)
                .take((maxResults - merged.size).coerceAtLeast(0))
                .forEach { item -> merged[item.id] = item }
            return merged.values.toList()
        }

        val needed = (maxResults - merged.size).coerceAtLeast(1)
        val hits = hybridSearch(
            query = query,
            archive = eligibleArchive.filter { it.id !in merged },
            queryVector = queryVector,
            itemVectors = itemVectors,
            minCosineForSemanticOnly = 0.28f,
            maxResults = needed
        )
        hits.forEach { hit ->
            if (merged.size < maxResults) merged[hit.item.id] = hit.item
        }
        if (merged.size < maxResults) {
            val remaining = eligibleArchive.filter { it.id !in merged }
            LocalMemoryRetriever.rankSearch(query, remaining)
                .take(maxResults - merged.size)
                .forEach { item ->
                    if (merged.size < maxResults) merged[item.id] = item
                }
        }
        return merged.values.toList()
    }

    fun buildProjectQueryText(project: ProjectLens): String = buildString {
        appendLine(project.title)
        if (project.subtitle.isNotBlank()) appendLine(project.subtitle)
        if (project.brainDump.isNotBlank()) appendLine(project.brainDump.take(1_500))
        project.notes.takeLast(12).forEach { appendLine(it) }
    }.trim()

    /**
     * Counts how many times each memory has already appeared in existing collisions
     * (both active and dismissed) so Discover avoids repeating a single dominant hub memory.
     */
    fun buildItemUsageCounts(collisions: List<MemoryCollision>): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        collisions.forEach { c ->
            if (c.itemAId.isNotBlank()) counts[c.itemAId] = (counts[c.itemAId] ?: 0) + 1
            if (c.itemBId.isNotBlank()) counts[c.itemBId] = (counts[c.itemBId] ?: 0) + 1
        }
        return counts
    }

    /**
     * Discovers high-serendipity cross-era, cross-category, cross-concept pairs in the Goldilocks
     * similarity band (`0.36–0.62` cosine):
     * - Strongly penalizes memories already featured in prior collisions (`itemUsageCounts`)
     * - Rewards cross-Smart-Category contrast and penalizes same-category pairs
     * - Enforces **vertex-disjoint** suggested pairs so no single hub memory dominates multiple hints
     * - Applies controlled serendipity jitter and shuffles the final pool to break LLM positional bias
     */
    fun selectCollisionPool(
        archive: List<MemoryItem>,
        itemVectors: Map<String, FloatArray>,
        existingPairKeys: Set<String> = emptySet(),
        itemUsageCounts: Map<String, Int> = emptyMap(),
        maxPoolSize: Int = 20,
        random: Random = Random.Default
    ): CollisionSelection {
        if (archive.size < 2) return CollisionSelection(archive, emptyList())

        val substantiveArchive = archive.filter { ConnectionSignalEvaluator.isSubstantiveForConnections(it) }
            .ifEmpty { archive }
        val effectiveArchive = if (substantiveArchive.size >= 2) substantiveArchive else archive

        val embeddedItems = effectiveArchive.filter { it.id in itemVectors }
        if (embeddedItems.size < 2) {
            return CollisionSelection(
                pool = LocalMemoryRetriever.selectForCollision(
                    archive = effectiveArchive,
                    maxResults = maxPoolSize,
                    itemUsageCounts = itemUsageCounts,
                    random = random
                ),
                goldilocksPairs = emptyList()
            )
        }

        // Cap pairwise scan pool to 140 rich, fresh-first items so O(N^2) stays under 15ms
        val scanSample = if (embeddedItems.size <= 140) {
            embeddedItems
        } else {
            LocalMemoryRetriever.selectForCollision(
                archive = embeddedItems,
                maxResults = 140,
                itemUsageCounts = itemUsageCounts,
                random = random
            )
        }

        val scoredPairs = mutableListOf<Pair<SemanticCollisionPair, Double>>()
        for (i in 0 until scanSample.size) {
            val a = scanSample[i]
            val vecA = itemVectors[a.id] ?: continue
            val conceptsA = a.concepts.mapNotNull { ConnectionSignalEvaluator.normalizeSpecificConcept(it).ifEmpty { null } }.toSet()
            val timeA = a.createdAt?.toDate()?.time ?: 0L
            val usageA = itemUsageCounts[a.id] ?: 0

            for (j in i + 1 until scanSample.size) {
                val b = scanSample[j]
                val pairKey = if (a.id < b.id) "${a.id}:${b.id}" else "${b.id}:${a.id}"
                if (pairKey in existingPairKeys) continue

                val vecB = itemVectors[b.id] ?: continue
                val cos = dotProduct(vecA, vecB)
                if (!ConnectionSignalEvaluator.isFiniteCosine(cos)) continue
                if (cos < GOLDILOCKS_MIN_COSINE || cos > GOLDILOCKS_MAX_COSINE) continue
                if (ConnectionSignalEvaluator.isLikelyDuplicate(a, b, cos)) continue

                val conceptsB = b.concepts.mapNotNull { ConnectionSignalEvaluator.normalizeSpecificConcept(it).ifEmpty { null } }.toSet()
                val sharedConcepts = conceptsA.intersect(conceptsB).size
                val timeB = b.createdAt?.toDate()?.time ?: 0L
                val daysApart = abs(timeA - timeB) / 86_400_000.0
                val usageB = itemUsageCounts[b.id] ?: 0

                // Prefer pairs near the sweet spot (0.48), distinct surface tags, distinct Smart Categories,
                // distinct eras, and strictly deprioritize memories already featured in prior collisions.
                val closenessToSweetSpot = 1.0 - (abs(cos - GOLDILOCKS_TARGET_COSINE) / 0.16)
                val conceptContrastBonus = if (sharedConcepts == 0) 0.55 else -0.25 * sharedConcepts
                val categoryContrastBonus = when {
                    !a.categoryId.isNullOrBlank() && !b.categoryId.isNullOrBlank() && a.categoryId != b.categoryId -> 0.45
                    !a.categoryId.isNullOrBlank() && a.categoryId == b.categoryId -> -0.45
                    else -> 0.0
                }
                val eraBonus = (daysApart / 60.0).coerceAtMost(0.45)
                val richnessBonus = (if (!a.userWhisper.isNullOrBlank()) 0.15 else 0.0) +
                    (if (!b.userWhisper.isNullOrBlank()) 0.15 else 0.0) +
                    (if (a.nuggets.isNotEmpty()) 0.08 else 0.0) +
                    (if (b.nuggets.isNotEmpty()) 0.08 else 0.0)
                val repeatPenalty = -1.6 * (usageA + usageB)
                val serendipityJitter = random.nextDouble(0.0, 0.24)

                val rankScore = closenessToSweetSpot +
                    conceptContrastBonus +
                    categoryContrastBonus +
                    eraBonus +
                    richnessBonus +
                    repeatPenalty +
                    serendipityJitter
                scoredPairs.add(SemanticCollisionPair(a, b, cos) to rankScore)
            }
        }

        // Select up to 5 strictly VERTEX-DISJOINT pairs so no single hub memory appears in multiple hints
        val topPairs = mutableListOf<SemanticCollisionPair>()
        val usedInTopPairs = mutableSetOf<String>()
        for ((pair, _) in scoredPairs.sortedByDescending { it.second }) {
            if (topPairs.size >= 5) break
            if (pair.itemA.id in usedInTopPairs || pair.itemB.id in usedInTopPairs) continue
            topPairs.add(pair)
            usedInTopPairs.add(pair.itemA.id)
            usedInTopPairs.add(pair.itemB.id)
        }

        val pool = linkedMapOf<String, MemoryItem>()
        topPairs.forEach { pair ->
            if (pool.size < maxPoolSize) pool[pair.itemA.id] = pair.itemA
            if (pool.size < maxPoolSize) pool[pair.itemB.id] = pair.itemB
        }
        if (pool.size < maxPoolSize) {
            val leftover = effectiveArchive.filter { it.id !in pool }
            LocalMemoryRetriever.selectForCollision(
                archive = leftover,
                maxResults = maxPoolSize - pool.size,
                itemUsageCounts = itemUsageCounts,
                random = random
            ).forEach { item ->
                if (pool.size < maxPoolSize) pool[item.id] = item
            }
        }

        // Shuffle the pool before assigning [Ref 1..N] so LLM positional bias never locks onto Ref 1
        return CollisionSelection(
            pool = pool.values.toList().shuffled(random),
            goldilocksPairs = topPairs
        )
    }

    /**
     * Compact global "Archive World Map" (~1,100 chars) injected into Talk to Your World so Gemini
     * sees the entire corpus's themes, entities, and timeline span before calling any tool.
     */
    fun buildArchiveWorldMap(archive: List<MemoryItem>): String {
        if (archive.isEmpty()) return "(Archive is currently empty)"

        val conceptCounts = mutableMapOf<String, Int>()
        val conceptDisplay = mutableMapOf<String, String>()
        val typeCounts = mutableMapOf<String, Int>()
        val clusterCounts = mutableMapOf<String, Int>()
        val intentCounts = mutableMapOf<String, Int>()
        val yearCounts = sortedMapOf<Int, Int>()

        var oldestMs = Long.MAX_VALUE
        var newestMs = Long.MIN_VALUE
        val cal = Calendar.getInstance()

        archive.forEach { item ->
            typeCounts[item.type] = (typeCounts[item.type] ?: 0) + 1
            item.categoryName?.trim()?.takeIf { it.isNotEmpty() }?.let { cluster ->
                clusterCounts[cluster] = (clusterCounts[cluster] ?: 0) + 1
            }
            item.intentEnum()?.let { intent ->
                intentCounts[intent.label] = (intentCounts[intent.label] ?: 0) + 1
            }
            item.concepts.forEach { raw ->
                val clean = raw.trim()
                val key = clean.lowercase()
                if (key.length >= 2) {
                    conceptCounts[key] = (conceptCounts[key] ?: 0) + 1
                    conceptDisplay.putIfAbsent(key, clean)
                }
            }
            val ms = item.createdAt?.toDate()?.time
            if (ms != null && ms > 0L) {
                if (ms < oldestMs) oldestMs = ms
                if (ms > newestMs) newestMs = ms
                cal.timeInMillis = ms
                val year = cal.get(Calendar.YEAR)
                yearCounts[year] = (yearCounts[year] ?: 0) + 1
            }
        }

        val topConcepts = conceptCounts.entries
            .sortedByDescending { it.value }
            .take(26)
            .joinToString(", ") { "${conceptDisplay[it.key] ?: it.key} (${it.value})" }

        val topEntities = EntityIndexEngine.buildCatalog(archive)
            .take(18)
            .joinToString(", ") { summary ->
                if (summary.isBridgeEntity) {
                    "${summary.displayName} (${summary.count} · ${summary.clusterIds.size} clusters)"
                } else {
                    "${summary.displayName} (${summary.count})"
                }
            }

        val clusterBreakdown = clusterCounts.entries
            .sortedByDescending { it.value }
            .take(10)
            .joinToString(", ") { "${it.key} (${it.value})" }

        val intentBreakdown = intentCounts.entries
            .sortedByDescending { it.value }
            .joinToString(", ") { "${it.key}: ${it.value}" }

        val fmt = SimpleDateFormat("MMM yyyy", Locale.US)
        val spanText = if (oldestMs < Long.MAX_VALUE && newestMs > Long.MIN_VALUE) {
            "${fmt.format(java.util.Date(oldestMs))} – ${fmt.format(java.util.Date(newestMs))}"
        } else {
            "recent"
        }

        val yearBreakdown = yearCounts.entries.joinToString(", ") { "${it.key}: ${it.value}" }
        val typeBreakdown = typeCounts.entries
            .sortedByDescending { it.value }
            .joinToString(", ") { "${it.key}: ${it.value}" }

        return buildString {
            appendLine("Total memories: ${archive.size} | Date span: $spanText")
            if (yearBreakdown.isNotBlank()) appendLine("By year: $yearBreakdown")
            if (clusterBreakdown.isNotBlank()) appendLine("Smart clusters: $clusterBreakdown")
            if (intentBreakdown.isNotBlank()) appendLine("Intents: $intentBreakdown")
            if (typeBreakdown.isNotBlank()) appendLine("Formats: $typeBreakdown")
            if (topConcepts.isNotBlank()) appendLine("Top themes: $topConcepts")
            if (topEntities.isNotBlank()) appendLine("Recurring entities: $topEntities")
        }.trim().take(1_650)
    }

    fun extractTopThemes(archive: List<MemoryItem>, limit: Int = 8): List<String> {
        val counts = mutableMapOf<String, Int>()
        val display = mutableMapOf<String, String>()
        archive.forEach { item ->
            item.concepts.forEach { c ->
                val trimmed = c.trim()
                val key = trimmed.lowercase()
                if (key.length >= 2) {
                    counts[key] = (counts[key] ?: 0) + 1
                    display.putIfAbsent(key, trimmed)
                }
            }
        }
        return counts.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { display[it.key] ?: it.key }
    }

    /**
     * Concept browser for AgentX `browse_concept` tool:
     * prioritizes exact/stemmed concept tag matches, then fills with semantic vector matches.
     */
    fun browseByConcept(
        concept: String,
        archive: List<MemoryItem>,
        queryVector: FloatArray?,
        itemVectors: Map<String, FloatArray>,
        limit: Int = 8
    ): List<MemoryItem> {
        val target = concept.trim().lowercase()
        if (target.isEmpty()) return emptyList()
        val stemmedTarget = LocalMemoryRetriever.stem(target)

        val directMatches = archive.filter { item ->
            item.concepts.any { c ->
                val cl = c.lowercase()
                cl == target || cl.contains(target) || target.contains(cl) || LocalMemoryRetriever.stem(cl) == stemmedTarget
            }
        }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }

        if (directMatches.size >= limit) return directMatches.take(limit)

        val directIds = directMatches.map { it.id }.toSet()
        val semanticTopOff = hybridSearch(
            query = concept,
            archive = archive.filter { it.id !in directIds },
            queryVector = queryVector,
            itemVectors = itemVectors,
            minCosineForSemanticOnly = 0.22f,
            maxResults = limit - directMatches.size
        ).map { it.item }

        return (directMatches + semanticTopOff).take(limit)
    }

    /**
     * Timeline browser for AgentX `browse_timeline` tool:
     * supports queries like "2024", "oldest", "earliest", "newest", "recent", "last month", or "Mar 2025".
     */
    fun browseByTimeline(
        eraQuery: String,
        archive: List<MemoryItem>,
        limit: Int = 8
    ): List<MemoryItem> {
        if (archive.isEmpty()) return emptyList()
        val q = eraQuery.trim().lowercase()
        val now = System.currentTimeMillis()
        val monthFmt = SimpleDateFormat("MMM yyyy", Locale.US)
        val fullMonthFmt = SimpleDateFormat("MMMM yyyy", Locale.US)

        return when {
            "oldest" in q || "earliest" in q || "first" in q -> {
                archive.sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }.take(limit)
            }
            "newest" in q || "latest" in q || "recent" in q || "this week" in q -> {
                archive.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }.take(limit)
            }
            "last month" in q || "past month" in q -> {
                val cutoff = now - 35L * 86_400_000L
                archive.filter { (it.createdAt?.toDate()?.time ?: 0L) >= cutoff }
                    .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                    .take(limit)
            }
            "last year" in q || "past year" in q -> {
                val cutoff = now - 365L * 86_400_000L
                archive.filter { (it.createdAt?.toDate()?.time ?: 0L) >= cutoff }
                    .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                    .take(limit)
            }
            else -> {
                val yearMatch = Regex("""\b(19|20)\d{2}\b""").find(q)?.value?.toIntOrNull()
                val matched = archive.filter { item ->
                    val date = item.createdAt?.toDate() ?: return@filter false
                    val cal = Calendar.getInstance().apply { time = date }
                    val mShort = monthFmt.format(date).lowercase()
                    val mFull = fullMonthFmt.format(date).lowercase()
                    when {
                        mShort.contains(q) || mFull.contains(q) -> true
                        yearMatch != null -> cal.get(Calendar.YEAR) == yearMatch
                        else -> false
                    }
                }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                if (matched.isNotEmpty()) matched.take(limit) else archive.take(limit)
            }
        }
    }

    /**
     * Smart Category browser for Talk to Your World `browse_category` tool:
     * matches emergent Smart Clusters by exact/substring name or ID, then tops off semantically.
     */
    fun browseByCategory(
        categoryQuery: String,
        archive: List<MemoryItem>,
        smartCategories: List<SmartCategory> = emptyList(),
        queryVector: FloatArray? = null,
        itemVectors: Map<String, FloatArray> = emptyMap(),
        limit: Int = 8
    ): List<MemoryItem> {
        val q = categoryQuery.trim().lowercase()
        if (q.isEmpty() || archive.isEmpty()) return emptyList()

        val matchedCategoryIds = smartCategories
            .filter { cat ->
                cat.id.equals(q, ignoreCase = true) ||
                    cat.name.lowercase().contains(q) ||
                    q.contains(cat.name.lowercase()) ||
                    cat.keywords.any { it.lowercase().contains(q) }
            }
            .map { it.id }
            .toSet()

        val directMatches = archive.filter { item ->
            val catIdMatch = !item.categoryId.isNullOrBlank() && item.categoryId in matchedCategoryIds
            val catName = item.categoryName?.trim()?.lowercase().orEmpty()
            val catNameMatch = catName.isNotEmpty() && (catName == q || catName.contains(q) || q.contains(catName))
            catIdMatch || catNameMatch
        }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }

        if (directMatches.size >= limit) return directMatches.take(limit)

        val directIds = directMatches.map { it.id }.toSet()
        val semanticTopOff = hybridSearch(
            query = categoryQuery,
            archive = archive.filter { it.id !in directIds },
            queryVector = queryVector,
            itemVectors = itemVectors,
            minCosineForSemanticOnly = 0.24f,
            maxResults = limit - directMatches.size
        ).map { it.item }

        return (directMatches + semanticTopOff).take(limit)
    }

    /**
     * Memory Intent browser for Talk to Your World `browse_intent` tool:
     * resolves intent keys or friendly synonyms (e.g. "tasks" -> ACTION, "journal" -> REFLECTION).
     */
    fun browseByIntent(
        intentQuery: String,
        archive: List<MemoryItem>,
        limit: Int = 8
    ): List<MemoryItem> {
        val q = intentQuery.trim().lowercase()
        if (q.isEmpty() || archive.isEmpty()) return emptyList()

        val targetIntent = resolveIntentQuery(q) ?: return emptyList()
        return archive
            .filter { it.intentEnum() == targetIntent }
            .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
            .take(limit)
    }

    internal fun resolveIntentQuery(rawQuery: String): MemoryIntent? {
        val q = rawQuery.trim().lowercase()
        MemoryIntent.fromValue(q)?.let { return it }
        MemoryIntent.entries.firstOrNull { it.label.lowercase() == q || it.label.lowercase().contains(q) }?.let {
            return it
        }
        return when {
            "task" in q || "todo" in q || "to-do" in q || "action" in q || "checklist" in q -> MemoryIntent.ACTION
            "inspir" in q || "aesthetic" in q || "mood" in q || "visual" in q || "vibe" in q -> MemoryIntent.INSPIRATION
            "refer" in q || "article" in q || "guide" in q || "fact" in q || "doc" in q -> MemoryIntent.REFERENCE
            "idea" in q || "concept" in q || "brainstorm" in q || "pitch" in q -> MemoryIntent.IDEA
            "reflect" in q || "journal" in q || "thought" in q || "personal" in q -> MemoryIntent.REFLECTION
            else -> null
        }
    }
}
