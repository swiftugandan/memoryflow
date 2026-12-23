package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.ai.agent.ChatToolDeclarations
import com.example.ai.agent.ChatToolRegistry
import com.example.ai.agent.GroundingContextBuilder
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.data.WorldChatMessage
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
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

private const val CHAT_AGENT_TAG = "WorldChatAgent"
private const val CHAT_PRIMARY_MODEL = "gemini-4-hydrogen"
private const val CHAT_FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val CHAT_PRIMARY_TIMEOUT_MS = 25_000L
private const val CHAT_FALLBACK_TIMEOUT_MS = 35_000L
private const val MAX_TOOL_HOPS = 3
private const val INITIAL_CHAT_CANDIDATES = 36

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
 * Streaming, multi-turn, native-tool-using chat engine for Talk to Your World.
 * Delegates tool declarations, tool execution, and prompt/citation assembly to `com.example.ai.agent`.
 */
class WorldChatAgent {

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
        tools = if (enableTools) ChatToolDeclarations.agentTools else null,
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

        val refTable = initialCandidates.toMutableList()
        val accessedItemIds = linkedSetOf<String>()

        val worldMap = HybridMemoryRetriever.buildArchiveWorldMap(archive)
        val systemInstruction = GroundingContextBuilder.buildSystemPrompt(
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
    ): FunctionResponsePart = ChatToolRegistry.executeLocalTool(
        call = call,
        archive = archive,
        projects = projects,
        smartCategories = smartCategories,
        itemVectors = itemVectors,
        embedQuery = embedQuery,
        refTable = refTable,
        accessedItemIds = accessedItemIds,
        onToolActivity = onToolActivity
    )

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

    companion object {

        internal fun buildMultiTurnHistory(
            threadHistory: List<WorldChatMessage>,
            currentQuestion: String,
            allItemsById: Map<String, MemoryItem>
        ): List<Content> = GroundingContextBuilder.buildMultiTurnHistory(
            threadHistory = threadHistory,
            currentQuestion = currentQuestion,
            allItemsById = allItemsById
        )

        internal fun stripStreamingTrailer(raw: String): String =
            GroundingContextBuilder.stripStreamingTrailer(raw)

        internal fun parseFinalReply(
            rawText: String,
            refTable: List<MemoryItem>,
            allItemsById: Map<String, MemoryItem>,
            accessedItemIds: Set<String> = emptySet()
        ): WorldChatReply = GroundingContextBuilder.parseFinalReply(
            rawText = rawText,
            refTable = refTable,
            allItemsById = allItemsById,
            accessedItemIds = accessedItemIds
        )
    }
}
