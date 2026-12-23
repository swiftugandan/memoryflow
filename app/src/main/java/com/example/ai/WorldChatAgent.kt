package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.data.WorldChatMessage
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Locale

private const val CHAT_AGENT_TAG = "WorldChatAgent"
private const val CHAT_PRIMARY_MODEL = "gemini-4-hydrogen"
private const val CHAT_FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val CHAT_PRIMARY_TIMEOUT_MS = 25_000L
private const val CHAT_FALLBACK_TIMEOUT_MS = 35_000L
private const val MAX_TOOL_HOPS = 3
private const val INITIAL_CHAT_CANDIDATES = 36
private const val DIGEST_CHAR_BUDGET = 18_000
private const val HISTORY_CHAR_BUDGET = 6_500

private val CHAT_TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val CHAT_NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val CHAT_TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

private val SOURCES_TRAILER_REGEX = Regex(
    """\[\[\s*SOURCES\s*:\s*([^\]]*)\]\]""",
    RegexOption.IGNORE_CASE
)
private val IDEA_TRAILER_REGEX = Regex(
    """\[\[\s*IDEA\s*:\s*([^\]]*)\]\]""",
    RegexOption.IGNORE_CASE
)
private val PARTIAL_TRAILER_SUFFIX_REGEX = Regex(
    """\n*\[\[(?:SOURCES|IDEA)?[^\]]*$""",
    RegexOption.IGNORE_CASE
)

sealed interface WorldChatEvent {
    data class GroundedContext(
        val candidateCount: Int,
        val anchorCount: Int,
        val totalArchiveCount: Int = candidateCount
    ) : WorldChatEvent
    data class Status(val label: String) : WorldChatEvent
    data class ToolActivity(val toolName: String, val summary: String) : WorldChatEvent
    data class TextDelta(val visibleText: String) : WorldChatEvent
    data class Completed(val reply: WorldChatReply) : WorldChatEvent
}

/**
 * Pro-grade streaming, multi-turn, native-tool-using chat engine for Talk to Your World.
 *
 * Key architectural pillars:
 * - True token-by-token streaming via `startChat(history)` + `sendMessageStream()` (no fragile JSON wrapper).
 * - Sticky thread anchors: memories cited in recent turns stay pinned in context for coherent follow-ups.
 * - Native Gemini Function Calling (`search_archive`, `read_full_memory`, `inspect_project`) capped at 2 hops.
 * - Split-timeout failover from `gemini-4-hydrogen` (LOW) to `gemini-3.5-flash-lite` (MINIMAL).
 * - Live trailer stripping + deterministic `CitationFormatter` cleanup so prose never leaks raw IDs.
 */
class WorldChatAgent {

    private val semanticSearchArchiveDeclaration = FunctionDeclaration(
        name = "semantic_search_archive",
        description = "Search the user's entire MemoryFlow corpus by meaning and keywords (hybrid vector + lexical search) for saved links, notes, Keep notes, or images not in the pre-loaded digest.",
        parameters = mapOf(
            "query" to Schema.string("Concept, theme, metaphor, person, or keywords to search by meaning"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val browseConceptDeclaration = FunctionDeclaration(
        name = "browse_concept",
        description = "Browse memories belonging to a specific theme or concept spotted in the Archive World Map.",
        parameters = mapOf(
            "concept" to Schema.string("Theme or concept name from the Archive World Map"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val browseTimelineDeclaration = FunctionDeclaration(
        name = "browse_timeline",
        description = "Browse memories from a specific time period or era across the entire archive (e.g. '2024', 'oldest', 'last month', 'Mar 2025').",
        parameters = mapOf(
            "era_query" to Schema.string("Year, month/year, 'oldest', 'recent', 'last month', or 'last year'"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val readFullMemoryDeclaration = FunctionDeclaration(
        name = "read_full_memory",
        description = "Read the full raw text, all nuggets, Why Whisper, and URL of a specific archive item by its Ref number when the short digest summary isn't detailed enough.",
        parameters = mapOf(
            "ref" to Schema.integer("1-based Ref number of the memory from the archive digest or tool results")
        )
    )

    private val inspectProjectDeclaration = FunctionDeclaration(
        name = "inspect_project",
        description = "Read a Project Lens's full brain dump, all evolving notes, and pinned memory titles.",
        parameters = mapOf(
            "title_query" to Schema.string("Part of the project's title to inspect")
        )
    )

    private val browseCategoryDeclaration = FunctionDeclaration(
        name = "browse_category",
        description = "Browse memories organized into a specific emergent Smart Cluster / Category spotted in the Archive World Map.",
        parameters = mapOf(
            "category" to Schema.string("Smart Category / Cluster name from the Archive World Map"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val browseIntentDeclaration = FunctionDeclaration(
        name = "browse_intent",
        description = "Filter memories by functional intent type: inspiration, reference, idea, action (tasks/to-dos), or reflection.",
        parameters = mapOf(
            "intent" to Schema.string("Intent type: inspiration, reference, idea, action, or reflection"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val browseEntityDeclaration = FunctionDeclaration(
        name = "browse_entity",
        description = "Trace a specific person, book, brand, place, or tool across the entire archive, returning matching memories, which Smart Clusters it spans, and co-occurring entities.",
        parameters = mapOf(
            "entity" to Schema.string("Person, book, brand, place, or tool name to trace"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val findSimilarItemsDeclaration = FunctionDeclaration(
        name = "find_similar_items",
        description = "Walk the on-device semantic neighborhood graph from a memory (by Ref number or title) to find closely related saves, near-duplicates, or cross-domain echoes in other clusters.",
        parameters = mapOf(
            "ref" to Schema.integer("1-based Ref number of the source memory from the digest or tool results"),
            "title_query" to Schema.string("Part of the source memory's title if Ref number is unknown"),
            "mode" to Schema.string("Filter mode: 'similar' (closely related/duplicates), 'cross_domain' (echoes in other clusters/eras), or 'all'"),
            "limit" to Schema.integer("Max neighbors to return (1 to 8)")
        ),
        optionalParameters = listOf("ref", "title_query", "mode", "limit")
    )

    private val agentTools = listOf(
        Tool.functionDeclarations(
            listOf(
                semanticSearchArchiveDeclaration,
                browseCategoryDeclaration,
                browseIntentDeclaration,
                browseConceptDeclaration,
                browseEntityDeclaration,
                findSimilarItemsDeclaration,
                browseTimelineDeclaration,
                readFullMemoryDeclaration,
                inspectProjectDeclaration
            )
        )
    )

    private fun createChatModel(
        modelName: String,
        thinkingLevel: ThinkingLevel,
        systemInstructionText: String,
        enableTools: Boolean
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            maxOutputTokens = 4096
            thinkingConfig = thinkingConfig {
                this.thinkingLevel = thinkingLevel
            }
        },
        tools = if (enableTools) agentTools else null,
        systemInstruction = content { text(systemInstructionText) }
    )

    fun streamAskWorld(
        question: String,
        archive: List<MemoryItem>,
        projects: List<ProjectLens>,
        threadHistory: List<WorldChatMessage>,
        smartCategories: List<SmartCategory> = emptyList(),
        itemVectors: Map<String, FloatArray> = emptyMap(),
        embedQuery: suspend (String) -> FloatArray? = { null },
        attachedBitmap: Bitmap? = null,
        seedItemIds: List<String> = emptyList()
    ): Flow<WorldChatEvent> = flow {
        val allItemsById = archive.associateBy { it.id }

        // 1. Collect explicit Turn-0 seed anchors first, then sticky cited memories from recent turns
        val historyAnchors = threadHistory
            .asReversed()
            .flatMap { it.citedItemIds }
        val recentAnchors = (seedItemIds + historyAnchors)
            .distinct()
            .filter { it in allItemsById }
            .take(5)

        val recentContextText = threadHistory
            .takeLast(4)
            .joinToString(" ") { CitationFormatter.cleanProse(it.text, allItemsById).take(200) }

        val combinedQuery = "$question $recentContextText".trim()
        val queryVector = if (itemVectors.isNotEmpty()) embedQuery(combinedQuery) else null

        val initialCandidates = HybridMemoryRetriever.selectForChat(
            queryText = combinedQuery,
            archive = archive,
            queryVector = queryVector,
            itemVectors = itemVectors,
            anchoredItemIds = recentAnchors,
            maxResults = INITIAL_CHAT_CANDIDATES
        )

        val semanticMode = queryVector != null && itemVectors.isNotEmpty()
        emit(
            WorldChatEvent.GroundedContext(
                candidateCount = initialCandidates.size,
                anchorCount = recentAnchors.size,
                totalArchiveCount = archive.size
            )
        )
        emit(
            WorldChatEvent.Status(
                if (semanticMode) {
                    "Semantically searching ${archive.size} memories..."
                } else {
                    "Scanning ${archive.size} memories..."
                }
            )
        )

        // Mutable session ref table so agent tools can append new [Ref N] entries dynamically
        val refTable = initialCandidates.toMutableList()
        val accessedItemIds = linkedSetOf<String>()

        val worldMap = HybridMemoryRetriever.buildArchiveWorldMap(archive)
        val systemInstruction = buildSystemPrompt(
            initialCandidates = initialCandidates,
            projects = projects,
            smartCategories = smartCategories,
            queryText = combinedQuery,
            totalArchiveSize = archive.size,
            worldMap = worldMap
        )

        val nativeHistory = buildMultiTurnHistory(
            threadHistory = threadHistory,
            currentQuestion = question,
            allItemsById = allItemsById
        )

        // Attempt 1: Primary flagship model (gemini-4-hydrogen, LOW thinking) with native AgentX tools
        var finalRawText: String? = null
        var primaryError: Exception? = null
        try {
            val primaryModel = createChatModel(
                modelName = CHAT_PRIMARY_MODEL,
                thinkingLevel = ThinkingLevel.LOW,
                systemInstructionText = systemInstruction,
                enableTools = archive.isNotEmpty() || projects.isNotEmpty()
            )
            finalRawText = runAgenticStreamAttempt(
                model = primaryModel,
                history = nativeHistory,
                userPrompt = question,
                attachedBitmap = attachedBitmap,
                archive = archive,
                projects = projects,
                smartCategories = smartCategories,
                itemVectors = itemVectors,
                embedQuery = embedQuery,
                refTable = refTable,
                accessedItemIds = accessedItemIds,
                anchorCount = recentAnchors.size,
                timeoutMs = CHAT_PRIMARY_TIMEOUT_MS,
                onEvent = { emit(it) }
            )
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(CHAT_AGENT_TAG, "Primary chat model timed out after ${CHAT_PRIMARY_TIMEOUT_MS}ms; failing over.", e)
            primaryError = e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isFailoverEligible(e)) {
                Log.e(CHAT_AGENT_TAG, "Primary chat model failed with non-transient error", e)
                throw e
            }
            Log.w(CHAT_AGENT_TAG, "Primary chat model failed (${e::class.simpleName}: ${e.message}); failing over.", e)
            primaryError = e
        }

        // Attempt 2: Fast, ultra-reliable tool-free failover (gemini-3.5-flash-lite, MINIMAL thinking)
        if (finalRawText.isNullOrBlank()) {
            emit(WorldChatEvent.Status("Switching to fast synthesis..."))
            val fallbackModel = createChatModel(
                modelName = CHAT_FALLBACK_MODEL,
                thinkingLevel = ThinkingLevel.MINIMAL,
                systemInstructionText = systemInstruction,
                enableTools = false
            )
            finalRawText = runDirectStreamAttempt(
                model = fallbackModel,
                history = nativeHistory,
                userPrompt = question,
                attachedBitmap = attachedBitmap,
                timeoutMs = CHAT_FALLBACK_TIMEOUT_MS,
                onEvent = { emit(it) }
            )
            if (finalRawText.isBlank()) {
                throw primaryError ?: IllegalStateException("Model returned an empty response.")
            }
        }

        val parsed = parseFinalReply(
            rawText = finalRawText,
            refTable = refTable,
            allItemsById = allItemsById,
            accessedItemIds = accessedItemIds
        )
        emit(WorldChatEvent.Completed(parsed))
    }

    private suspend fun runAgenticStreamAttempt(
        model: GenerativeModel,
        history: List<Content>,
        userPrompt: String,
        attachedBitmap: Bitmap?,
        archive: List<MemoryItem>,
        projects: List<ProjectLens>,
        smartCategories: List<SmartCategory>,
        itemVectors: Map<String, FloatArray>,
        embedQuery: suspend (String) -> FloatArray?,
        refTable: MutableList<MemoryItem>,
        accessedItemIds: MutableSet<String>,
        anchorCount: Int,
        timeoutMs: Long,
        onEvent: suspend (WorldChatEvent) -> Unit
    ): String {
        val chat = model.startChat(history = history)
        val accumulated = StringBuilder()
        var nextInput: Content = content("user") {
            if (attachedBitmap != null) image(attachedBitmap)
            text(userPrompt)
        }

        for (hop in 0..MAX_TOOL_HOPS) {
            val pendingCalls = mutableListOf<FunctionCallPart>()
            withTimeout(timeoutMs) {
                chat.sendMessageStream(nextInput).collect { chunk ->
                    val calls = chunk.functionCalls
                    if (calls.isNotEmpty()) {
                        pendingCalls.addAll(calls)
                    }
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        val visible = stripStreamingTrailer(accumulated.toString())
                        if (visible.isNotEmpty()) {
                            onEvent(WorldChatEvent.TextDelta(visible))
                        }
                    }
                }
            }

            if (pendingCalls.isEmpty() || hop == MAX_TOOL_HOPS) {
                break
            }

            val prevRefCount = refTable.size
            val responseParts = pendingCalls.map { call ->
                executeLocalTool(
                    call = call,
                    archive = archive,
                    projects = projects,
                    smartCategories = smartCategories,
                    itemVectors = itemVectors,
                    embedQuery = embedQuery,
                    refTable = refTable,
                    accessedItemIds = accessedItemIds,
                    onToolActivity = { summary ->
                        onEvent(WorldChatEvent.ToolActivity(call.name, summary))
                    }
                )
            }
            if (refTable.size > prevRefCount) {
                onEvent(
                    WorldChatEvent.GroundedContext(
                        candidateCount = refTable.size,
                        anchorCount = anchorCount,
                        totalArchiveCount = archive.size
                    )
                )
            }
            onEvent(WorldChatEvent.Status("Synthesizing findings..."))
            nextInput = content("function") {
                responseParts.forEach { part(it) }
            }
        }

        val result = accumulated.toString().trim()
        if (result.isBlank()) {
            throw IllegalStateException("Model returned an empty chat response.")
        }
        return result
    }

    private suspend fun runDirectStreamAttempt(
        model: GenerativeModel,
        history: List<Content>,
        userPrompt: String,
        attachedBitmap: Bitmap?,
        timeoutMs: Long,
        onEvent: suspend (WorldChatEvent) -> Unit
    ): String = withTimeout(timeoutMs) {
        val chat = model.startChat(history = history)
        val accumulated = StringBuilder()
        val inputContent = content("user") {
            if (attachedBitmap != null) image(attachedBitmap)
            text(userPrompt)
        }
        chat.sendMessageStream(inputContent).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                accumulated.append(delta)
                val visible = stripStreamingTrailer(accumulated.toString())
                if (visible.isNotEmpty()) {
                    onEvent(WorldChatEvent.TextDelta(visible))
                }
            }
        }
        accumulated.toString().trim()
    }

    internal suspend fun executeLocalTool(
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
        fun buildMatchArray(items: List<MemoryItem>, snippetQuery: String): JsonArray = buildJsonArray {
            items.forEach { item ->
                val refNum = registerRef(item, refTable)
                add(
                    buildJsonObject {
                        put("ref", refNum)
                        put("title", item.title)
                        put("type", item.type)
                        put("saved", formatEraWithMonth(item.createdAt))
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

        val responseJson: JsonObject = when (call.name) {
            "semantic_search_archive", "search_archive" -> {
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
                buildJsonObject {
                    put("query", query)
                    put("count", matches.size)
                    put("matches", buildMatchArray(matches, query))
                }
            }

            "browse_category" -> {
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
                buildJsonObject {
                    put("category", category)
                    put("count", matches.size)
                    put("matches", buildMatchArray(matches, category))
                }
            }

            "browse_intent" -> {
                val intent = call.args["intent"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val limit = (call.args["limit"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 12)
                val resolvedIntent = HybridMemoryRetriever.resolveIntentQuery(intent)
                onToolActivity("Filtering ${resolvedIntent?.label ?: intent} memories...")
                val matches = HybridMemoryRetriever.browseByIntent(
                    intentQuery = intent,
                    archive = archive,
                    limit = limit
                )
                buildJsonObject {
                    put("intent", resolvedIntent?.label ?: intent)
                    put("count", matches.size)
                    put("matches", buildMatchArray(matches, intent))
                }
            }

            "browse_concept" -> {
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
                buildJsonObject {
                    put("concept", concept)
                    put("count", matches.size)
                    put("matches", buildMatchArray(matches, concept))
                }
            }

            "browse_entity" -> {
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
                buildJsonObject {
                    put("entity", res.canonicalName.ifBlank { entity })
                    put("total_mentions", res.totalMentions)
                    if (res.spansClusters.isNotEmpty()) {
                        put("spans_clusters", res.spansClusters.joinToString(", "))
                    }
                    if (res.coOccurringEntities.isNotEmpty()) {
                        put("co_occurring_entities", res.coOccurringEntities.joinToString(", "))
                    }
                    put("count", res.matches.size)
                    put("matches", buildMatchArray(res.matches, res.canonicalName.ifBlank { entity }))
                }
            }

            "find_similar_items" -> {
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
                    buildJsonObject {
                        put("error", "Could not resolve source memory from ref=$ref or title_query=\"$titleQuery\".")
                    }
                } else {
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
                                    put("saved", formatEraWithMonth(neighbor.item.createdAt))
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
                    buildJsonObject {
                        put("source_ref", sourceRef)
                        put("source_title", sourceItem.title)
                        put("mode", mode)
                        put("is_lexical_fallback", neighborhood.isDegradedLexical)
                        put("count", selectedNeighbors.size)
                        put("neighbors", neighborsJson)
                    }
                }
            }

            "browse_timeline" -> {
                val eraQuery = call.args["era_query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val limit = (call.args["limit"]?.jsonPrimitive?.intOrNull ?: 8).coerceIn(1, 12)
                onToolActivity("Browsing timeline \"$eraQuery\"...")
                val matches = HybridMemoryRetriever.browseByTimeline(
                    eraQuery = eraQuery,
                    archive = archive,
                    limit = limit
                )
                buildJsonObject {
                    put("era_query", eraQuery)
                    put("count", matches.size)
                    put("matches", buildMatchArray(matches, eraQuery))
                }
            }

            "read_full_memory" -> {
                val ref = call.args["ref"]?.jsonPrimitive?.intOrNull ?: -1
                val item = refTable.getOrNull(ref - 1)
                if (item == null) {
                    onToolActivity("Checking memory Ref $ref...")
                    buildJsonObject {
                        put("error", "No memory found at Ref $ref.")
                    }
                } else {
                    accessedItemIds.add(item.id)
                    onToolActivity("Reading \"${item.title.take(36)}\"...")
                    val byId = archive.associateBy { it.id }
                    val linkedSummary = item.relatedItemIds.mapIndexedNotNull { idx, targetId ->
                        val target = byId[targetId] ?: return@mapIndexedNotNull null
                        val targetRef = registerRef(target, refTable)
                        val bridge = item.relatedBridges.getOrNull(idx)?.takeIf { it.isNotBlank() }
                        if (bridge != null) "[Ref $targetRef] ${target.title} ($bridge)" else "[Ref $targetRef] ${target.title}"
                    }
                    buildJsonObject {
                        put("ref", ref)
                        put("title", item.title)
                        put("type", item.type)
                        put("saved", formatEraWithMonth(item.createdAt))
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
            }

            "inspect_project" -> {
                val titleQuery = call.args["title_query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                onToolActivity("Inspecting project \"$titleQuery\"...")
                val project = projects.firstOrNull {
                    it.title.contains(titleQuery, ignoreCase = true) ||
                        it.subtitle.contains(titleQuery, ignoreCase = true)
                } ?: projects.firstOrNull()
                if (project == null) {
                    buildJsonObject { put("error", "No matching project found.") }
                } else {
                    val byId = archive.associateBy { it.id }
                    val pinnedTitles = project.pinnedItemIds.mapNotNull { byId[it]?.title }
                    buildJsonObject {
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
            }

            else -> {
                buildJsonObject {
                    put("error", "Unknown tool: ${call.name}")
                }
            }
        }

        return FunctionResponsePart(
            name = call.name,
            response = responseJson,
            id = call.id
        )
    }

    private fun registerRef(item: MemoryItem, refTable: MutableList<MemoryItem>): Int {
        val existingIndex = refTable.indexOfFirst { it.id == item.id }
        if (existingIndex >= 0) return existingIndex + 1
        refTable.add(item)
        return refTable.size
    }

    private fun isFailoverEligible(e: Exception): Boolean {
        if (e is RequestTimeoutException ||
            e is QuotaExceededException ||
            e is ResponseStoppedException ||
            e is IllegalStateException
        ) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || CHAT_NON_TRANSIENT_HTTP_REGEX.containsMatchIn(message)) {
                return false
            }
            return CHAT_TRANSIENT_HTTP_REGEX.containsMatchIn(message) ||
                CHAT_TRANSIENT_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private fun buildSystemPrompt(
        initialCandidates: List<MemoryItem>,
        projects: List<ProjectLens>,
        smartCategories: List<SmartCategory>,
        queryText: String,
        totalArchiveSize: Int,
        worldMap: String
    ): String {
        val digest = buildBudgetedArchiveDigest(initialCandidates, queryText)
        val projectBlock = if (projects.isNotEmpty()) {
            buildString {
                appendLine("\nActive Project Lenses:")
                projects.take(6).forEach { p ->
                    appendLine("- ${p.title} (${p.status}): ${p.subtitle.take(100)} | ${p.brainDump.take(140)}")
                }
            }
        } else {
            ""
        }
        val categoryBlock = if (smartCategories.isNotEmpty()) {
            buildString {
                appendLine("\nEmergent Smart Clusters:")
                smartCategories.take(12).forEach { c ->
                    appendLine("- ${c.name}: ${c.description.take(120)}")
                }
            }
        } else {
            ""
        }

        return """
            You are MemoryFlow's 'Talk to Your World' thinking partner. You know the user through the links, Keep notes, screenshots, quotes, and 'Why' Whispers they chose to keep (full corpus size: $totalArchiveSize memories).

            Quality & Grounding Rules:
            - Ground your answer directly in the user's actual saved items. Weave their human-readable titles, eras, nuggets, and 'Why' Whispers naturally into clear, scannable Markdown (use **bold** for titles or key concepts and short bullet lists when comparing multiple ideas).
            - NEVER write raw IDs, [id=...], [Ref 1], (Ref 2), or bracketed reference numbers anywhere in your prose. Always refer to items solely by their human-readable titles.
            - Connect dots across multiple saves instead of merely listing items one by one. If the archive has a genuine gap, say so candidly while synthesizing what IS there.
            - You have local full-corpus tools (`semantic_search_archive`, `browse_category`, `browse_intent`, `browse_concept`, `browse_entity`, `find_similar_items`, `browse_timeline`, `read_full_memory`, `inspect_project`) covering all $totalArchiveSize memories. The pre-loaded digest below holds the top ${initialCandidates.size} candidates; whenever the user asks about a specific person/book/tool/brand/place call `browse_entity`, whenever they ask what else connects to or echoes a memory call `find_similar_items` (use `mode="cross_domain"` for surprising cross-cluster echoes), and whenever they ask about a Smart Cluster, intent type, concept, or era not deeply represented in the digest, proactively call the relevant tool before answering. If the pre-loaded digest already answers a focused question completely, respond immediately.
            - On the VERY LAST LINE of your response, append a compact machine-readable source line with the 1-based Ref numbers you genuinely used (for example: `[[SOURCES: 1, 4]]`).
            - ONLY when proposing a concrete buildable project or creative experiment, also append a single final line: `[[IDEA: Crisp Short Title | Concrete 2-sentence mini-blueprint inspired by the saves | tag1, tag2, tag3]]`.

            Archive World Map (entire corpus overview):
            $worldMap
            $categoryBlock

            Pre-Loaded Semantic & Anchor Digest (${initialCandidates.size} of $totalArchiveSize memories):
            ${digest.ifBlank { "(Archive is currently empty)" }}
            $projectBlock
        """.trimIndent()
    }

    private fun buildBudgetedArchiveDigest(
        items: List<MemoryItem>,
        queryText: String
    ): String = buildString {
        items.forEachIndexed { idx, item ->
            val era = formatEraWithMonth(item.createdAt)
            val line = buildString {
                append("[Ref ${idx + 1}] (${item.type}, saved $era) \"${item.title}\"")
                if (!item.categoryName.isNullOrBlank()) append(" | Cluster: ${item.categoryName}")
                item.intentEnum()?.let { append(" | Intent: ${it.label}") }
                if (!item.userWhisper.isNullOrBlank()) append(" | Why: ${item.userWhisper.take(160)}")
                if (item.aiSummary.isNotBlank()) append(" | Summary: ${item.aiSummary.take(220)}")
                if (item.nuggets.isNotEmpty()) append(" | Nuggets: ${item.nuggets.take(2).joinToString("; ").take(200)}")
                val snippet = LocalMemoryRetriever.extractRelevantSnippet(item.rawText, queryText, 180)
                if (!snippet.isNullOrBlank() && !item.aiSummary.contains(snippet.take(40), ignoreCase = true)) {
                    append(" | Excerpt: $snippet")
                }
                if (!item.aestheticOrTone.isNullOrBlank()) append(" | Vibe: ${item.aestheticOrTone.take(80)}")
                if (item.concepts.isNotEmpty()) append(" | Concepts: ${item.concepts.take(5).joinToString(", ")}")
            }
            if (length + line.length + 1 <= DIGEST_CHAR_BUDGET) {
                appendLine(line)
            }
        }
    }

    private fun formatEraWithMonth(timestamp: Timestamp?): String {
        val date = timestamp?.toDate() ?: return "recently"
        val diffSec = ((System.currentTimeMillis() - date.time) / 1000L).coerceAtLeast(0L)
        val rel = when {
            diffSec < 3_600L -> "today"
            diffSec < 86_400L -> "${diffSec / 3_600L}h ago"
            diffSec < 604_800L -> "${diffSec / 86_400L}d ago"
            diffSec < 2_592_000L -> "${diffSec / 604_800L}w ago"
            diffSec < 31_536_000L -> "${diffSec / 2_592_000L}mo ago"
            else -> "${diffSec / 31_536_000L}y ago"
        }
        val monthYear = SimpleDateFormat("MMM yyyy", Locale.US).format(date)
        return "$rel, $monthYear"
    }

    companion object {

        /**
         * Builds valid alternating `user` / `model` Content history for `startChat(history)`:
         * - Filters out legacy snag messages.
         * - Removes a trailing duplicate of `currentQuestion` (prevents double-send on Retry).
         * - Guarantees history starts on `user`, alternates strictly, and ends on `model`.
         */
        internal fun buildMultiTurnHistory(
            threadHistory: List<WorldChatMessage>,
            currentQuestion: String,
            allItemsById: Map<String, MemoryItem>
        ): List<Content> {
            val cleaned = threadHistory
                .filter { msg ->
                    msg.text.isNotBlank() &&
                        !msg.text.startsWith("I hit a snag synthesizing") &&
                        (msg.role == "user" || msg.role == "model")
                }
                .toMutableList()

            // Drop trailing user message if it's the current prompt (e.g. on Retry or rapid snapshot arrival)
            val normalizedPrompt = currentQuestion.trim()
            while (cleaned.isNotEmpty() && cleaned.last().role == "user") {
                if (cleaned.last().text.trim().equals(normalizedPrompt, ignoreCase = true) || cleaned.last().role == "user") {
                    cleaned.removeAt(cleaned.lastIndex)
                }
            }

            // Keep recent turns and merge consecutive same-role messages so roles strictly alternate
            val normalizedTurns = mutableListOf<Pair<String, String>>()
            val recentSlice = cleaned.takeLast(10)
            recentSlice.forEachIndexed { idx, msg ->
                val isRecent = idx >= (recentSlice.size - 4).coerceAtLeast(0)
                val perTurnCap = if (isRecent) 1_400 else 600
                val text = CitationFormatter.cleanProse(msg.text, allItemsById).take(perTurnCap)
                if (text.isBlank()) return@forEachIndexed

                if (normalizedTurns.isEmpty()) {
                    if (msg.role == "user") {
                        normalizedTurns.add("user" to text)
                    }
                } else if (normalizedTurns.last().first == msg.role) {
                    val prev = normalizedTurns.removeAt(normalizedTurns.lastIndex)
                    normalizedTurns.add(prev.first to "${prev.second}\n\n$text".take(perTurnCap))
                } else {
                    normalizedTurns.add(msg.role to text)
                }
            }

            // History passed to startChat must end on "model" because next turn is "user"
            if (normalizedTurns.isNotEmpty() && normalizedTurns.last().first != "model") {
                normalizedTurns.removeAt(normalizedTurns.lastIndex)
            }

            // Enforce total history char budget from newest backwards
            val budgeted = ArrayDeque<Pair<String, String>>()
            var totalChars = 0
            var i = normalizedTurns.lastIndex
            while (i >= 1) {
                val modelTurn = normalizedTurns[i]
                val userTurn = normalizedTurns[i - 1]
                val pairChars = modelTurn.second.length + userTurn.second.length
                if (totalChars + pairChars > HISTORY_CHAR_BUDGET && budgeted.isNotEmpty()) break
                budgeted.addFirst(modelTurn)
                budgeted.addFirst(userTurn)
                totalChars += pairChars
                i -= 2
            }

            return budgeted.map { (role, text) ->
                content(role) { text(text) }
            }
        }

        /**
         * Strips complete or partially streamed `[[SOURCES:...]]` / `[[IDEA:...]]` trailers
         * so users never see raw machine tags flickering while tokens stream in.
         */
        internal fun stripStreamingTrailer(raw: String): String {
            if (raw.isEmpty()) return ""
            var cleaned = SOURCES_TRAILER_REGEX.replace(raw, "")
            cleaned = IDEA_TRAILER_REGEX.replace(cleaned, "")
            cleaned = PARTIAL_TRAILER_SUFFIX_REGEX.replace(cleaned, "")
            return cleaned.trimEnd()
        }

        /**
         * Extracts structured citations + optional Idea Card from the final streamed text,
         * merges with title-inferred and tool-accessed citations, and sanitizes all prose.
         */
        internal fun parseFinalReply(
            rawText: String,
            refTable: List<MemoryItem>,
            allItemsById: Map<String, MemoryItem>,
            accessedItemIds: Set<String> = emptySet()
        ): WorldChatReply {
            val citedIds = linkedSetOf<String>()

            // 1. Parse explicit [[SOURCES: 1, 3]] trailer
            SOURCES_TRAILER_REGEX.findAll(rawText).forEach { match ->
                val rawNums = match.groupValues.getOrNull(1).orEmpty()
                Regex("""\d+""").findAll(rawNums).forEach { numMatch ->
                    val refNum = numMatch.value.toIntOrNull()
                    if (refNum != null) {
                        refTable.getOrNull(refNum - 1)?.id?.let { citedIds.add(it) }
                    }
                }
            }

            // 2. Parse optional [[IDEA: Title | Body | tag1, tag2]] trailer
            var ideaTitle: String? = null
            var ideaBody: String? = null
            var ideaTags: List<String> = emptyList()
            IDEA_TRAILER_REGEX.find(rawText)?.let { match ->
                val parts = match.groupValues.getOrNull(1).orEmpty()
                    .split("|")
                    .map { it.trim() }
                if (parts.isNotEmpty() && parts[0].isNotBlank()) {
                    ideaTitle = CitationFormatter.cleanProse(parts[0], allItemsById).take(140)
                }
                if (parts.size >= 2 && parts[1].isNotBlank()) {
                    ideaBody = CitationFormatter.cleanProse(parts[1], allItemsById).take(1200)
                }
                if (parts.size >= 3 && parts[2].isNotBlank()) {
                    ideaTags = parts[2]
                        .split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .take(5)
                }
            }

            val stripped = stripStreamingTrailer(rawText)
            val cleanReply = CitationFormatter.cleanProse(stripped, allItemsById)

            // 3. Always include any refTable item whose title is clearly mentioned in the reply,
            //    or memories explicitly inspected via read_full_memory
            val lowerReply = cleanReply.lowercase()
            refTable.forEach { item ->
                if (citedIds.size < 6 && item.title.length >= 4 && lowerReply.contains(item.title.lowercase())) {
                    citedIds.add(item.id)
                }
            }
            accessedItemIds.forEach { id ->
                if (citedIds.size < 6 && id in allItemsById) {
                    citedIds.add(id)
                }
            }

            return WorldChatReply(
                reply = cleanReply.ifBlank { "Here is how your saved ideas connect to your question." },
                citedItemIds = citedIds.take(6),
                ideaTitle = ideaTitle?.takeIf { it.isNotBlank() },
                ideaBody = ideaBody?.takeIf { it.isNotBlank() },
                ideaTags = ideaTags
            )
        }
    }
}
