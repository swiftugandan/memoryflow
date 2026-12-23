package com.example.ai

import com.example.data.ClassificationState
import com.example.data.MemoryItem
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class RawClusterBucket(
    val clusterIndex: Int,
    val itemIds: List<String>,
    val exemplarTitles: List<String>,
    val exemplarSnippets: List<String>,
    val topConcepts: List<String>,
    val centroid: FloatArray?
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RawClusterBucket) return false
        return clusterIndex == other.clusterIndex &&
            itemIds == other.itemIds &&
            exemplarTitles == other.exemplarTitles &&
            exemplarSnippets == other.exemplarSnippets &&
            topConcepts == other.topConcepts &&
            (centroid?.contentEquals(other.centroid) ?: (other.centroid == null))
    }

    override fun hashCode(): Int {
        var result = clusterIndex
        result = 31 * result + itemIds.hashCode()
        result = 31 * result + exemplarTitles.hashCode()
        result = 31 * result + exemplarSnippets.hashCode()
        result = 31 * result + topConcepts.hashCode()
        result = 31 * result + (centroid?.contentHashCode() ?: 0)
        return result
    }
}

/**
 * Pure Kotlin emergent taxonomy & confidence calibration engine.
 *
 * - Partitions a user's archive into k = 2..10 organic semantic clusters using deterministic
 *   on-device Cosine K-Means++ over MediaPipe L2-normalized embeddings (or concept-affinity
 *   fallback when vectors are unavailable or the archive is tiny).
 * - Computes live centroids per SmartCategory to calibrate Gemini classification confidence
 *   against real vector geometry.
 */
object EmergentTaxonomyEngine {

    const val AUTO_APPLY_CONFIDENCE_THRESHOLD = 0.78
    const val AUTO_LINK_PROJECT_THRESHOLD = 0.80
    const val SUGGEST_PROJECT_MIN_THRESHOLD = 0.62
    const val MIN_ITEMS_FOR_CLUSTERING = 3

    fun targetClusterCount(itemCount: Int): Int {
        if (itemCount < MIN_ITEMS_FOR_CLUSTERING) return if (itemCount > 0) 1 else 0
        if (itemCount <= 5) return 2
        return sqrt(itemCount / 2.0).roundToInt().coerceIn(3, 10).coerceAtMost(itemCount)
    }

    fun clusterArchive(
        items: List<MemoryItem>,
        itemVectors: Map<String, FloatArray>
    ): List<RawClusterBucket> {
        if (items.isEmpty()) return emptyList()
        val k = targetClusterCount(items.size)
        if (k <= 1) {
            return listOf(buildBucket(0, items, itemVectors, centroid = computeMeanVector(items.mapNotNull { itemVectors[it.id] })))
        }

        val embeddedItems = items.filter { itemVectors[it.id]?.isNotEmpty() == true }
        val useVectorClustering = embeddedItems.size >= 4 && embeddedItems.size * 2 >= items.size

        return if (useVectorClustering) {
            clusterWithCosineKMeans(items, embeddedItems, itemVectors, k)
        } else {
            clusterWithConceptAffinity(items, k)
        }
    }

    private fun clusterWithCosineKMeans(
        allItems: List<MemoryItem>,
        embeddedItems: List<MemoryItem>,
        itemVectors: Map<String, FloatArray>,
        requestedK: Int
    ): List<RawClusterBucket> {
        val k = requestedK.coerceAtMost(embeddedItems.size)
        val vectors = embeddedItems.map { HybridMemoryRetriever.l2Normalize(itemVectors.getValue(it.id)) }
        val dim = vectors.first().size
        val validIndices = vectors.indices.filter { vectors[it].size == dim }
        if (validIndices.size < k) {
            return clusterWithConceptAffinity(allItems, requestedK)
        }

        // Deterministic K-Means++ initialization: pick the richest memory first, then iteratively
        // select the farthest vector (lowest max cosine similarity to chosen centers).
        val chosenIdx = mutableListOf<Int>()
        val firstSeed = validIndices.maxByOrNull { idx ->
            val item = embeddedItems[idx]
            item.concepts.size * 2 + (if (!item.userWhisper.isNullOrBlank()) 3 else 0) + item.aiSummary.length / 60
        } ?: validIndices.first()
        chosenIdx.add(firstSeed)

        while (chosenIdx.size < k) {
            var bestCandidate = -1
            var maxMinDist = -1f
            for (idx in validIndices) {
                if (idx in chosenIdx) continue
                val vec = vectors[idx]
                var maxSim = -1f
                for (cIdx in chosenIdx) {
                    val sim = HybridMemoryRetriever.dotProduct(vec, vectors[cIdx])
                    if (sim > maxSim) maxSim = sim
                }
                val dist = 1f - maxSim
                if (dist > maxMinDist) {
                    maxMinDist = dist
                    bestCandidate = idx
                }
            }
            if (bestCandidate < 0) break
            chosenIdx.add(bestCandidate)
        }

        var centroids = chosenIdx.map { vectors[it].copyOf() }
        val assignments = IntArray(embeddedItems.size) { 0 }

        repeat(14) {
            var changed = false
            for (idx in validIndices) {
                val vec = vectors[idx]
                var bestCluster = 0
                var bestSim = Float.NEGATIVE_INFINITY
                for (c in centroids.indices) {
                    val sim = HybridMemoryRetriever.dotProduct(vec, centroids[c])
                    if (sim > bestSim) {
                        bestSim = sim
                        bestCluster = c
                    }
                }
                if (assignments[idx] != bestCluster) {
                    assignments[idx] = bestCluster
                    changed = true
                }
            }

            // Recompute L2-normalized centroids
            val nextCentroids = MutableList(centroids.size) { FloatArray(dim) }
            val counts = IntArray(centroids.size)
            for (idx in validIndices) {
                val c = assignments[idx]
                val vec = vectors[idx]
                val acc = nextCentroids[c]
                for (d in 0 until dim) {
                    acc[d] += vec[d]
                }
                counts[c]++
            }
            centroids = nextCentroids.mapIndexed { c, acc ->
                if (counts[c] > 0) HybridMemoryRetriever.l2Normalize(acc) else centroids[c]
            }

            if (!changed) return@repeat
        }

        val grouped = MutableList(centroids.size) { mutableListOf<MemoryItem>() }
        for (idx in validIndices) {
            grouped[assignments[idx]].add(embeddedItems[idx])
        }

        // Assign any non-embedded items by concept overlap with formed clusters
        val embeddedIds = embeddedItems.map { it.id }.toSet()
        val unembedded = allItems.filter { it.id !in embeddedIds }
        if (unembedded.isNotEmpty()) {
            val clusterConcepts = grouped.map { members ->
                members.flatMap { it.concepts }.map { it.lowercase() }.toSet()
            }
            for (item in unembedded) {
                val itemConcepts = item.concepts.map { it.lowercase() }.toSet()
                val bestIdx = clusterConcepts.indices.maxByOrNull { c ->
                    val overlap = itemConcepts.intersect(clusterConcepts[c]).size
                    overlap * 100 - grouped[c].size
                } ?: 0
                grouped[bestIdx].add(item)
            }
        }

        return grouped.mapIndexedNotNull { idx, members ->
            if (members.isEmpty()) null else buildBucket(idx, members, itemVectors, centroids[idx])
        }.sortedByDescending { it.itemIds.size }
            .mapIndexed { newIdx, bucket -> bucket.copy(clusterIndex = newIdx) }
    }

    private fun clusterWithConceptAffinity(
        items: List<MemoryItem>,
        requestedK: Int
    ): List<RawClusterBucket> {
        val k = requestedK.coerceIn(1, items.size)
        val tokenSets = items.map { item ->
            val raw = buildString {
                append(item.concepts.joinToString(" "))
                append(' ')
                append(item.title)
                if (!item.userWhisper.isNullOrBlank()) {
                    append(' ')
                    append(item.userWhisper)
                }
            }
            LocalMemoryRetriever.tokenize(raw).toSet()
        }

        // Pick k maximally distinct seed items via Jaccard distance
        val seedIndices = mutableListOf(0)
        while (seedIndices.size < k) {
            var bestIdx = -1
            var bestDist = -1.0
            for (i in items.indices) {
                if (i in seedIndices) continue
                val minDist = seedIndices.minOf { s -> 1.0 - jaccard(tokenSets[i], tokenSets[s]) }
                if (minDist > bestDist) {
                    bestDist = minDist
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            seedIndices.add(bestIdx)
        }

        val groups = MutableList(seedIndices.size) { mutableListOf<Int>() }
        seedIndices.forEachIndexed { c, itemIdx -> groups[c].add(itemIdx) }

        val groupVocabs = seedIndices.map { tokenSets[it].toMutableSet() }
        for (i in items.indices) {
            if (i in seedIndices) continue
            val bestCluster = groupVocabs.indices.maxByOrNull { c ->
                jaccard(tokenSets[i], groupVocabs[c]) - (groups[c].size * 0.005)
            } ?: 0
            groups[bestCluster].add(i)
            groupVocabs[bestCluster].addAll(tokenSets[i])
        }

        return groups.mapIndexedNotNull { idx, memberIndices ->
            if (memberIndices.isEmpty()) null
            else buildBucket(idx, memberIndices.map { items[it] }, emptyMap(), centroid = null)
        }.sortedByDescending { it.itemIds.size }
            .mapIndexed { newIdx, bucket -> bucket.copy(clusterIndex = newIdx) }
    }

    private fun buildBucket(
        index: Int,
        members: List<MemoryItem>,
        itemVectors: Map<String, FloatArray>,
        centroid: FloatArray?
    ): RawClusterBucket {
        val orderedExemplars = if (centroid != null) {
            members.sortedByDescending { item ->
                val vec = itemVectors[item.id]
                if (vec != null && vec.size == centroid.size) {
                    HybridMemoryRetriever.dotProduct(HybridMemoryRetriever.l2Normalize(vec), centroid)
                } else {
                    -1f
                }
            }
        } else {
            members.sortedByDescending {
                it.concepts.size * 2 + (if (!it.userWhisper.isNullOrBlank()) 2 else 0) + it.aiSummary.length / 80
            }
        }.take(5)

        val conceptCounts = mutableMapOf<String, Int>()
        val conceptDisplay = mutableMapOf<String, String>()
        members.forEach { item ->
            item.concepts.forEach { raw ->
                val clean = raw.trim()
                val key = clean.lowercase()
                if (key.length >= 2) {
                    conceptCounts[key] = (conceptCounts[key] ?: 0) + 1
                    conceptDisplay.putIfAbsent(key, clean)
                }
            }
        }
        val topConcepts = conceptCounts.entries
            .sortedByDescending { it.value }
            .take(6)
            .map { conceptDisplay[it.key] ?: it.key }

        return RawClusterBucket(
            clusterIndex = index,
            itemIds = members.map { it.id },
            exemplarTitles = orderedExemplars.map { it.title.take(80) },
            exemplarSnippets = orderedExemplars.map { item ->
                val hint = item.userWhisper?.takeIf { it.isNotBlank() } ?: item.aiSummary.take(120)
                if (hint.isNotBlank()) "${item.title.take(60)} — ${hint.take(100)}" else item.title.take(80)
            },
            topConcepts = topConcepts,
            centroid = centroid
        )
    }

    /**
     * Computes L2-normalized centroid vectors for every SmartCategory that has embedded items.
     */
    fun computeCategoryCentroids(
        items: List<MemoryItem>,
        itemVectors: Map<String, FloatArray>
    ): Map<String, FloatArray> {
        val grouped = mutableMapOf<String, MutableList<FloatArray>>()
        items.forEach { item ->
            val catId = item.categoryId?.takeIf { it.isNotBlank() } ?: return@forEach
            val vec = itemVectors[item.id] ?: return@forEach
            if (vec.isNotEmpty()) {
                grouped.getOrPut(catId) { mutableListOf() }.add(vec)
            }
        }
        return grouped.mapNotNull { (catId, vecs) ->
            computeMeanVector(vecs)?.let { catId to it }
        }.toMap()
    }

    /**
     * Calibrates Gemini's self-reported classification confidence against real on-device vector
     * centroid similarity whenever both vectors are available.
     */
    fun calibrateConfidence(
        llmConfidence: Double,
        itemVector: FloatArray?,
        categoryCentroid: FloatArray?
    ): Double {
        val clampedLlm = llmConfidence.coerceIn(0.0, 1.0)
        if (itemVector == null || categoryCentroid == null ||
            itemVector.isEmpty() || itemVector.size != categoryCentroid.size
        ) {
            return clampedLlm
        }
        val cos = HybridMemoryRetriever.dotProduct(
            HybridMemoryRetriever.l2Normalize(itemVector),
            HybridMemoryRetriever.l2Normalize(categoryCentroid)
        ).toDouble()
        // Map typical USE cosine band [0.15, 0.72] -> [0.0, 1.0]
        val normalizedGeo = ((cos - 0.15) / 0.57).coerceIn(0.0, 1.0)
        return (0.65 * clampedLlm + 0.35 * normalizedGeo).coerceIn(0.0, 1.0)
    }

    fun decideClassificationState(
        calibratedConfidence: Double,
        hasValidCategory: Boolean,
        hasBorderlineProjectSuggestion: Boolean
    ): ClassificationState {
        if (!hasValidCategory) return ClassificationState.NEEDS_REVIEW
        if (hasBorderlineProjectSuggestion) return ClassificationState.NEEDS_REVIEW
        return if (calibratedConfidence >= AUTO_APPLY_CONFIDENCE_THRESHOLD) {
            ClassificationState.AUTO_APPLIED
        } else {
            ClassificationState.NEEDS_REVIEW
        }
    }

    private fun computeMeanVector(vectors: List<FloatArray>): FloatArray? {
        val first = vectors.firstOrNull() ?: return null
        val dim = first.size
        if (dim == 0) return null
        val sum = FloatArray(dim)
        var count = 0
        for (v in vectors) {
            if (v.size != dim) continue
            for (d in 0 until dim) {
                sum[d] += v[d]
            }
            count++
        }
        if (count == 0) return null
        return HybridMemoryRetriever.l2Normalize(sum)
    }

    private fun jaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = a.intersect(b).size.toDouble()
        val union = (a.size + b.size - inter).coerceAtLeast(1.0)
        return inter / union
    }
}
