package com.example.ai.agent

import com.example.ai.CorpusNeighborhoodEngine
import com.example.ai.EntityIndexEngine
import com.example.ai.HybridMemoryRetriever
import com.example.ai.LocalMemoryRetriever
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Executes local on-device corpus tools requested by Gemini function calling.
 */
internal object ChatToolRegistry {

    suspend fun executeLocalTool(
        call: FunctionCallPart,
        archive: List<MemoryItem>,
        projects: List<ProjectLens>,
        smartCategories: List<SmartCategory> = emptyList(),
        itemVectors: Map<String, FloatArray> = emptyMap(),
        embedQuery: suspend (String) -> FloatArray? = { null },
        refTable: MutableList<MemoryItem>,
        accessedItemIds: MutableSet<String>,
        onToolActivity: suspend (String) -> Unit
    ): FunctionResponsePart {
        val responseJson: JsonObject = when (call.name) {
            "semantic_search_archive", "search_archive" ->
                handleSemanticSearch(call, archive, itemVectors, embedQuery, refTable, onToolActivity)

            "browse_category" ->
                handleBrowseCategory(call, archive, smartCategories, itemVectors, embedQuery, refTable, onToolActivity)

            "browse_intent" ->
                handleBrowseIntent(call, archive, refTable, onToolActivity)

            "browse_concept" ->
                handleBrowseConcept(call, archive, itemVectors, embedQuery, refTable, onToolActivity)

            "browse_entity" ->
                handleBrowseEntity(call, archive, smartCategories, itemVectors, embedQuery, refTable, onToolActivity)

            "find_similar_items" ->
                handleFindSimilarItems(call, archive, smartCategories, itemVectors, refTable, accessedItemIds, onToolActivity)

            "browse_timeline" ->
                handleBrowseTimeline(call, archive, refTable, onToolActivity)

            "read_full_memory" ->
                handleReadFullMemory(call, archive, refTable, accessedItemIds, onToolActivity)

            "inspect_project" ->
                handleInspectProject(call, archive, projects, onToolActivity)

            else -> buildJsonObject {
                put("error", "Unknown tool: ${call.name}")
            }
        }

        return FunctionResponsePart(
            name = call.name,
            response = responseJson,
            id = call.id
        )
    }

    private suspend fun handleSemanticSearch(
        call: FunctionCallPart,
        archive: List<MemoryItem>,
        itemVectors: Map<String, FloatArray>,
        embedQuery: suspend (String) -> FloatArray?,
        refTable: MutableList<MemoryItem>,
        onToolActivity: suspend (String) -> Unit
    ): JsonObject {
        val query = call.args["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val limit = (call.args["limit"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 12)
        onToolActivity("Searching by meaning for \"$query\"...")
        val matches = if (query.isBlank()) {
            emptyList()
        } else {
            val qVec = if (itemVectors.isNotEmpty()) embedQuery(query) else null
            HybridMemoryRetriever.hybridSearch(
                query = query,
                archive = archive,
                queryVector = qVec,
                itemVectors = itemVectors,
                minCosineForSemanticOnly = 0.20f,
                maxResults = limit
            ).map { it.item }
        }
        return buildJsonObject {
            put("query", query)
            put("count", matches.size)
            put("matches", buildMatchArray(matches, query, refTable))
        }
    }

    private suspend fun handleBrowseCategory(
        call: FunctionCallPart,
        archive: List<MemoryItem>,
        smartCategories: List<SmartCategory>,
        itemVectors: Map<String, FloatArray>,
        embedQuery: suspend (String) -> FloatArray?,
        refTable: MutableList<MemoryItem>,
        onToolActivity: suspend (String) -> Unit
    ): JsonObject {
        val category = call.args["category"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val limit = (call.args["limit"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 12)
        onToolActivity("Browsing cluster \"$category\"...")
        val qVec = if (category.isNotBlank() && itemVectors.isNotEmpty()) embedQuery(category) else null
        val matches = HybridMemoryRetriever.browseByCategory(
            categoryQuery = category,
            archive = archive,
            smartCategories = smartCategories,
            queryVector = qVec,
            itemVectors = itemVectors,
            limit = limit
        )
        return buildJsonObject {
            put("category", category)
            put("count", matches.size)
            put("matches", buildMatchArray(matches, category, refTable))
        }
    }

    private suspend fun handleBrowseIntent(
        call: FunctionCallPart,
        archive: List<MemoryItem>,
        refTable: MutableList<MemoryItem>,
        onToolActivity: suspend (String) -> Unit
    ): JsonObject {
        val intent = call.args["intent"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val limit = (call.args["limit"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 12)
        val resolvedIntent = HybridMemoryRetriever.resolveIntentQuery(intent)
        onToolActivity("Filtering ${resolvedIntent?.label ?: intent} memories...")
        val matches = HybridMemoryRetriever.browseByIntent(
            intentQuery = intent,
            archive = archive,
            limit = limit
        )
        return buildJsonObject {
            put("intent", resolvedIntent?.label ?: intent)
            put("count", matches.size)
            put("matches", buildMatchArray(matches, intent, refTable))
        }
    }

    private suspend fun handleBrowseConcept(
        call: FunctionCallPart,
        archive: List<MemoryItem>,
        itemVectors: Map<String, FloatArray>,
        embedQuery: suspend (String) -> FloatArray?,
        refTable: MutableList<MemoryItem>,
        onToolActivity: suspend (String) -> Unit
    ): JsonObject {
        val concept = call.args["concept"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val limit = (call.args["limit"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 12)
        onToolActivity("Browsing concept \"$concept\"...")
        val qVec = if (concept.isNotBlank() && itemVectors.isNotEmpty()) embedQuery(concept) else null
        val matches = HybridMemoryRetriever.browseByConcept(
            concept = concept,
            archive = archive,
            queryVector = qVec,
            itemVectors = itemVectors,
            limit = limit
        )
        return buildJsonObject {
            put("concept", concept)
            put("count", matches.size)
            put("matches", buildMatchArray(matches, concept, refTable))
        }
    }

    private suspend fun handleBrowseEntity(
        call: FunctionCallPart,
        archive: List<MemoryItem>,
        smartCategories: List<SmartCategory>,
        itemVectors: Map<String, FloatArray>,
        embedQuery: suspend (String) -> FloatArray?,
        refTable: MutableList<MemoryItem>,
        onToolActivity: suspend (String) -> Unit
    ): JsonObject {
        val entity = call.args["entity"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val limit = (call.args["limit"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 12)
        onToolActivity("Tracing \"$entity\" across your world...")
        val qVec = if (entity.isNotBlank() && itemVectors.isNotEmpty()) embedQuery(entity) else null
        val categoriesById = smartCategories.associateBy { it.id }
        val res = EntityIndexEngine.browseEntityForAgent(
            entityQuery = entity,
            archive = archive,
            categoriesById = categoriesById,
            queryVector = qVec,
            itemVectors = itemVectors,
            limit = limit
        )
        return buildJsonObject {
            put("entity", res.canonicalName.ifBlank { entity })
            put("total_mentions", res.totalMentions)
            if (res.spansClusters.isNotEmpty()) {
                put("spans_clusters", res.spansClusters.joinToString(", "))
            }
            if (res.coOccurringEntities.isNotEmpty()) {
                put("co_occurring_entities", res.coOccurringEntities.joinToString(", "))
            }
            put("count", res.matches.size)
            put("matches", buildMatchArray(res.matches, res.canonicalName.ifBlank { entity }, refTable))
        }
    }

    private suspend fun handleFindSimilarItems(
        call: FunctionCallPart,
        archive: List<MemoryItem>,
        smartCategories: List<SmartCategory>,
        itemVectors: Map<String, FloatArray>,
        refTable: MutableList<MemoryItem>,
        accessedItemIds: MutableSet<String>,
        onToolActivity: suspend (String) -> Unit
    ): JsonObject {
        val ref = call.args["ref"]?.jsonPrimitive?.intOrNull
        val titleQuery = call.args["title_query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val mode = call.args["mode"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase() ?: "all"
        val limit = (call.args["limit"]?.jsonPrimitive?.intOrNull ?: 6).coerceIn(1, 8)

        val sourceItem = when {
            ref != null && ref > 0 -> refTable.getOrNull(ref - 1)
            titleQuery.isNotBlank() -> refTable.firstOrNull {
                it.title.contains(titleQuery, ignoreCase = true)
            } ?: archive.firstOrNull {
                it.title.contains(titleQuery, ignoreCase = true)
            }
            else -> null
        }

        if (sourceItem == null) {
            onToolActivity("Looking up neighboring memories...")
            return buildJsonObject {
                put("error", "Could not resolve source memory from ref=$ref or title_query=\"$titleQuery\".")
            }
        }

        val sourceRef = registerRef(sourceItem, refTable)
        accessedItemIds.add(sourceItem.id)
        onToolActivity("Finding echoes of \"${sourceItem.title.take(32)}\"...")
        val categoriesById = smartCategories.associateBy { it.id }
        val neighborhood = CorpusNeighborhoodEngine.computeForItem(
            source = sourceItem,
            archive = archive,
            itemVectors = itemVectors,
            excludedIds = emptySet(),
            categoriesById = categoriesById,
            maxDuplicates = 2,
            maxRelated = limit,
            maxEchoes = limit
        )
        val selectedNeighbors = when (mode) {
            "similar" -> (neighborhood.duplicates + neighborhood.related).take(limit)
            "cross_domain" -> neighborhood.echoes.take(limit)
            else -> (neighborhood.echoes.take(3) + neighborhood.related + neighborhood.duplicates)
                .distinctBy { it.item.id }
                .take(limit)
        }
        val neighborsJson = buildJsonArray {
            selectedNeighbors.forEach { neighbor ->
                val nRef = registerRef(neighbor.item, refTable)
                add(
                    buildJsonObject {
                        put("ref", nRef)
                        put("title", neighbor.item.title)
                        put("tier", neighbor.tier.name.lowercase())
                        put("saved", GroundingContextBuilder.formatEraWithMonth(neighbor.item.createdAt))
                        if (!neighbor.item.categoryName.isNullOrBlank()) {
                            put("cluster", neighbor.item.categoryName)
                        }
                        put("why_related", neighbor.rationale)
                        if (neighbor.item.aiSummary.isNotBlank()) {
                            put("summary", neighbor.item.aiSummary.take(220))
                        }
                    }
                )
            }
        }
        return buildJsonObject {
            put("source_ref", sourceRef)
            put("source_title", sourceItem.title)
            put("mode", mode)
            put("is_lexical_fallback", neighborhood.isDegradedLexical)
            put("count", selectedNeighbors.size)
            put("neighbors", neighborsJson)
        }
    }

    private suspend fun handleBrowseTimeline(
        call: FunctionCallPart,
        archive: List<MemoryItem>,
        refTable: MutableList<MemoryItem>,
        onToolActivity: suspend (String) -> Unit
    ): JsonObject {
        val eraQuery = call.args["era_query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val limit = (call.args["limit"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 12)
        onToolActivity("Browsing timeline \"$eraQuery\"...")
        val matches = HybridMemoryRetriever.browseByTimeline(
            eraQuery = eraQuery,
            archive = archive,
            limit = limit
        )
        return buildJsonObject {
            put("era_query", eraQuery)
            put("count", matches.size)
            put("matches", buildMatchArray(matches, eraQuery, refTable))
        }
    }

    private suspend fun handleReadFullMemory(
        call: FunctionCallPart,
        archive: List<MemoryItem>,
        refTable: MutableList<MemoryItem>,
        accessedItemIds: MutableSet<String>,
        onToolActivity: suspend (String) -> Unit
    ): JsonObject {
        val ref = call.args["ref"]?.jsonPrimitive?.intOrNull ?: -1
        val item = refTable.getOrNull(ref - 1)
        if (item == null) {
            onToolActivity("Checking memory Ref $ref...")
            return buildJsonObject {
                put("error", "No memory found at Ref $ref.")
            }
        }

        accessedItemIds.add(item.id)
        onToolActivity("Reading \"${item.title.take(36)}\"...")
        val byId = archive.associateBy { it.id }
        val linkedSummary = item.relatedItemIds.mapIndexedNotNull { idx, targetId ->
            val target = byId[targetId] ?: return@mapIndexedNotNull null
            val targetRef = registerRef(target, refTable)
            val bridge = item.relatedBridges.getOrNull(idx)?.takeIf { it.isNotBlank() }
            if (bridge != null) "[Ref $targetRef] ${target.title} ($bridge)" else "[Ref $targetRef] ${target.title}"
        }
        return buildJsonObject {
            put("ref", ref)
            put("title", item.title)
            put("type", item.type)
            put("saved", GroundingContextBuilder.formatEraWithMonth(item.createdAt))
            if (!item.rawUrl.isNullOrBlank()) put("url", item.rawUrl)
            if (!item.userWhisper.isNullOrBlank()) put("why_whisper", item.userWhisper)
            if (item.aiSummary.isNotBlank()) put("summary", item.aiSummary)
            if (!item.rawText.isNullOrBlank()) put("full_text", item.rawText.take(4500))
            if (item.nuggets.isNotEmpty()) put("nuggets", item.nuggets.joinToString(" | "))
            if (item.concepts.isNotEmpty()) put("concepts", item.concepts.joinToString(", "))
            if (item.entities.isNotEmpty()) put("entities", item.entities.joinToString(", "))
            if (linkedSummary.isNotEmpty()) put("linked_memories", linkedSummary.joinToString("; "))
            if (!item.aestheticOrTone.isNullOrBlank()) put("vibe", item.aestheticOrTone)
        }
    }

    private suspend fun handleInspectProject(
        call: FunctionCallPart,
        archive: List<MemoryItem>,
        projects: List<ProjectLens>,
        onToolActivity: suspend (String) -> Unit
    ): JsonObject {
        val titleQuery = call.args["title_query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        onToolActivity("Inspecting project \"$titleQuery\"...")
        val project = projects.firstOrNull {
            it.title.contains(titleQuery, ignoreCase = true) ||
                it.subtitle.contains(titleQuery, ignoreCase = true)
        } ?: projects.firstOrNull()
        if (project == null) {
            return buildJsonObject { put("error", "No matching project found.") }
        }
        val byId = archive.associateBy { it.id }
        val pinnedTitles = project.pinnedItemIds.mapNotNull { byId[it]?.title }
        return buildJsonObject {
            put("title", project.title)
            put("status", project.status)
            put("subtitle", project.subtitle)
            put("brain_dump", project.brainDump.take(2500))
            put("notes", project.notes.takeLast(15).joinToString("\n- "))
            if (pinnedTitles.isNotEmpty()) {
                put("pinned_memories", pinnedTitles.joinToString(", "))
            }
        }
    }

    private fun buildMatchArray(
        items: List<MemoryItem>,
        snippetQuery: String,
        refTable: MutableList<MemoryItem>
    ): JsonArray = buildJsonArray {
        items.forEach { item ->
            val refNum = registerRef(item, refTable)
            add(
                buildJsonObject {
                    put("ref", refNum)
                    put("title", item.title)
                    put("type", item.type)
                    put("saved", GroundingContextBuilder.formatEraWithMonth(item.createdAt))
                    if (!item.categoryName.isNullOrBlank()) put("cluster", item.categoryName)
                    item.intentEnum()?.let { put("intent", it.label) }
                    if (!item.userWhisper.isNullOrBlank()) put("why_whisper", item.userWhisper)
                    if (item.aiSummary.isNotBlank()) put("summary", item.aiSummary.take(260))
                    val snippet = LocalMemoryRetriever.extractRelevantSnippet(item.rawText, snippetQuery, 220)
                    if (!snippet.isNullOrBlank()) put("excerpt", snippet)
                    if (item.concepts.isNotEmpty()) put("concepts", item.concepts.take(5).joinToString(", "))
                }
            )
        }
    }

    private fun registerRef(item: MemoryItem, refTable: MutableList<MemoryItem>): Int {
        val existingIndex = refTable.indexOfFirst { it.id == item.id }
        if (existingIndex >= 0) return existingIndex + 1
        refTable.add(item)
        return refTable.size
    }
}
