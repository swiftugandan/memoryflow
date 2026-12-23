package com.example.ai

import androidx.compose.runtime.Immutable
import com.example.data.MemoryItem
import com.example.data.SmartCategory
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln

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
 * Partitions high-signal neighbors into Possible Duplicates, Closely Related, and Cross-Domain
 * Echoes using adaptive anisotropy baselines, multi-signal corroboration, substance filtering,
 * and concrete human-readable rationales (zero LLM calls).
 */
object CorpusNeighborhoodEngine {

    const val DUPLICATE_MIN_COSINE = 0.84f
    const val RELATED_MIN_COSINE = 0.60f
    const val CORROBORATED_RELATED_MIN_COSINE = 0.54f
    const val UNCAT_RELATED_MIN_COSINE = 0.50f
    const val UNCAT_UNCORROBORATED_MIN_COSINE = 0.56f
    const val ECHO_MIN_COSINE = 0.40f
    const val ECHO_UNCAT_MIN_COSINE = 0.44f
    const val ECHO_UNCORROBORATED_MIN_COSINE = 0.48f
    const val ECHO_MAX_COSINE = 0.60f

    private const val RELATED_BASELINE_MARGIN = 0.16f
    private const val ECHO_BASELINE_MARGIN = 0.12f
    private const val DAY_MS = 86_400_000.0

    fun computeForItem(
        source: MemoryItem,
        archive: List<MemoryItem>,
        itemVectors: Map<String, FloatArray>,
        excludedIds: Set<String> = emptySet(),
        categoriesById: Map<String, SmartCategory> = emptyMap(),
        maxDuplicates: Int = 2,
        maxRelated: Int = 3,
        maxEchoes: Int = 2
    ): ItemNeighborhood {
        if (archive.size < 2 || !ConnectionSignalEvaluator.isSubstantiveForConnections(source)) {
            return ItemNeighborhood(sourceItemId = source.id)
        }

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

        val (ubiquitousEntities, ubiquitousConcepts) = ConnectionSignalEvaluator.computeUbiquitousKeys(archive)
        val baselineMedian = ConnectionSignalEvaluator.computeLocalBaselineCosine(
            sourceId = source.id,
            sourceVec = sourceVec,
            itemVectors = itemVectors
        )
        val sourceTimeMs = source.createdAt?.toDate()?.time ?: 0L
        val sourceCatId = source.categoryId?.trim()?.takeIf { it.isNotEmpty() }

        val duplicates = mutableListOf<Pair<SemanticNeighbor, Double>>()
        val related = mutableListOf<Pair<SemanticNeighbor, Double>>()
        val echoes = mutableListOf<Pair<SemanticNeighbor, Double>>()

        for (cand in archive) {
            if (cand.id == source.id || cand.id in excludedIds) continue
            if (!ConnectionSignalEvaluator.isSubstantiveForConnections(cand)) continue
            val candVec = itemVectors[cand.id] ?: continue
            val cos = HybridMemoryRetriever.dotProduct(sourceVec, candVec)
            if (!ConnectionSignalEvaluator.isFiniteCosine(cos) || cos < ECHO_MIN_COSINE) continue

            val corr = ConnectionSignalEvaluator.computePairCorroboration(
                a = source,
                b = cand,
                ubiquitousEntities = ubiquitousEntities,
                ubiquitousConcepts = ubiquitousConcepts
            )
            val candTimeMs = cand.createdAt?.toDate()?.time ?: 0L
            val daysApart = if (sourceTimeMs > 0L && candTimeMs > 0L) {
                abs(sourceTimeMs - candTimeMs) / DAY_MS
            } else 0.0
            val candCatId = cand.categoryId?.trim()?.takeIf { it.isNotEmpty() }
            val isCrossCluster = sourceCatId != null && candCatId != null && sourceCatId != candCatId
            val isCrossFormatEraEcho = source.captureTypeEnum() != cand.captureTypeEnum() &&
                daysApart >= 30.0 &&
                corr.sharedConcepts.isEmpty()

            when {
                cos >= DUPLICATE_MIN_COSINE -> {
                    val rationale = buildRationale(
                        tier = NeighborTier.POSSIBLE_DUPLICATE,
                        source = source,
                        cand = cand,
                        sharedEntityKeys = corr.sharedEntities,
                        sharedConcepts = corr.sharedConcepts,
                        sharedTokens = corr.sharedDistinctiveTokens,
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

                (cos >= RELATED_MIN_COSINE ||
                    (cos >= CORROBORATED_RELATED_MIN_COSINE && corr.hasStrongCorroboration && !isCrossCluster)) &&
                    ConnectionSignalEvaluator.exceedsLocalBaseline(cos, baselineMedian, RELATED_BASELINE_MARGIN) -> {
                    val rationale = buildRationale(
                        tier = NeighborTier.CLOSELY_RELATED,
                        source = source,
                        cand = cand,
                        sharedEntityKeys = corr.sharedEntities,
                        sharedConcepts = corr.sharedConcepts,
                        sharedTokens = corr.sharedDistinctiveTokens,
                        daysApart = daysApart,
                        categoriesById = categoriesById
                    )
                    related.add(
                        SemanticNeighbor(
                            item = cand,
                            tier = NeighborTier.CLOSELY_RELATED,
                            cosineSimilarity = cos,
                            rationale = rationale
                        ) to (cos.toDouble() + corr.signalStrengthBonus)
                    )
                }

                cos in ECHO_MIN_COSINE..ECHO_MAX_COSINE &&
                    (isCrossCluster || isCrossFormatEraEcho) &&
                    !ConnectionSignalEvaluator.isLikelyDuplicate(source, cand, cos) -> {
                    if (!isCrossCluster && cos < ECHO_UNCAT_MIN_COSINE) continue
                    if (!ConnectionSignalEvaluator.exceedsLocalBaseline(cos, baselineMedian, ECHO_BASELINE_MARGIN)) continue
                    if (!corr.hasStrongCorroboration && cos < ECHO_UNCORROBORATED_MIN_COSINE) continue

                    val eraLift = (daysApart / 90.0).coerceAtMost(0.06)
                    val rankScore = cos.toDouble() + corr.signalStrengthBonus + eraLift
                    val rationale = buildRationale(
                        tier = NeighborTier.CROSS_DOMAIN_ECHO,
                        source = source,
                        cand = cand,
                        sharedEntityKeys = corr.sharedEntities,
                        sharedConcepts = corr.sharedConcepts,
                        sharedTokens = corr.sharedDistinctiveTokens,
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

                (sourceCatId == null || candCatId == null) &&
                    cos >= UNCAT_RELATED_MIN_COSINE &&
                    ConnectionSignalEvaluator.exceedsLocalBaseline(cos, baselineMedian, RELATED_BASELINE_MARGIN) &&
                    (corr.hasStrongCorroboration || cos >= UNCAT_UNCORROBORATED_MIN_COSINE || itemVectors.size < 8) -> {
                    val rationale = buildRationale(
                        tier = NeighborTier.CLOSELY_RELATED,
                        source = source,
                        cand = cand,
                        sharedEntityKeys = corr.sharedEntities,
                        sharedConcepts = corr.sharedConcepts,
                        sharedTokens = corr.sharedDistinctiveTokens,
                        daysApart = daysApart,
                        categoriesById = categoriesById
                    )
                    related.add(
                        SemanticNeighbor(
                            item = cand,
                            tier = NeighborTier.CLOSELY_RELATED,
                            cosineSimilarity = cos,
                            rationale = rationale
                        ) to (cos.toDouble() + corr.signalStrengthBonus)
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
        val (ubiquitousEntities, ubiquitousConcepts) = ConnectionSignalEvaluator.computeUbiquitousKeys(archive)
        val sourceTimeMs = source.createdAt?.toDate()?.time ?: 0L

        // IDF weighting across archive so common words/tags cannot dominate lexical fallback
        val tokenDf = HashMap<String, Int>()
        val substantiveArchive = archive.filter { ConnectionSignalEvaluator.isSubstantiveForConnections(it) }
        val totalDocs = substantiveArchive.size.coerceAtLeast(1).toDouble()
        for (item in substantiveArchive) {
            ConnectionSignalEvaluator.distinctiveContentTokens(item).forEach { tok ->
                tokenDf[tok] = (tokenDf[tok] ?: 0) + 1
            }
        }

        val scored = mutableListOf<Pair<SemanticNeighbor, Double>>()
        for (cand in substantiveArchive) {
            if (cand.id == source.id || cand.id in excludedIds) continue

            val corr = ConnectionSignalEvaluator.computePairCorroboration(
                a = source,
                b = cand,
                ubiquitousEntities = ubiquitousEntities,
                ubiquitousConcepts = ubiquitousConcepts
            )

            // Require real multi-signal lexical evidence:
            // >= 1 specific entity, OR >= 2 specific concepts, OR (1 specific concept + >= 1 distinctive token),
            // OR >= 3 distinctive content tokens.
            val meetsEvidenceFloor = corr.sharedEntities.isNotEmpty() ||
                corr.sharedConcepts.size >= 2 ||
                (corr.sharedConcepts.size == 1 && corr.sharedDistinctiveTokens.isNotEmpty()) ||
                corr.sharedDistinctiveTokens.size >= 3
            if (!meetsEvidenceFloor) continue

            val tokenIdfScore = corr.sharedDistinctiveTokens.sumOf { tok ->
                val df = tokenDf[tok] ?: 1
                ln(1.0 + (totalDocs - df + 0.5) / (df + 0.5)) * 0.45
            }
            val score = corr.sharedEntities.size * 2.4 +
                corr.sharedConcepts.size * 1.5 +
                tokenIdfScore
            if (score < 1.8) continue

            val candTimeMs = cand.createdAt?.toDate()?.time ?: 0L
            val daysApart = if (sourceTimeMs > 0L && candTimeMs > 0L) abs(sourceTimeMs - candTimeMs) / DAY_MS else 0.0
            val rationale = buildRationale(
                tier = NeighborTier.CLOSELY_RELATED,
                source = source,
                cand = cand,
                sharedEntityKeys = corr.sharedEntities,
                sharedConcepts = corr.sharedConcepts,
                sharedTokens = corr.sharedDistinctiveTokens,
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
        categoriesById: Map<String, SmartCategory>,
        sharedTokens: Set<String> = emptySet()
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

        if (sharedConcepts.isNotEmpty()) {
            val pretty = cand.concepts
                .filter { ConnectionSignalEvaluator.normalizeSpecificConcept(it) in sharedConcepts }
                .take(2)
                .joinToString(", ")
            if (pretty.isNotBlank()) {
                return if (tier == NeighborTier.CROSS_DOMAIN_ECHO && candCluster != null) {
                    "Shares $pretty • in $candCluster"
                } else {
                    "Shares $pretty"
                }
            }
        }

        if (sharedTokens.isNotEmpty()) {
            val topTerms = sharedTokens
                .sortedByDescending { it.length }
                .take(2)
                .joinToString(", ")
            if (topTerms.isNotBlank()) {
                return if (tier == NeighborTier.CROSS_DOMAIN_ECHO && candCluster != null) {
                    "Both touch on $topTerms • in $candCluster"
                } else {
                    "Both touch on $topTerms"
                }
            }
        }

        if (tier == NeighborTier.CROSS_DOMAIN_ECHO) {
            return when {
                candCluster != null && monthLabel != null -> "Semantic echo from $candCluster • $monthLabel"
                candCluster != null -> "Semantic echo from $candCluster"
                monthLabel != null -> "Cross-format semantic echo • $monthLabel"
                else -> "Strong semantic echo across domains"
            }
        }

        return when {
            candCluster != null && monthLabel != null -> "Strong semantic match in $candCluster • $monthLabel"
            monthLabel != null -> "Strong semantic match • $monthLabel"
            else -> "Strong semantic match in your archive"
        }
    }
}
