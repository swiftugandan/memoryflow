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
 * using zero LLM calls and obeying Firestore's `relatedItemIds <= 6` cap.
 */
object LocalBridgeBackfillEngine {

    const val MIN_BRIDGE_COSINE = 0.48f
    const val NEAR_IDENTICAL_COSINE = 0.96f
    const val MAX_LOCAL_BRIDGES = 3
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
        return item.aiSummary.trim().length >= MIN_SUMMARY_LEN ||
            item.concepts.isNotEmpty() ||
            item.entities.isNotEmpty() ||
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

        val patches = mutableListOf<LocalBridgePatch>()

        for (source in candidates) {
            if (patches.size >= maxItems) break
            val sourceVec = itemVectors[source.id] ?: continue
            val sourceTitleLower = source.title.trim().lowercase()
            val sourceCatId = source.categoryId?.trim()?.takeIf { it.isNotEmpty() }
            val sourceEntities = source.entities.mapNotNull { EntityIndexEngine.normalizeKey(it).ifEmpty { null } }.toSet()
            val sourceConcepts = source.concepts.map { it.trim().lowercase() }.filter { it.length >= 2 }.toSet()
            val sourceTimeMs = source.createdAt?.toDate()?.time ?: 0L

            data class ScoredCandidate(
                val item: MemoryItem,
                val cosine: Float,
                val isCrossCluster: Boolean,
                val isNonKeep: Boolean,
                val daysApart: Double,
                val sharedEntities: Set<String>,
                val sharedConcepts: Set<String>
            )

            val pool = mutableListOf<ScoredCandidate>()
            for (other in archive) {
                if (other.id == source.id) continue
                val otherVec = itemVectors[other.id] ?: continue
                val cos = HybridMemoryRetriever.dotProduct(sourceVec, otherVec)
                if (cos < MIN_BRIDGE_COSINE) continue
                if (cos >= NEAR_IDENTICAL_COSINE && other.title.trim().lowercase() == sourceTitleLower) {
                    continue
                }

                val otherCatId = other.categoryId?.trim()?.takeIf { it.isNotEmpty() }
                val isCrossCluster = sourceCatId != null && otherCatId != null && sourceCatId != otherCatId
                val isNonKeep = other.captureTypeEnum() != CaptureType.KEEP
                val otherTimeMs = other.createdAt?.toDate()?.time ?: 0L
                val daysApart = if (sourceTimeMs > 0L && otherTimeMs > 0L) {
                    abs(sourceTimeMs - otherTimeMs) / DAY_MS
                } else 0.0
                val otherEntities = other.entities.mapNotNull { EntityIndexEngine.normalizeKey(it).ifEmpty { null } }.toSet()
                val otherConcepts = other.concepts.map { it.trim().lowercase() }.filter { it.length >= 2 }.toSet()

                pool.add(
                    ScoredCandidate(
                        item = other,
                        cosine = cos,
                        isCrossCluster = isCrossCluster,
                        isNonKeep = isNonKeep,
                        daysApart = daysApart,
                        sharedEntities = sourceEntities.intersect(otherEntities),
                        sharedConcepts = sourceConcepts.intersect(otherConcepts)
                    )
                )
            }

            if (pool.isEmpty()) continue

            // Pick #1 strongest pure semantic neighbor, then up to 2 diversity-weighted neighbors
            val chosen = mutableListOf<ScoredCandidate>()
            val primary = pool.maxBy { it.cosine }
            chosen.add(primary)

            val remaining = pool.filter { it.item.id != primary.item.id }
                .sortedByDescending { cand ->
                    val crossClusterBonus = if (cand.isCrossCluster) 0.06 else 0.0
                    val crossFormatBonus = if (cand.isNonKeep) 0.05 else 0.0
                    val eraBonus = if (cand.daysApart >= 30.0) 0.03 else 0.0
                    cand.cosine.toDouble() + crossClusterBonus + crossFormatBonus + eraBonus
                }
            for (cand in remaining) {
                if (chosen.size >= MAX_LOCAL_BRIDGES) break
                chosen.add(cand)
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
                    sharedEntityKeys = cand.sharedEntities,
                    sharedConcepts = cand.sharedConcepts,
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
