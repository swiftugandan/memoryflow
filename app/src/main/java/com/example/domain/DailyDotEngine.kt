package com.example.domain

import androidx.compose.runtime.Immutable
import com.example.ai.EntityIndexEngine
import com.example.ai.EntitySummary
import com.example.ai.HybridMemoryRetriever
import com.example.data.CaptureType
import com.example.data.MemoryCollision
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.SmartCategory
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

enum class DailyDotKind {
    COLLISION_SPARK,
    TOPIC_MOMENTUM,
    TIME_CAPSULE_ECHO,
    PROJECT_BRIDGE,
    BRIDGE_ENTITY
}

@Immutable
data class DailyDotCardModel(
    val id: String,
    val kind: DailyDotKind,
    val eyebrow: String,
    val headline: String,
    val body: String,
    val primaryCtaLabel: String,
    val secondaryCtaLabel: String? = null,
    val primaryItemId: String? = null,
    val secondaryItemId: String? = null,
    val projectId: String? = null,
    val collisionId: String? = null,
    val entityName: String? = null,
    val topicLabel: String? = null,
    val relatedItemIds: List<String> = emptyList(),
    val chatSeedPrompt: String? = null,
    val chatThreadTitle: String? = null
)

/**
 * Pure Kotlin deterministic engine producing a calm, date-seeded queue of "Daily Dot" insight cards
 * for HomeScreen with zero extra LLM calls.
 *
 * Strictly API 24-safe (`java.util.Calendar` + `TimeZone`, no `java.time` desugaring dependency).
 */
object DailyDotEngine {

    private const val MIN_CORPUS_SIZE = 3
    private const val MOMENTUM_WINDOW_DAYS = 10
    private const val MOMENTUM_MIN_COUNT = 4
    private const val MOMENTUM_MIN_DISTINCT_DAYS = 2
    private const val KEEP_BULK_SPIKE_THRESHOLD = 10
    private const val KEEP_BULK_WINDOW_MS = 120_000L
    private const val TIME_CAPSULE_MIN_AGE_DAYS = 45
    private const val TIME_CAPSULE_MIN_COSINE = 0.42f
    private const val TIME_CAPSULE_MAX_COSINE = 0.78f
    private const val PROJECT_BRIDGE_WINDOW_DAYS = 14
    private const val PROJECT_BRIDGE_MIN_COSINE = 0.48f
    private const val DAY_MS = 86_400_000L

    /**
     * API 24-safe deterministic calendar day integer key (`yyyyMMdd`, e.g. `20261223`).
     */
    fun dayKeyFor(
        epochMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Int {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = epochMs }
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        return year * 10_000 + month * 100 + day
    }

    fun computeQueue(
        archive: List<MemoryItem>,
        projects: List<ProjectLens>,
        collisions: List<MemoryCollision>,
        smartCategories: List<SmartCategory>,
        itemVectors: Map<String, FloatArray>,
        entityCatalog: List<EntitySummary> = EntityIndexEngine.buildCatalog(
            archive = archive,
            categoriesById = smartCategories.associateBy { it.id }
        ),
        dismissedIdsToday: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<DailyDotCardModel> {
        if (archive.size < MIN_CORPUS_SIZE) return emptyList()

        val dayKey = dayKeyFor(nowMs, timeZone)
        val itemsById = archive.associateBy { it.id }
        val queue = mutableListOf<DailyDotCardModel>()

        buildCollisionSpark(collisions, itemsById, dayKey)?.let { queue.add(it) }
        buildTopicMomentum(archive, projects, nowMs, timeZone, dayKey)?.let { queue.add(it) }
        buildTimeCapsuleEcho(archive, itemVectors, nowMs, dayKey)?.let { queue.add(it) }
        buildProjectBridge(archive, projects, itemVectors, nowMs, dayKey)?.let { queue.add(it) }
        buildBridgeEntitySpotlight(entityCatalog, dayKey)?.let { queue.add(it) }

        return queue.filter { it.id !in dismissedIdsToday }
    }

    private fun buildCollisionSpark(
        collisions: List<MemoryCollision>,
        itemsById: Map<String, MemoryItem>,
        dayKey: Int
    ): DailyDotCardModel? {
        val active = collisions.firstOrNull { c ->
            !c.dismissed &&
                c.itemAId in itemsById &&
                c.itemBId in itemsById &&
                c.headline.isNotBlank()
        } ?: return null

        val itemA = itemsById[active.itemAId] ?: return null
        val itemB = itemsById[active.itemBId] ?: return null

        return DailyDotCardModel(
            id = "collision:${active.id}:$dayKey",
            kind = DailyDotKind.COLLISION_SPARK,
            eyebrow = "UNEXPECTED COLLISION",
            headline = active.headline,
            body = "${itemA.title} × ${itemB.title}",
            primaryCtaLabel = "Explore",
            secondaryCtaLabel = "Discuss",
            primaryItemId = itemA.id,
            secondaryItemId = itemB.id,
            collisionId = active.id,
            relatedItemIds = listOf(itemA.id, itemB.id),
            chatSeedPrompt = "Let's explore this collision between \"${itemA.title}\" and \"${itemB.title}\": ${active.headline}. ${active.synthesis} How can I turn this into something concrete?",
            chatThreadTitle = active.headline.take(56)
        )
    }

    private fun buildTopicMomentum(
        archive: List<MemoryItem>,
        projects: List<ProjectLens>,
        nowMs: Long,
        timeZone: TimeZone,
        dayKey: Int
    ): DailyDotCardModel? {
        val cutoffMs = nowMs - MOMENTUM_WINDOW_DAYS * DAY_MS
        val recentAll = archive.filter { (it.createdAt?.toDate()?.time ?: 0L) >= cutoffMs }
        if (recentAll.size < MOMENTUM_MIN_COUNT) return null

        // Filter out bulk Keep import spikes (>10 Keep notes sharing a 2-minute window)
        val keepTimes = recentAll
            .filter { it.captureTypeEnum() == CaptureType.KEEP }
            .mapNotNull { it.createdAt?.toDate()?.time }
        val bulkSpikeBuckets = keepTimes
            .groupingBy { it / KEEP_BULK_WINDOW_MS }
            .eachCount()
            .filterValues { it > KEEP_BULK_SPIKE_THRESHOLD }
            .keys

        val eligibleRecent = recentAll.filter { item ->
            if (item.captureTypeEnum() != CaptureType.KEEP) return@filter true
            val ts = item.createdAt?.toDate()?.time ?: return@filter false
            (ts / KEEP_BULK_WINDOW_MS) !in bulkSpikeBuckets
        }
        if (eligibleRecent.size < MOMENTUM_MIN_COUNT) return null

        val activeProjectWords = projects
            .filter { it.statusEnum() != ProjectStatus.COMPLETED }
            .map { it.title.trim().lowercase() }

        class TopicBucket(val display: String) {
            val items = mutableListOf<MemoryItem>()
            val distinctDays = HashSet<Int>()
        }

        val buckets = LinkedHashMap<String, TopicBucket>()
        for (item in eligibleRecent) {
            val ts = item.createdAt?.toDate()?.time ?: continue
            val itemDay = dayKeyFor(ts, timeZone)
            val seenKeys = HashSet<String>()

            val labels = item.concepts + item.entities
            for (raw in labels) {
                val key = EntityIndexEngine.normalizeKey(raw)
                if (key.isEmpty() || !seenKeys.add(key)) continue
                val clean = EntityIndexEngine.cleanSurfaceLabel(raw)
                val bucket = buckets.getOrPut(key) { TopicBucket(clean) }
                bucket.items.add(item)
                bucket.distinctDays.add(itemDay)
            }
        }

        val winner = buckets.entries
            .filter { (key, bucket) ->
                bucket.items.size >= MOMENTUM_MIN_COUNT &&
                    bucket.distinctDays.size >= MOMENTUM_MIN_DISTINCT_DAYS &&
                    activeProjectWords.none { projTitle -> projTitle.contains(key) || key.contains(projTitle) }
            }
            .sortedWith(
                compareByDescending<Map.Entry<String, TopicBucket>> { it.value.items.size }
                    .thenByDescending { it.value.distinctDays.size }
            )
            .firstOrNull() ?: return null

        val topic = winner.value.display
        val matchedIds = winner.value.items.map { it.id }

        return DailyDotCardModel(
            id = "momentum:${winner.key}:$dayKey",
            kind = DailyDotKind.TOPIC_MOMENTUM,
            eyebrow = "GATHERING MOMENTUM",
            headline = "${winner.value.items.size} saves around $topic lately",
            body = "Spread across ${winner.value.distinctDays.size} days — ready to become a Project Lens?",
            primaryCtaLabel = "Start Lens",
            secondaryCtaLabel = "View saves",
            topicLabel = topic,
            relatedItemIds = matchedIds
        )
    }

    private fun buildTimeCapsuleEcho(
        archive: List<MemoryItem>,
        itemVectors: Map<String, FloatArray>,
        nowMs: Long,
        dayKey: Int
    ): DailyDotCardModel? {
        if (itemVectors.size < 2) return null

        val oldCutoffMs = nowMs - TIME_CAPSULE_MIN_AGE_DAYS * DAY_MS
        val recentFive = archive.take(5).filter { it.id in itemVectors }
        val olderPool = archive
            .filter { item ->
                val ts = item.createdAt?.toDate()?.time ?: 0L
                ts in 1L..oldCutoffMs && item.id in itemVectors
            }
            .take(150)

        if (recentFive.isEmpty() || olderPool.isEmpty()) return null

        data class EchoCandidate(
            val recent: MemoryItem,
            val old: MemoryItem,
            val cosine: Float,
            val ageMonths: Int
        )

        val candidates = mutableListOf<EchoCandidate>()
        for (recent in recentFive) {
            val rVec = itemVectors[recent.id] ?: continue
            for (old in olderPool) {
                if (old.id == recent.id) continue
                val oVec = itemVectors[old.id] ?: continue
                val cos = HybridMemoryRetriever.dotProduct(rVec, oVec)
                if (cos < TIME_CAPSULE_MIN_COSINE || cos > TIME_CAPSULE_MAX_COSINE) continue
                val oldMs = old.createdAt?.toDate()?.time ?: 0L
                val months = (((nowMs - oldMs) / DAY_MS) / 30L).toInt().coerceAtLeast(1)
                candidates.add(EchoCandidate(recent, old, cos, months))
            }
        }
        if (candidates.isEmpty()) return null

        val topDistinct = candidates
            .sortedByDescending { it.cosine }
            .distinctBy { it.old.id }
            .take(3)
        val picked = topDistinct[abs(dayKey) % topDistinct.size]
        val ageLabel = if (picked.ageMonths >= 12) {
            "${picked.ageMonths / 12}y ago"
        } else {
            "${picked.ageMonths}mo ago"
        }

        return DailyDotCardModel(
            id = "echo:${picked.recent.id}:${picked.old.id}:$dayKey",
            kind = DailyDotKind.TIME_CAPSULE_ECHO,
            eyebrow = "ECHO FROM ${ageLabel.uppercase()}",
            headline = "\"${picked.old.title}\" echoes a recent save",
            body = "Pairs with \"${picked.recent.title}\" across time.",
            primaryCtaLabel = "Compare in Chat",
            secondaryCtaLabel = "Open memory",
            primaryItemId = picked.old.id,
            secondaryItemId = picked.recent.id,
            relatedItemIds = listOf(picked.old.id, picked.recent.id),
            chatSeedPrompt = "Compare my older save \"${picked.old.title}\" ($ageLabel) with my recent save \"${picked.recent.title}\". What hidden thread connects them, and how has my focus evolved?",
            chatThreadTitle = "Echo: ${picked.old.title.take(24)} × ${picked.recent.title.take(24)}"
        )
    }

    private fun buildProjectBridge(
        archive: List<MemoryItem>,
        projects: List<ProjectLens>,
        itemVectors: Map<String, FloatArray>,
        nowMs: Long,
        dayKey: Int
    ): DailyDotCardModel? {
        if (projects.isEmpty() || itemVectors.size < 2) return null

        val activeProjects = projects.filter { it.statusEnum() != ProjectStatus.COMPLETED }
        if (activeProjects.isEmpty()) return null

        val cutoffMs = nowMs - PROJECT_BRIDGE_WINDOW_DAYS * DAY_MS
        val recentUnpinned = archive
            .filter { (it.createdAt?.toDate()?.time ?: 0L) >= cutoffMs && it.id in itemVectors }
            .take(20)
        if (recentUnpinned.isEmpty()) return null

        var bestProject: ProjectLens? = null
        var bestItem: MemoryItem? = null
        var bestScore = PROJECT_BRIDGE_MIN_COSINE

        for (project in activeProjects) {
            val linkedIds = (project.pinnedItemIds + project.matchedItemIds).distinct()
            val linkedVecs = linkedIds.mapNotNull { itemVectors[it] }
            if (linkedVecs.isEmpty()) continue
            val centroid = averageAndNormalize(linkedVecs) ?: continue
            val linkedSet = linkedIds.toSet()

            for (item in recentUnpinned) {
                if (item.id in linkedSet) continue
                val vec = itemVectors[item.id] ?: continue
                val cos = HybridMemoryRetriever.dotProduct(vec, centroid)
                if (cos > bestScore) {
                    bestScore = cos
                    bestProject = project
                    bestItem = item
                }
            }
        }

        val proj = bestProject ?: return null
        val item = bestItem ?: return null

        return DailyDotCardModel(
            id = "proj_bridge:${proj.id}:${item.id}:$dayKey",
            kind = DailyDotKind.PROJECT_BRIDGE,
            eyebrow = "PROJECT BRIDGE",
            headline = "\"${item.title}\" fits ${proj.title}",
            body = "Strong semantic match with your pinned notes for this lens.",
            primaryCtaLabel = "Pin to Lens",
            secondaryCtaLabel = "Inspect",
            primaryItemId = item.id,
            projectId = proj.id,
            relatedItemIds = listOf(item.id)
        )
    }

    private fun buildBridgeEntitySpotlight(
        entityCatalog: List<EntitySummary>,
        dayKey: Int
    ): DailyDotCardModel? {
        val bridgeEntities = entityCatalog
            .filter { it.isBridgeEntity && it.count >= 3 }
            .take(4)
        if (bridgeEntities.isEmpty()) return null

        val picked = bridgeEntities[abs(dayKey) % bridgeEntities.size]
        val clustersPreview = picked.clusterNames.take(3).joinToString(" & ")

        return DailyDotCardModel(
            id = "bridge_entity:${picked.key}:$dayKey",
            kind = DailyDotKind.BRIDGE_ENTITY,
            eyebrow = "RECURRING THREAD",
            headline = "${picked.displayName} bridges ${picked.clusterIds.size} themes",
            body = if (clustersPreview.isNotBlank()) {
                "Appears in ${picked.count} saves across $clustersPreview."
            } else {
                "Appears in ${picked.count} saves across your archive."
            },
            primaryCtaLabel = "Explore saves",
            secondaryCtaLabel = "Ask World",
            entityName = picked.displayName,
            relatedItemIds = picked.itemIds.take(5),
            chatSeedPrompt = "Synthesize everything I've saved about ${picked.displayName} across my archive. What recurring ideas, tensions, or patterns stand out?",
            chatThreadTitle = "Thread: ${picked.displayName}"
        )
    }

    private fun averageAndNormalize(vectors: List<FloatArray>): FloatArray? {
        val dim = vectors.firstOrNull()?.size ?: return null
        if (dim == 0) return null
        val sum = FloatArray(dim)
        var count = 0
        for (v in vectors) {
            if (v.size != dim) continue
            for (i in 0 until dim) sum[i] += v[i]
            count++
        }
        if (count == 0) return null
        return HybridMemoryRetriever.l2Normalize(sum)
    }
}
