package com.example.domain

import com.example.data.MemoryItem

/**
 * Lightweight descriptor for a document removed from a Firestore snapshot query.
 */
data class RemovedItemRef(
    val id: String,
    val createdAtEpochMs: Long?
)

/**
 * Snapshot emission carrying both the full live window and exact Firestore [documentChanges]
 * so Room caching stays O(changed) instead of rewriting all 500 rows on every edit.
 */
data class FirestoreItemSnapshot(
    val items: List<MemoryItem>,
    val addedOrModified: List<MemoryItem>,
    val removedDocs: List<RemovedItemRef>,
    val windowLimit: Int = DEFAULT_LIVE_WINDOW_LIMIT
) {
    companion object {
        const val DEFAULT_LIVE_WINDOW_LIMIT = 500
    }
}

/**
 * Pure, deterministic planner for applying Firestore live-window deltas into the local Room mirror
 * without mistaking window evictions (item #500 sliding out when item #501 arrives) for deletions.
 */
object CorpusDeltaPlanner {

    const val FULL_WINDOW_THRESHOLD = 450

    /**
     * Computes which cached item IDs are safe to delete from Room on a live snapshot emission.
     *
     * Rules:
     * - If the live snapshot contains fewer than [FULL_WINDOW_THRESHOLD] items, the entire cloud
     *   archive fits inside the live window; any cached ID absent from `liveItems` is stale and deleted.
     * - If the live snapshot is windowed (`>= FULL_WINDOW_THRESHOLD` items), a `REMOVED` change event
     *   at or older than `oldestLiveEpochMs` is treated as a **window eviction** (NOT a deletion)
     *   so older historical memories are never silently wiped from Room. Only `REMOVED` items strictly
     *   newer than `oldestLiveEpochMs` (genuinely deleted inside the active window) are deleted.
     */
    fun computeWindowSafeDeletions(
        liveItems: List<MemoryItem>,
        removedDocs: List<RemovedItemRef>,
        cachedItemIds: Set<String>
    ): Set<String> {
        val liveIds = liveItems.map { it.id }.toSet()
        if (liveItems.size < FULL_WINDOW_THRESHOLD) {
            return cachedItemIds - liveIds
        }

        val oldestLiveEpochMs = liveItems
            .mapNotNull { it.createdAt?.toDate()?.time }
            .minOrNull()
            ?: return emptySet()

        return removedDocs.mapNotNull { removed ->
            if (removed.id in liveIds) return@mapNotNull null
            val removedMs = removed.createdAtEpochMs
            if (removedMs != null && removedMs > oldestLiveEpochMs) {
                removed.id
            } else {
                // Evicted from the bottom of the 500-item window or timestamp unknown -> preserve in cache
                null
            }
        }.toSet()
    }
}
