package com.example.ai

import androidx.compose.runtime.Immutable
import com.example.data.MemoryItem
import com.example.data.SmartCategory
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs

enum class NeighborTier {
    POSSIBLE_DUPLICATE,
    CLOSELY_RELATED,
    CROSS_DOMAIN_ECHO
}

@Immutable
data class SemanticNeighbor(
    val item: MemoryItem,
    val tier: NeighborTier,
    val cosineSimilarity: Float?,
    val rationale: String,
    val isLexicalFallback: Boolean = false
)

@Immutable
data class ItemNeighborhood(
    val sourceItemId: String = "",
    val duplicates: List<SemanticNeighbor> = emptyList(),
    val related: List<SemanticNeighbor> = emptyList(),
    val echoes: List<SemanticNeighbor> = emptyList(),
    val isDegradedLexical: Boolean = false
) {
    val isEmpty: Boolean
        get() = duplicates.isEmpty() && related.isEmpty() && echoes.isEmpty()

    val allNeighbors: List<SemanticNeighbor>
        get() = duplicates + related + echoes
}

@Immutable
data class EntityChipUiModel(
    val key: String,
    val displayName: String,
    val count: Int,
    val isBridgeEntity: Boolean,
    val clusterCount: Int = 0
)

@Immutable
data class ItemDetailInsightsUiState(
    val neighborhood: ItemNeighborhood = ItemNeighborhood(),
    val entityChips: List<EntityChipUiModel> = emptyList(),
    val isIndexing: Boolean = false
)

/**
 * Pure Kotlin sub-5ms on-device semantic neighborhood engine.
 * Partitions neighbors into Possible Duplicates, Closely Related, and Cross-Domain Echoes
 * with deterministic human-readable rationales (zero LLM calls).
 */
object CorpusNeighborhoodEngine {

    const val DUPLICATE_MIN_COSINE = 0.82f
    const val RELATED_MIN_COSINE = 0.56f
    const val UNCAT_RELATED_MIN_COSINE = 0.46f
    const val ECHO_MIN_COSINE = 0.32f
    const val ECHO_MAX_COSINE = 0.56f

    private const val DAY_MS = 86_400_000.0

    fun computeForItem(
        source: MemoryItem,
        archive: List<MemoryItem>,
        itemVectors: Map<String, FloatArray>,
        excludedIds: Set<String> = emptySet(),
        categoriesById: Map<String, SmartCategory> = emptyMap(),
        maxDuplicates: Int = 2,
        maxRelated: Int = 4,
        maxEchoes: Int = 3
    ): ItemNeighborhood {
        if (archive.size < 2) return ItemNeighborhood(sourceItemId = source.id)

        val sourceVec = itemVectors[source.id]
        if (sourceVec == null || sourceVec.isEmpty()) {
            return computeLexicalFallback(
                source = source,
                archive = archive,
                excludedIds = excludedIds,
                categoriesById = categoriesById,
                maxRelated = maxRelated
            )
        }

        val sourceEntities = source.entities.mapNotNull { EntityIndexEngine.normalizeKey(it).ifEmpty { null } }.toSet()
        val sourceConcepts = source.concepts.map { it.trim().lowercase() }.filter { it.length >= 2 }.toSet()
        val sourceTimeMs = source.createdAt?.toDate()?.time ?: 0L
        val sourceCatId = source.categoryId?.trim()?.takeIf { it.isNotEmpty() }

        val duplicates = mutableListOf<Pair<SemanticNeighbor, Double>>()
        val related = mutableListOf<Pair<SemanticNeighbor, Double>>()
        val echoes = mutableListOf<Pair<SemanticNeighbor, Double>>()

        for (cand in archive) {
            if (cand.id == source.id || cand.id in excludedIds) continue
            val candVec = itemVectors[cand.id] ?: continue
            val cos = HybridMemoryRetriever.dotProduct(sourceVec, candVec)
            if (cos < ECHO_MIN_COSINE) continue

            val candEntities = cand.entities.mapNotNull { EntityIndexEngine.normalizeKey(it).ifEmpty { null } }.toSet()
            val candConcepts = cand.concepts.map { it.trim().lowercase() }.filter { it.length >= 2 }.toSet()
            val sharedEntityKeys = sourceEntities.intersect(candEntities)
            val sharedConcepts = sourceConcepts.intersect(candConcepts)
            val candTimeMs = cand.createdAt?.toDate()?.time ?: 0L
            val daysApart = if (sourceTimeMs > 0L && candTimeMs > 0L) {
                abs(sourceTimeMs - candTimeMs) / DAY_MS
            } else 0.0
            val candCatId = cand.categoryId?.trim()?.takeIf { it.isNotEmpty() }
            val isCrossCluster = sourceCatId != null && candCatId != null && sourceCatId != candCatId
            val isCrossFormatEraEcho = source.captureTypeEnum() != cand.captureTypeEnum() &&
                daysApart >= 30.0 &&
                sharedConcepts.isEmpty()

            when {
                cos >= DUPLICATE_MIN_COSINE -> {
                    val rationale = buildRationale(
                        tier = NeighborTier.POSSIBLE_DUPLICATE,
                        source = source,
                        cand = cand,
                        sharedEntityKeys = sharedEntityKeys,
                        sharedConcepts = sharedConcepts,
                        daysApart = daysApart,
                        categoriesById = categoriesById
                    )
                    duplicates.add(
                        SemanticNeighbor(
                            item = cand,
                            tier = NeighborTier.POSSIBLE_DUPLICATE,
                            cosineSimilarity = cos,
                            rationale = rationale
                        ) to cos.toDouble()
                    )
                }

                cos >= RELATED_MIN_COSINE -> {
                    val rationale = buildRationale(
                        tier = NeighborTier.CLOSELY_RELATED,
                        source = source,
                        cand = cand,
                        sharedEntityKeys = sharedEntityKeys,
                        sharedConcepts = sharedConcepts,
                        daysApart = daysApart,
                        categoriesById = categoriesById
                    )
                    related.add(
                        SemanticNeighbor(
                            item = cand,
                            tier = NeighborTier.CLOSELY_RELATED,
                            cosineSimilarity = cos,
                            rationale = rationale
                        ) to (cos.toDouble() + sharedEntityKeys.size * 0.04)
                    )
                }

                cos in ECHO_MIN_COSINE..ECHO_MAX_COSINE && (isCrossCluster || isCrossFormatEraEcho) -> {
                    // Require slightly higher floor when uncategorized so random noise stays out
                    if (!isCrossCluster && cos < 0.38f) continue
                    val eraLift = (daysApart / 90.0).coerceAtMost(0.08)
                    val zeroOverlapLift = if (sharedConcepts.isEmpty()) 0.06 else 0.0
                    val rankScore = cos.toDouble() + eraLift + zeroOverlapLift
                    val rationale = buildRationale(
                        tier = NeighborTier.CROSS_DOMAIN_ECHO,
                        source = source,
                        cand = cand,
                        sharedEntityKeys = sharedEntityKeys,
                        sharedConcepts = sharedConcepts,
                        daysApart = daysApart,
                        categoriesById = categoriesById
                    )
                    echoes.add(
                        SemanticNeighbor(
                            item = cand,
                            tier = NeighborTier.CROSS_DOMAIN_ECHO,
                            cosineSimilarity = cos,
                            rationale = rationale
                        ) to rankScore
                    )
                }

                (sourceCatId == null || candCatId == null) && cos >= UNCAT_RELATED_MIN_COSINE -> {
                    val rationale = buildRationale(
                        tier = NeighborTier.CLOSELY_RELATED,
                        source = source,
                        cand = cand,
                        sharedEntityKeys = sharedEntityKeys,
                        sharedConcepts = sharedConcepts,
                        daysApart = daysApart,
                        categoriesById = categoriesById
                    )
                    related.add(
                        SemanticNeighbor(
                            item = cand,
                            tier = NeighborTier.CLOSELY_RELATED,
                            cosineSimilarity = cos,
                            rationale = rationale
                        ) to cos.toDouble()
                    )
                }
            }
        }

        return ItemNeighborhood(
            sourceItemId = source.id,
            duplicates = duplicates.sortedByDescending { it.second }.take(maxDuplicates).map { it.first },
            related = related.sortedByDescending { it.second }.take(maxRelated).map { it.first },
            echoes = echoes.sortedByDescending { it.second }.take(maxEchoes).map { it.first },
            isDegradedLexical = false
        )
    }

    private fun computeLexicalFallback(
        source: MemoryItem,
        archive: List<MemoryItem>,
        excludedIds: Set<String>,
        categoriesById: Map<String, SmartCategory>,
        maxRelated: Int
    ): ItemNeighborhood {
        val sourceEntities = source.entities.mapNotNull { EntityIndexEngine.normalizeKey(it).ifEmpty { null } }.toSet()
        val sourceConcepts = source.concepts.map { it.trim().lowercase() }.filter { it.length >= 2 }.toSet()
        val sourceTokens = LocalMemoryRetriever.tokenize("${source.title} ${source.userWhisper.orEmpty()}").toSet()
        val sourceTimeMs = source.createdAt?.toDate()?.time ?: 0L

        val scored = mutableListOf<Pair<SemanticNeighbor, Double>>()
        for (cand in archive) {
            if (cand.id == source.id || cand.id in excludedIds) continue
            val candEntities = cand.entities.mapNotNull { EntityIndexEngine.normalizeKey(it).ifEmpty { null } }.toSet()
            val candConcepts = cand.concepts.map { it.trim().lowercase() }.filter { it.length >= 2 }.toSet()
            val sharedEntities = sourceEntities.intersect(candEntities)
            val sharedConcepts = sourceConcepts.intersect(candConcepts)
            val candTokens = LocalMemoryRetriever.tokenize("${cand.title} ${cand.userWhisper.orEmpty()}").toSet()
            val sharedTokens = sourceTokens.intersect(candTokens)

            val score = sharedEntities.size * 2.2 + sharedConcepts.size * 1.4 + sharedTokens.size * 0.45
            if (score < 1.35) continue

            val candTimeMs = cand.createdAt?.toDate()?.time ?: 0L
            val daysApart = if (sourceTimeMs > 0L && candTimeMs > 0L) abs(sourceTimeMs - candTimeMs) / DAY_MS else 0.0
            val rationale = buildRationale(
                tier = NeighborTier.CLOSELY_RELATED,
                source = source,
                cand = cand,
                sharedEntityKeys = sharedEntities,
                sharedConcepts = sharedConcepts,
                daysApart = daysApart,
                categoriesById = categoriesById
            )
            scored.add(
                SemanticNeighbor(
                    item = cand,
                    tier = NeighborTier.CLOSELY_RELATED,
                    cosineSimilarity = null,
                    rationale = rationale,
                    isLexicalFallback = true
                ) to score
            )
        }

        return ItemNeighborhood(
            sourceItemId = source.id,
            related = scored.sortedByDescending { it.second }.take(maxRelated).map { it.first },
            isDegradedLexical = true
        )
    }

    internal fun buildRationale(
        tier: NeighborTier,
        source: MemoryItem,
        cand: MemoryItem,
        sharedEntityKeys: Set<String>,
        sharedConcepts: Set<String>,
        daysApart: Double,
        categoriesById: Map<String, SmartCategory>
    ): String {
        val candCluster = cand.categoryId?.let { categoriesById[it]?.name }
            ?: cand.categoryName?.trim()?.takeIf { it.isNotEmpty() }
        val monthLabel = cand.createdAt?.toDate()?.let { date ->
            SimpleDateFormat("MMM yyyy", Locale.US).format(date)
        }

        if (tier == NeighborTier.POSSIBLE_DUPLICATE) {
            return when {
                daysApart >= 30.0 && monthLabel != null -> "Very similar save • $monthLabel"
                !cand.sourceDomain.isNullOrBlank() && cand.sourceDomain == source.sourceDomain ->
                    "Very similar save from ${cand.sourceDomain}"
                else -> "Very similar save in your archive"
            }
        }

        if (sharedEntityKeys.isNotEmpty()) {
            val firstKey = sharedEntityKeys.first()
            val pretty = cand.entities.firstOrNull { EntityIndexEngine.normalizeKey(it) == firstKey }
                ?.let { EntityIndexEngine.cleanSurfaceLabel(it) }
                ?: firstKey
            return if (tier == NeighborTier.CROSS_DOMAIN_ECHO && candCluster != null) {
                "Mentions $pretty • in $candCluster"
            } else {
                "Also mentions $pretty"
            }
        }

        if (tier == NeighborTier.CROSS_DOMAIN_ECHO) {
            return when {
                candCluster != null && monthLabel != null -> "Echo from $candCluster • $monthLabel"
                candCluster != null -> "Echo from $candCluster"
                monthLabel != null -> "Cross-format echo • $monthLabel"
                else -> "Echo from another corner of your archive"
            }
        }

        if (sharedConcepts.isNotEmpty()) {
            val pretty = cand.concepts
                .filter { it.trim().lowercase() in sharedConcepts }
                .take(2)
                .joinToString(", ")
            if (pretty.isNotBlank()) return "Shares $pretty"
        }

        return when {
            candCluster != null && monthLabel != null -> "$candCluster • $monthLabel"
            monthLabel != null -> "Similar theme • $monthLabel"
            else -> "Similar theme in your archive"
        }
    }
}
