package com.example.ai

import com.example.data.CaptureType
import com.example.data.EnrichmentStatus
import com.example.data.MemoryItem
import com.example.data.SmartCategory
import kotlin.math.abs

data class LocalBridgePatch(
    val itemId: String,
    val relatedItemIds: List<String>,
    val relatedBridges: List<String>
)

/**
 * Pure Kotlin local-vector bridge backfill engine for Google Keep imports.
 * Closes the graph isolation gap where Keep batch enrichment writes empty `relatedItemIds`,
 * using zero LLM calls while strictly gating on high-signal similarity, corroboration,
 * candidate substance, anisotropy baselines, and target hubness limits.
 */
object LocalBridgeBackfillEngine {

    const val MIN_BRIDGE_COSINE = 0.56f
    const val UNCORROBORATED_MIN_BRIDGE_COSINE = 0.62f
    const val NEAR_IDENTICAL_COSINE = 0.93f
    const val MAX_LOCAL_BRIDGES = 2
    private const val BASELINE_MARGIN = 0.16f
    private const val MAX_INCOMING_PER_TARGET = 4
    private const val MIN_SUMMARY_LEN = 40
    private const val MIN_RAW_TEXT_LEN = 80
    private const val RECENT_EDIT_GUARD_MS = 60_000L
    private const val DAY_MS = 86_400_000.0

    /**
     * Only substantive, enriched Keep notes that currently have zero bridges are eligible.
     * Short non-substantive checklists/reminders (e.g. "milk, eggs") are intentionally skipped.
     */
    fun isEligibleForBackfill(item: MemoryItem): Boolean {
        if (item.captureTypeEnum() != CaptureType.KEEP) return false
        if (item.enrichmentStatusEnum() != EnrichmentStatus.ENRICHED) return false
        if (item.relatedItemIds.isNotEmpty()) return false
        val hasSpecificConcept = item.concepts.any { !ConnectionSignalEvaluator.isGenericConcept(it) }
        val hasSpecificEntity = item.entities.any { EntityIndexEngine.normalizeKey(it).isNotEmpty() }
        return item.aiSummary.trim().length >= MIN_SUMMARY_LEN ||
            hasSpecificConcept ||
            hasSpecificEntity ||
            (item.rawText?.trim()?.length ?: 0) >= MIN_RAW_TEXT_LEN
    }

    /**
     * Deterministic fingerprint of currently unlinked eligible Keep IDs so foreground
     * auto-scheduling doesn't repeatedly enqueue work for genuinely isolated notes.
     */
    fun unlinkedEligibleFingerprint(archive: List<MemoryItem>): String {
        val ids = archive.filter(::isEligibleForBackfill).map { it.id }.sorted()
        if (ids.isEmpty()) return ""
        return "${ids.size}:${ids.first()}:${ids.last()}:${ids.hashCode()}"
    }

    fun computeBackfillPatches(
        archive: List<MemoryItem>,
        itemVectors: Map<String, FloatArray>,
        inFlightIds: Set<String> = emptySet(),
        categoriesById: Map<String, SmartCategory> = emptyMap(),
        maxItems: Int = 80,
        nowMs: Long = System.currentTimeMillis()
    ): List<LocalBridgePatch> {
        if (archive.size < 2 || itemVectors.size < 2) return emptyList()

        val candidates = archive.filter { item ->
            if (!isEligibleForBackfill(item)) return@filter false
            if (item.id in inFlightIds) return@filter false
            if (item.id !in itemVectors) return@filter false
            val updatedMs = item.updatedAt?.toDate()?.time ?: 0L
            if (nowMs > 0L && updatedMs > 0L && abs(nowMs - updatedMs) < RECENT_EDIT_GUARD_MS) {
                return@filter false
            }
            true
        }

        if (candidates.isEmpty()) return emptyList()

        val (ubiquitousEntities, ubiquitousConcepts) = ConnectionSignalEvaluator.computeUbiquitousKeys(archive)
        val substantiveTargets = archive.filter { other ->
            other.id in itemVectors &&
                other.enrichmentStatusEnum() != EnrichmentStatus.FAILED &&
                ConnectionSignalEvaluator.isSubstantiveForConnections(other)
        }
        if (substantiveTargets.size < 2) return emptyList()

        val targetIncomingCounts = HashMap<String, Int>()
        val patches = mutableListOf<LocalBridgePatch>()

        for (source in candidates) {
            if (patches.size >= maxItems) break
            val sourceVec = itemVectors[source.id] ?: continue
            val baselineMedian = ConnectionSignalEvaluator.computeLocalBaselineCosine(
                sourceId = source.id,
                sourceVec = sourceVec,
                itemVectors = itemVectors
            )
            val sourceCatId = source.categoryId?.trim()?.takeIf { it.isNotEmpty() }
            val sourceTimeMs = source.createdAt?.toDate()?.time ?: 0L

            data class ScoredCandidate(
                val item: MemoryItem,
                val cosine: Float,
                val isCrossCluster: Boolean,
                val isNonKeep: Boolean,
                val daysApart: Double,
                val corroboration: PairCorroboration
            )

            val pool = mutableListOf<ScoredCandidate>()
            for (other in substantiveTargets) {
                if (other.id == source.id) continue
                if ((targetIncomingCounts[other.id] ?: 0) >= MAX_INCOMING_PER_TARGET) continue
                val otherVec = itemVectors[other.id] ?: continue
                val cos = HybridMemoryRetriever.dotProduct(sourceVec, otherVec)
                if (!ConnectionSignalEvaluator.isFiniteCosine(cos) || cos < MIN_BRIDGE_COSINE) continue
                if (!ConnectionSignalEvaluator.exceedsLocalBaseline(cos, baselineMedian, BASELINE_MARGIN)) continue
                if (ConnectionSignalEvaluator.isLikelyDuplicate(source, other, cos)) continue

                val corr = ConnectionSignalEvaluator.computePairCorroboration(
                    a = source,
                    b = other,
                    ubiquitousEntities = ubiquitousEntities,
                    ubiquitousConcepts = ubiquitousConcepts
                )
                if (!corr.hasStrongCorroboration && cos < UNCORROBORATED_MIN_BRIDGE_COSINE) continue

                val otherCatId = other.categoryId?.trim()?.takeIf { it.isNotEmpty() }
                val isCrossCluster = sourceCatId != null && otherCatId != null && sourceCatId != otherCatId
                val isNonKeep = other.captureTypeEnum() != CaptureType.KEEP
                val otherTimeMs = other.createdAt?.toDate()?.time ?: 0L
                val daysApart = if (sourceTimeMs > 0L && otherTimeMs > 0L) {
                    abs(sourceTimeMs - otherTimeMs) / DAY_MS
                } else 0.0

                pool.add(
                    ScoredCandidate(
                        item = other,
                        cosine = cos,
                        isCrossCluster = isCrossCluster,
                        isNonKeep = isNonKeep,
                        daysApart = daysApart,
                        corroboration = corr
                    )
                )
            }

            if (pool.isEmpty()) continue

            // Pick #1 strongest signal-weighted neighbor, then up to 1 additional high-signal neighbor
            val chosen = mutableListOf<ScoredCandidate>()
            val primary = pool.maxBy { it.cosine.toDouble() + it.corroboration.signalStrengthBonus }
            chosen.add(primary)

            val remaining = pool.filter { it.item.id != primary.item.id }
                .sortedByDescending { cand ->
                    val crossClusterBonus = if (cand.isCrossCluster) 0.04 else 0.0
                    val crossFormatBonus = if (cand.isNonKeep) 0.05 else 0.0
                    val eraBonus = if (cand.daysApart >= 30.0) 0.02 else 0.0
                    cand.cosine.toDouble() + cand.corroboration.signalStrengthBonus + crossClusterBonus + crossFormatBonus + eraBonus
                }
            for (cand in remaining) {
                if (chosen.size >= MAX_LOCAL_BRIDGES) break
                chosen.add(cand)
            }

            chosen.forEach { cand ->
                targetIncomingCounts[cand.item.id] = (targetIncomingCounts[cand.item.id] ?: 0) + 1
            }

            val relatedIds = chosen.map { it.item.id }.take(MAX_LOCAL_BRIDGES)
            val relatedBridges = chosen.map { cand ->
                val tier = if (cand.isCrossCluster && cand.cosine < CorpusNeighborhoodEngine.RELATED_MIN_COSINE) {
                    NeighborTier.CROSS_DOMAIN_ECHO
                } else {
                    NeighborTier.CLOSELY_RELATED
                }
                CorpusNeighborhoodEngine.buildRationale(
                    tier = tier,
                    source = source,
                    cand = cand.item,
                    sharedEntityKeys = cand.corroboration.sharedEntities,
                    sharedConcepts = cand.corroboration.sharedConcepts,
                    sharedTokens = cand.corroboration.sharedDistinctiveTokens,
                    daysApart = cand.daysApart,
                    categoriesById = categoriesById
                ).take(110)
            }.take(MAX_LOCAL_BRIDGES)

            patches.add(
                LocalBridgePatch(
                    itemId = source.id,
                    relatedItemIds = relatedIds,
                    relatedBridges = relatedBridges
                )
            )
        }

        return patches
    }
}
