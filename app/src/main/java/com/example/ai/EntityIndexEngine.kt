package com.example.ai

import androidx.compose.runtime.Immutable
import com.example.data.MemoryItem
import com.example.data.SmartCategory

@Immutable
data class EntitySummary(
    val key: String,
    val displayName: String,
    val count: Int,
    val clusterIds: Set<String> = emptySet(),
    val clusterNames: List<String> = emptyList(),
    val latestEpochMs: Long = 0L,
    val itemIds: List<String> = emptyList()
) {
    val isBridgeEntity: Boolean
        get() = clusterIds.size >= 2
}

data class EntityBrowseResult(
    val canonicalName: String,
    val totalMentions: Int,
    val spansClusters: List<String>,
    val coOccurringEntities: List<String>,
    val matches: List<MemoryItem>
)

/**
 * Pure Kotlin canonical entity index built from extracted `MemoryItem.entities`.
 * Normalizes casing/punctuation drift, identifies cross-cluster "bridge entities",
 * and powers Archive entity filtering and AgentX `browse_entity`.
 */
object EntityIndexEngine {

    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val EDGE_PUNCTUATION_REGEX = Regex("""^[\p{Punct}\s]+|[\p{Punct}\s]+$""")
    private val PURE_NUMBER_REGEX = Regex("""^\d+(?:[.,]\d+)*$""")

    private val GENERIC_STOP_ENTITIES = setOf(
        "app", "archive", "article", "articles", "author", "blog", "book", "books",
        "business", "chat", "checklist", "client", "company", "content", "customer",
        "data", "day", "document", "email", "essay", "everyone", "feed", "file",
        "goal", "guide", "habit", "home", "idea", "ideas", "image", "link", "list",
        "me", "media", "meeting", "memories", "memory", "message", "month", "myself",
        "news", "newsletter", "note", "notes", "overview", "page", "paper", "people",
        "person", "photo", "plan", "podcast", "post", "product", "project", "quote",
        "recipe", "report", "research", "review", "routine", "screenshot", "self",
        "site", "someone", "story", "study", "summary", "system", "task", "team",
        "text", "thing", "things", "thread", "time", "tip", "tips", "today", "tool",
        "tools", "tutorial", "update", "user", "users", "video", "web", "website",
        "week", "work", "world", "year"
    )

    fun normalizeKey(raw: String): String {
        val collapsed = raw.trim().replace(WHITESPACE_REGEX, " ")
        val stripped = EDGE_PUNCTUATION_REGEX.replace(collapsed, "").trim()
        val key = stripped.lowercase()
        if (key.length < 2) return ""
        if (PURE_NUMBER_REGEX.matches(key)) return ""
        if (key in GENERIC_STOP_ENTITIES) return ""
        return key
    }

    fun cleanSurfaceLabel(raw: String): String {
        val collapsed = raw.trim().replace(WHITESPACE_REGEX, " ")
        return EDGE_PUNCTUATION_REGEX.replace(collapsed, "").trim()
    }

    /**
     * Builds the full canonical entity catalog sorted by:
     * 1. Mention count descending
     * 2. Cross-cluster bridge entities first
     * 3. Latest mention recency descending
     */
    fun buildCatalog(
        archive: List<MemoryItem>,
        categoriesById: Map<String, SmartCategory> = emptyMap()
    ): List<EntitySummary> {
        if (archive.isEmpty()) return emptyList()

        class Accumulator {
            val surfaceCounts = LinkedHashMap<String, Int>()
            val itemIds = LinkedHashSet<String>()
            val clusterIds = LinkedHashSet<String>()
            val clusterNames = LinkedHashSet<String>()
            var latestMs: Long = 0L
        }

        val byKey = LinkedHashMap<String, Accumulator>()

        for (item in archive) {
            if (item.entities.isEmpty()) continue
            val itemMs = item.createdAt?.toDate()?.time ?: 0L
            val clusterId = item.categoryId?.trim()?.takeIf { it.isNotEmpty() }
            val clusterName = clusterId?.let { categoriesById[it]?.name }
                ?: item.categoryName?.trim()?.takeIf { it.isNotEmpty() }

            val seenInItem = HashSet<String>()
            for (raw in item.entities) {
                val key = normalizeKey(raw)
                if (key.isEmpty() || !seenInItem.add(key)) continue
                val surface = cleanSurfaceLabel(raw)
                val acc = byKey.getOrPut(key) { Accumulator() }
                if (surface.isNotEmpty()) {
                    acc.surfaceCounts[surface] = (acc.surfaceCounts[surface] ?: 0) + 1
                }
                acc.itemIds.add(item.id)
                if (itemMs > acc.latestMs) acc.latestMs = itemMs
                if (clusterId != null) acc.clusterIds.add(clusterId)
                if (clusterName != null) acc.clusterNames.add(clusterName)
            }
        }

        return byKey.entries.map { (key, acc) ->
            val bestDisplay = pickBestDisplayName(key, acc.surfaceCounts)
            EntitySummary(
                key = key,
                displayName = bestDisplay,
                count = acc.itemIds.size,
                clusterIds = acc.clusterIds.toSet(),
                clusterNames = acc.clusterNames.toList(),
                latestEpochMs = acc.latestMs,
                itemIds = acc.itemIds.toList()
            )
        }.sortedWith(
            compareByDescending<EntitySummary> { it.count }
                .thenByDescending { it.isBridgeEntity }
                .thenByDescending { it.latestEpochMs }
                .thenBy { it.displayName.lowercase() }
        )
    }

    /**
     * Strictly deterministic canonical entity filter for ArchiveScreen so displayed counts
     * always match the entity directory badge.
     */
    fun filterArchiveByEntity(
        entityQuery: String,
        archive: List<MemoryItem>
    ): List<MemoryItem> {
        val targetKey = normalizeKey(entityQuery)
        if (targetKey.isEmpty() || archive.isEmpty()) return emptyList()
        return archive.filter { item ->
            item.entities.any { normalizeKey(it) == targetKey }
        }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
    }

    /**
     * Rich entity browser for AgentX `browse_entity`:
     * 1. Canonical matches in `item.entities`
     * 2. Fallback exact matches in `item.concepts` (for older items where an entity was tagged as a concept)
     * 3. Direct substring mentions in `title`
     * 4. Optional hybrid semantic top-off if direct hits are still below `limit`
     */
    fun browseEntityForAgent(
        entityQuery: String,
        archive: List<MemoryItem>,
        categoriesById: Map<String, SmartCategory> = emptyMap(),
        queryVector: FloatArray? = null,
        itemVectors: Map<String, FloatArray> = emptyMap(),
        limit: Int = 8
    ): EntityBrowseResult {
        val cleanedQuery = cleanSurfaceLabel(entityQuery)
        val targetKey = normalizeKey(entityQuery).ifEmpty { cleanedQuery.lowercase() }
        if (targetKey.isEmpty() || archive.isEmpty()) {
            return EntityBrowseResult(
                canonicalName = cleanedQuery,
                totalMentions = 0,
                spansClusters = emptyList(),
                coOccurringEntities = emptyList(),
                matches = emptyList()
            )
        }

        val catalog = buildCatalog(archive, categoriesById)
        val exactSummary = catalog.firstOrNull { it.key == targetKey }
            ?: catalog.firstOrNull { it.key.contains(targetKey) || targetKey.contains(it.key) }

        val canonicalKey = exactSummary?.key ?: targetKey
        val canonicalName = exactSummary?.displayName ?: cleanedQuery

        val directEntityMatches = archive.filter { item ->
            item.entities.any { raw ->
                val k = normalizeKey(raw)
                k == canonicalKey || (canonicalKey.length >= 4 && (k.contains(canonicalKey) || canonicalKey.contains(k)))
            }
        }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }

        val merged = LinkedHashMap<String, MemoryItem>()
        directEntityMatches.forEach { merged[it.id] = it }

        // Secondary: exact concept match (handles items where Gemini put a brand/place in concepts)
        if (merged.size < limit) {
            archive.filter { item ->
                item.id !in merged && item.concepts.any { normalizeKey(it) == canonicalKey }
            }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                .forEach { if (merged.size < limit) merged[it.id] = it }
        }

        // Tertiary: explicit title mention
        if (merged.size < limit && canonicalKey.length >= 3) {
            archive.filter { item ->
                item.id !in merged && item.title.lowercase().contains(canonicalKey)
            }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                .forEach { if (merged.size < limit) merged[it.id] = it }
        }

        // Semantic top-off if still below limit
        if (merged.size < limit) {
            val remaining = archive.filter { it.id !in merged }
            val topOff = HybridMemoryRetriever.hybridSearch(
                query = canonicalName,
                archive = remaining,
                queryVector = queryVector,
                itemVectors = itemVectors,
                minCosineForSemanticOnly = 0.24f,
                maxResults = limit - merged.size
            ).map { it.item }
            topOff.forEach { if (merged.size < limit) merged[it.id] = it }
        }

        val matchedItems = merged.values.toList()
        val clusterNames = linkedSetOf<String>()
        exactSummary?.clusterNames?.forEach { clusterNames.add(it) }
        matchedItems.forEach { item ->
            val cname = item.categoryId?.let { categoriesById[it]?.name }
                ?: item.categoryName?.trim()?.takeIf { it.isNotEmpty() }
            if (!cname.isNullOrBlank()) clusterNames.add(cname)
        }

        // Compute top co-occurring entities across direct matches
        val coCounts = LinkedHashMap<String, Int>()
        val coDisplay = HashMap<String, String>()
        val basis = if (directEntityMatches.isNotEmpty()) directEntityMatches else matchedItems
        basis.forEach { item ->
            item.entities.forEach { raw ->
                val k = normalizeKey(raw)
                if (k.isNotEmpty() && k != canonicalKey) {
                    coCounts[k] = (coCounts[k] ?: 0) + 1
                    coDisplay.putIfAbsent(k, cleanSurfaceLabel(raw))
                }
            }
        }
        val coOccurring = coCounts.entries
            .sortedByDescending { it.value }
            .take(5)
            .map { coDisplay[it.key] ?: it.key }

        return EntityBrowseResult(
            canonicalName = canonicalName,
            totalMentions = maxOf(exactSummary?.count ?: 0, directEntityMatches.size),
            spansClusters = clusterNames.toList(),
            coOccurringEntities = coOccurring,
            matches = matchedItems.take(limit)
        )
    }

    private fun pickBestDisplayName(
        key: String,
        surfaceCounts: Map<String, Int>
    ): String {
        if (surfaceCounts.isEmpty()) return key
        return surfaceCounts.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenByDescending { hasMixedOrTitleCase(it.key) }
                    .thenByDescending { it.key.any { ch -> ch.isUpperCase() } }
                    .thenBy { it.key.length }
            )
            .first()
            .key
    }

    private fun hasMixedOrTitleCase(label: String): Boolean {
        val hasUpper = label.any { it.isUpperCase() }
        val hasLower = label.any { it.isLowerCase() }
        return hasUpper && hasLower
    }
}
