package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

private const val TAG = "MemoryAiService"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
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

data class EnrichedMemoryResult(
    val title: String,
    val summary: String,
    val aestheticOrTone: String?,
    val concepts: List<String>,
    val entities: List<String>,
    val nuggets: List<String>,
    val relatedItemIds: List<String>,
    val relatedBridges: List<String>,
    val transcript: String? = null,
    val categoryId: String? = null,
    val proposedNewCategoryName: String? = null,
    val intent: MemoryIntent? = null,
    val classificationConfidence: Double? = null,
    val matchedProjectId: String? = null,
    val projectBridgeReason: String? = null,
    val projectConfidence: Double? = null
)

data class KeepBatchInput(
    val itemId: String,
    val title: String,
    val body: String,
    val labels: List<String>
)

data class ProjectLensSynthesis(
    val synthesis: String,
    val matchedItemIds: List<String>,
    val matchedBridges: List<String>
)

data class CollisionProposal(
    val itemAId: String,
    val itemBId: String,
    val headline: String,
    val synthesis: String,
    val conceptTags: List<String>
)

data class WorldChatReply(
    val reply: String,
    val citedItemIds: List<String>,
    val ideaTitle: String?,
    val ideaBody: String?,
    val ideaTags: List<String>
)

class MemoryAiService {

    private fun isTransientOrSchemaFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException ||
            e is QuotaExceededException ||
            e is ResponseStoppedException ||
            e is JSONException ||
            e is IllegalStateException
        ) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun generateJsonWithFailover(
        systemPrompt: String,
        schema: Schema,
        input: Content,
        primaryThinking: ThinkingLevel = ThinkingLevel.LOW,
        fallbackThinking: ThinkingLevel = ThinkingLevel.MINIMAL,
        maxOutputTokens: Int = 4096,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS
    ): JSONObject {
        try {
            return withTimeout(primaryTimeoutMs) {
                val raw = streamJsonWithModel(
                    modelName = PRIMARY_MODEL,
                    thinkingLevel = primaryThinking,
                    maxOutputTokens = maxOutputTokens,
                    systemPrompt = systemPrompt,
                    schema = schema,
                    input = input
                )
                parseJsonSafely(raw)
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model ($PRIMARY_MODEL) timed out after ${primaryTimeoutMs}ms; failing over.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientOrSchemaFailure(e)) {
                Log.e(TAG, "Primary model ($PRIMARY_MODEL) failed with non-transient error", e)
                throw e
            }
            Log.w(TAG, "Primary model ($PRIMARY_MODEL) failed (${e::class.simpleName}: ${e.message}); failing over.", e)
        }

        return withTimeout(FALLBACK_TIMEOUT_MS) {
            val raw = streamJsonWithModel(
                modelName = FALLBACK_MODEL,
                thinkingLevel = fallbackThinking,
                maxOutputTokens = maxOutputTokens,
                systemPrompt = systemPrompt,
                schema = schema,
                input = input
            )
            parseJsonSafely(raw)
        }
    }

    private suspend fun streamJsonWithModel(
        modelName: String,
        thinkingLevel: ThinkingLevel,
        maxOutputTokens: Int,
        systemPrompt: String,
        schema: Schema,
        input: Content
    ): String {
        val model = Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = schema
                this.maxOutputTokens = maxOutputTokens
                thinkingConfig = thinkingConfig {
                    this.thinkingLevel = thinkingLevel
                }
            },
            systemInstruction = content { text(systemPrompt) }
        )
        val sb = StringBuilder()
        model.generateContentStream(input).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                sb.append(delta)
            }
        }
        val result = sb.toString()
        if (result.isBlank()) {
            throw IllegalStateException("Model returned an empty JSON response.")
        }
        return result
    }

    internal fun parseJsonSafely(rawText: String): JSONObject {
        val trimmed = rawText.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (trimmed.isEmpty()) {
            throw IllegalStateException("Empty JSON payload")
        }
        return try {
            JSONObject(trimmed)
        } catch (firstErr: JSONException) {
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            if (start >= 0 && end > start) {
                JSONObject(trimmed.substring(start, end + 1))
            } else {
                throw firstErr
            }
        }
    }

    suspend fun enrichCapture(
        typeLabel: String,
        rawUrl: String?,
        rawTitle: String?,
        rawText: String?,
        userWhisper: String?,
        bitmap: Bitmap?,
        existingArchive: List<MemoryItem>,
        queryVector: FloatArray? = null,
        itemVectors: Map<String, FloatArray> = emptyMap(),
        extraBitmaps: List<Bitmap> = emptyList(),
        audioBytes: ByteArray? = null,
        audioMimeType: String = "audio/mp4",
        smartCategories: List<SmartCategory> = emptyList(),
        activeProjects: List<ProjectLens> = emptyList()
    ): EnrichedMemoryResult {
        val intentValues = MemoryIntent.entries.map { it.value }
        val baseProps = mutableMapOf(
            "title" to Schema.string("Crisp, memorable human title (3-9 words)"),
            "summary" to Schema.string("Insightful 2-3 sentence synthesis capturing the core argument, utility, or visual idea"),
            "aestheticOrTone" to Schema.string("Specific aesthetic vibe, design style, palette, or intellectual tone", nullable = true),
            "concepts" to Schema.array(Schema.string("High-signal concept or mental model (2-3 words max)")),
            "entities" to Schema.array(Schema.string("Specific people, tools, books, places, or brands mentioned")),
            "nuggets" to Schema.array(Schema.string("Concrete memorable quote, rule, UI detail, or OCR takeaway—never a vague restatement")),
            "bridges" to Schema.array(
                Schema.obj(
                    mapOf(
                        "ref" to Schema.integer("Ref number (e.g. 1, 2) of the existing archive item"),
                        "reason" to Schema.string("Specific 1-sentence bridge naming the exact idea/detail linking this capture to that earlier save by its human title (never include Ref numbers or IDs)"),
                        "strength" to Schema.double("Calibrated 0.0..1.0 genuine conceptual or practical connection strength; omit any bridge below 0.75")
                    ),
                    optionalProperties = listOf("strength")
                )
            ),
            "intent" to Schema.enumeration(intentValues, "Functional intent: inspiration, reference, idea, action, or reflection"),
            "categoryRef" to Schema.integer("1-based Smart Cluster ref from the available list, or null if none fit well", nullable = true),
            "proposedCategoryName" to Schema.string("Crisp 2-3 word emergent cluster title ONLY if categoryRef is null", nullable = true),
            "classificationConfidence" to Schema.double("Calibrated confidence 0.0..1.0 for the cluster + intent assignment (< 0.75 if ambiguous)", nullable = true),
            "projectRef" to Schema.integer("1-based Active Project ref ONLY when this capture concretely advances that project, else null", nullable = true),
            "projectReason" to Schema.string("Specific 1-sentence bridge explaining how this capture helps that project", nullable = true),
            "projectConfidence" to Schema.double("Confidence 0.0..1.0 for the project match", nullable = true)
        )
        val optionalProps = mutableListOf(
            "aestheticOrTone",
            "entities",
            "bridges",
            "categoryRef",
            "proposedCategoryName",
            "classificationConfidence",
            "projectRef",
            "projectReason",
            "projectConfidence"
        )
        if (audioBytes != null || extraBitmaps.isNotEmpty()) {
            baseProps["transcript"] = Schema.string(
                "Clean verbatim transcript of the spoken voice memo or extracted key text from the PDF pages",
                nullable = true
            )
            optionalProps.add("transcript")
        }
        val schema = Schema.obj(baseProps, optionalProperties = optionalProps)

        val retrievalQuery = buildString {
            if (!rawTitle.isNullOrBlank()) appendLine(rawTitle)
            if (!userWhisper.isNullOrBlank()) appendLine(userWhisper)
            if (!rawText.isNullOrBlank()) appendLine(rawText.take(1500))
        }
        val substantiveArchive = existingArchive.filter {
            ConnectionSignalEvaluator.isSubstantiveForConnections(it)
        }
        val relevantArchive = if (substantiveArchive.isEmpty()) {
            emptyList()
        } else if (queryVector != null && itemVectors.isNotEmpty()) {
            HybridMemoryRetriever.hybridSearch(
                query = retrievalQuery,
                archive = substantiveArchive,
                queryVector = queryVector,
                itemVectors = itemVectors,
                minCosineForSemanticOnly = 0.34f,
                maxResults = 14
            ).map { it.item }.ifEmpty {
                LocalMemoryRetriever.rankSearch(retrievalQuery, substantiveArchive).take(14)
            }
        } else {
            LocalMemoryRetriever.rankSearch(
                query = retrievalQuery,
                items = substantiveArchive
            ).take(14)
        }
        val archiveDigest = buildArchiveDigest(relevantArchive)

        val promptText = buildString {
            appendLine("Capture type: $typeLabel")
            if (!rawUrl.isNullOrBlank()) appendLine("URL: $rawUrl")
            if (!rawTitle.isNullOrBlank()) appendLine("Original title: $rawTitle")
            if (!userWhisper.isNullOrBlank()) {
                appendLine("User's 'Why' Whisper (HIGHEST PRIORITY—frame the summary, concepts, classification, and bridges around this intent): $userWhisper")
            }
            if (!rawText.isNullOrBlank()) appendLine("Extracted text:\n${rawText.take(4500)}")
            if (bitmap != null) {
                appendLine("Image attached: extract exact readable text (OCR), identify layout/interaction/composition patterns, and articulate the visual aesthetic and color mood.")
            }
            if (extraBitmaps.isNotEmpty()) {
                appendLine("Document PDF pages attached (${extraBitmaps.size} page(s)): read headings, diagrams, and body text carefully. Place the most valuable extracted text in the 'transcript' field.")
            }
            if (audioBytes != null) {
                appendLine("Spoken voice memo attached: transcribe the speaker's thoughts faithfully into the 'transcript' field, then distill the summary, concepts, entities, nuggets, classification, and archive bridges.")
            }
            if (smartCategories.isNotEmpty()) {
                appendLine("\nUser's Emergent Smart Clusters (pick the best 1-based categoryRef, or set categoryRef=null and propose a crisp 2-3 word proposedCategoryName only if genuinely new):")
                smartCategories.forEachIndexed { idx, cat ->
                    appendLine("[Cat ${idx + 1}] \"${cat.name}\" — ${cat.description} (${cat.keywords.take(5).joinToString(", ")})")
                }
            } else {
                appendLine("\nNo Smart Clusters exist yet — set categoryRef=null and propose a crisp 2-3 word editorial proposedCategoryName.")
            }
            if (activeProjects.isNotEmpty()) {
                appendLine("\nUser's Active Project Lenses (set projectRef ONLY when this capture concretely advances a project; otherwise null):")
                activeProjects.forEachIndexed { idx, proj ->
                    val vision = proj.subtitle.ifBlank { proj.brainDump.take(120) }
                    appendLine("[Proj ${idx + 1}] \"${proj.title}\" — $vision")
                }
            }
            if (archiveDigest.isNotBlank()) {
                appendLine("\nRelevant items from the user's archive (propose 0 to 3 HIGH-SIGNAL bridges ONLY when a concrete conceptual, aesthetic, or contrasting link exists; returning [] is strongly preferred over forced or surface-level links):")
                appendLine(archiveDigest)
            }
        }

        val input = content {
            if (bitmap != null) image(bitmap)
            extraBitmaps.take(4).forEach { pageBmp -> image(pageBmp) }
            if (audioBytes != null && audioBytes.isNotEmpty()) {
                inlineData(audioBytes, audioMimeType)
            }
            text(promptText)
        }

        val json = generateJsonWithFailover(
            systemPrompt = """
                You are MemoryFlow's Silent Librarian—an incisive research editor who distills raw saves into reusable creative fuel and auto-classifies them cleanly.
                Quality rules:
                - Prioritize the user's 'Why' Whisper above generic metadata.
                - Extract concrete, reusable nuggets (specific principles, quotes, UX mechanics, color/material cues, or facts)—never write vague filler like "This article discusses interesting ideas."
                - Use specific domain concepts (avoid generic meta-tags like "notes", "article", "inspiration", "ideas", "reference").
                - Classify functional intent accurately: inspiration (visual/aesthetic spark), reference (guide/tool/article/recipe), idea (original concept/hypothesis), action (todo/place/thing to try or buy), or reflection (personal journal/quote/lesson).
                - Calibrate classificationConfidence honestly (0.82-0.96 for clear fits, 0.45-0.74 when ambiguous).
                - Returning an empty bridges array [] is STRONGLY PREFERRED over tenuous, generic, or surface-level links. Only propose a bridge (strength >= 0.75) or projectRef when there is a sharp, specific connection naming exact details.
                - In summary, projectReason, and bridge reasons, refer to saved items ONLY by their human-readable title—never output [Ref N], bracketed numbers, or raw IDs.
            """.trimIndent(),
            schema = schema,
            input = input,
            primaryThinking = ThinkingLevel.LOW,
            fallbackThinking = ThinkingLevel.MINIMAL,
            maxOutputTokens = 4096
        )

        val itemsById = relevantArchive.associateBy { it.id }
        val parsedTitle = CitationFormatter.cleanProse(json.optCleanString("title"), itemsById)
            .ifBlank { rawTitle ?: "Captured Memory" }
        val parsedSummary = CitationFormatter.cleanProse(json.optCleanString("summary"), itemsById)
            .ifBlank { "Saved to your MemoryFlow archive." }
        val rawConcepts = json.optStringList("concepts", max = 6)
        val parsedConcepts = rawConcepts
            .filterNot { ConnectionSignalEvaluator.isGenericConcept(it) }
            .ifEmpty { rawConcepts }
        val parsedEntities = json.optStringList("entities", max = 6)
        val parsedNuggets = json.optStringList("nuggets", max = 4)

        val sourcePreview = MemoryItem(
            id = "__capture_preview__",
            title = parsedTitle,
            rawUrl = rawUrl,
            rawText = rawText,
            userWhisper = userWhisper,
            aiSummary = parsedSummary,
            concepts = parsedConcepts,
            entities = parsedEntities,
            nuggets = parsedNuggets
        )

        data class ScoredBridge(val id: String, val reason: String, val strength: Double)
        val validatedBridges = mutableListOf<ScoredBridge>()
        val seenBridgeIds = mutableSetOf<String>()
        val bridgesArr = json.optJSONArray("bridges")
        if (bridgesArr != null) {
            for (i in 0 until bridgesArr.length()) {
                val obj = bridgesArr.optJSONObject(i) ?: continue
                val id = CitationFormatter.resolveRefToItemId(obj.opt("ref"), relevantArchive) ?: continue
                if (id in seenBridgeIds) continue
                val targetItem = itemsById[id] ?: continue
                val reason = CitationFormatter.cleanProse(obj.optCleanString("reason"), itemsById)
                val strength = if (obj.has("strength") && !obj.isNull("strength")) {
                    obj.optDouble("strength", Double.NaN).takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0)
                } else null

                if (ConnectionSignalEvaluator.isHighSignalLlmBridge(
                        source = sourcePreview,
                        target = targetItem,
                        reason = reason,
                        llmStrength = strength,
                        sourceVector = queryVector,
                        targetVector = itemVectors[id]
                    )
                ) {
                    seenBridgeIds.add(id)
                    validatedBridges.add(ScoredBridge(id = id, reason = reason, strength = strength ?: 0.75))
                }
            }
        }
        val topBridges = validatedBridges.sortedByDescending { it.strength }.take(3)
        val relatedIds = topBridges.map { it.id }
        val relatedBridges = topBridges.map { it.reason }

        val catRef = if (json.has("categoryRef") && !json.isNull("categoryRef")) json.optInt("categoryRef", -1) else -1
        val matchedCat = smartCategories.getOrNull(catRef - 1)
        val proposedCatName = if (matchedCat == null) {
            json.optCleanString("proposedCategoryName").take(60).takeIf { it.isNotEmpty() }
        } else null

        val parsedIntent = MemoryIntent.fromValue(json.optCleanString("intent")) ?: MemoryIntent.REFERENCE
        val parsedConfidence = if (json.has("classificationConfidence") && !json.isNull("classificationConfidence")) {
            json.optDouble("classificationConfidence", 0.78).takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0)
        } else 0.78

        val projRef = if (json.has("projectRef") && !json.isNull("projectRef")) json.optInt("projectRef", -1) else -1
        val matchedProj = activeProjects.getOrNull(projRef - 1)
        val projReason = if (matchedProj != null) {
            CitationFormatter.cleanProse(json.optCleanString("projectReason"), itemsById).take(360).takeIf { it.isNotEmpty() }
        } else null
        val projConf = if (matchedProj != null && json.has("projectConfidence") && !json.isNull("projectConfidence")) {
            json.optDouble("projectConfidence", 0.0).takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0)
        } else null

        return EnrichedMemoryResult(
            title = parsedTitle,
            summary = parsedSummary,
            aestheticOrTone = json.optCleanString("aestheticOrTone").takeIf { it.isNotEmpty() },
            concepts = parsedConcepts,
            entities = parsedEntities,
            nuggets = parsedNuggets,
            relatedItemIds = relatedIds,
            relatedBridges = relatedBridges,
            transcript = json.optCleanString("transcript").takeIf { it.isNotEmpty() },
            categoryId = matchedCat?.id,
            proposedNewCategoryName = proposedCatName,
            intent = parsedIntent,
            classificationConfidence = parsedConfidence,
            matchedProjectId = matchedProj?.id,
            projectBridgeReason = projReason,
            projectConfidence = projConf
        )
    }

    /**
     * Cost-efficient batched enrichment for Google Keep Takeout imports:
     * packs up to 10 Keep notes into a single fast flash-lite JSON call so large imports get
     * rich concepts, summaries, and concrete nuggets for ~1/10th the cost of 1-by-1 calls.
     */
    suspend fun enrichKeepBatch(
        batch: List<KeepBatchInput>
    ): Map<String, EnrichedMemoryResult> {
        if (batch.isEmpty()) return emptyMap()

        val schema = Schema.obj(
            mapOf(
                "items" to Schema.array(
                    Schema.obj(
                        mapOf(
                            "noteIndex" to Schema.integer("1-based noteIndex provided in input"),
                            "title" to Schema.string("Clean, descriptive title (3-9 words)"),
                            "summary" to Schema.string("Crisp 1-2 sentence synthesis of the note's core value"),
                            "aestheticOrTone" to Schema.string("Brief tone or mood", nullable = true),
                            "concepts" to Schema.array(Schema.string("High-signal concept tag")),
                            "entities" to Schema.array(Schema.string("Named people, books, places, or tools")),
                            "nuggets" to Schema.array(Schema.string("Specific takeaway, quote, or actionable item"))
                        ),
                        optionalProperties = listOf("aestheticOrTone", "entities")
                    )
                )
            )
        )

        val prompt = buildString {
            appendLine("Distill each Google Keep note below into high-signal semantic memory. Preserve exact 1-based noteIndex values:")
            batch.forEachIndexed { idx, entry ->
                appendLine("---")
                appendLine("noteIndex: ${idx + 1}")
                appendLine("title: ${entry.title}")
                if (entry.labels.isNotEmpty()) appendLine("labels: ${entry.labels.joinToString(", ")}")
                appendLine("body: ${entry.body.take(1000)}")
            }
        }

        val rawText = withTimeout(FALLBACK_TIMEOUT_MS) {
            streamJsonWithModel(
                modelName = FALLBACK_MODEL,
                thinkingLevel = ThinkingLevel.MINIMAL,
                maxOutputTokens = 8192,
                systemPrompt = "You are MemoryFlow's Silent Librarian indexing a batch of personal notes. Return concise, specific concepts, summaries, and concrete nuggets for every noteIndex.",
                schema = schema,
                input = content { text(prompt) }
            )
        }

        val json = parseJsonSafely(rawText)
        val arr = json.optJSONArray("items") ?: return emptyMap()
        val results = mutableMapOf<String, EnrichedMemoryResult>()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val noteIndex = obj.optInt("noteIndex", -1)
            val original = batch.getOrNull(noteIndex - 1) ?: continue
            val concepts = (original.labels + obj.optStringList("concepts", max = 5)).distinct().take(6)
            results[original.itemId] = EnrichedMemoryResult(
                title = obj.optCleanString("title").ifBlank { original.title },
                summary = obj.optCleanString("summary").ifBlank { original.body.take(240) },
                aestheticOrTone = obj.optCleanString("aestheticOrTone").takeIf { it.isNotEmpty() },
                concepts = concepts,
                entities = obj.optStringList("entities", max = 5),
                nuggets = obj.optStringList("nuggets", max = 3),
                relatedItemIds = emptyList(),
                relatedBridges = emptyList()
            )
        }
        return results
    }

    suspend fun synthesizeProjectLens(
        project: ProjectLens,
        archive: List<MemoryItem>,
        projectVector: FloatArray? = null,
        itemVectors: Map<String, FloatArray> = emptyMap()
    ): ProjectLensSynthesis {
        if (archive.isEmpty()) {
            return ProjectLensSynthesis(
                synthesis = "Save a few links, quotes, or screenshots and refresh this lens to surface connections.",
                matchedItemIds = emptyList(),
                matchedBridges = emptyList()
            )
        }

        val schema = Schema.obj(
            mapOf(
                "synthesis" to Schema.string("2-3 crisp sentences synthesizing the overarching design direction, hidden pattern, or creative tension your archive reveals for this project, naming saves only by their human titles"),
                "matches" to Schema.array(
                    Schema.obj(
                        mapOf(
                            "ref" to Schema.integer("Ref number (e.g. 1, 2) from the candidate list"),
                            "bridge" to Schema.string("Specific 1-sentence bridge referencing when/why it was saved and the concrete principle, detail, or warning it applies to this project (never include Ref numbers or IDs)"),
                            "relevance" to Schema.double("Calibrated 0.0..1.0 concrete leverage for this project; omit matches below 0.72")
                        ),
                        optionalProperties = listOf("relevance")
                    )
                )
            )
        )

        val candidates = HybridMemoryRetriever.selectForProject(
            project = project,
            archive = archive,
            queryVector = projectVector,
            itemVectors = itemVectors,
            maxResults = 24
        )
        if (candidates.isEmpty()) {
            return ProjectLensSynthesis(
                synthesis = "No strong archive matches stood out for ${project.title} yet—save more related ideas or add detail to your brain dump and refresh.",
                matchedItemIds = emptyList(),
                matchedBridges = emptyList()
            )
        }
        val prompt = buildString {
            appendLine("Active Project Lens: ${project.title}")
            if (project.subtitle.isNotBlank()) appendLine("Vision: ${project.subtitle}")
            if (project.brainDump.isNotBlank()) appendLine("Messy Brain Dump:\n${project.brainDump}")
            if (project.notes.isNotEmpty()) {
                appendLine("Evolving Project Notes:")
                project.notes.takeLast(10).forEach { appendLine("- $it") }
            }
            appendLine("\nCurated Candidate Memories from the User's Archive (select 0 to 5 ONLY genuinely high-leverage items — returning 0 or 1 match is strongly preferred over weak padding; include a contrasting perspective only if it directly sharpens a decision):")
            appendLine(buildArchiveDigest(candidates))
        }

        val json = generateJsonWithFailover(
            systemPrompt = """
                You are MemoryFlow's Project Lens synthesizer—an insightful creative director helping the user tap into their own curated taste and archive.
                Quality rules:
                - NEVER write generic filler bridges like "This relates to your project" or "Good inspiration for your idea."
                - Every 1-sentence bridge MUST cite a concrete detail, principle, quote, or aesthetic cue from that saved item (referencing its era or user 'Why' Whisper when present) and explain the specific decision or trade-off it suggests for the project.
                - Example of great quality: "You saved this calm technology essay 4mo ago—its warning against streak anxiety suggests replacing daily streaks with gentle weekly reflection here."
                - In your synthesis and bridges, refer to items ONLY by their human-readable titles—NEVER include [Ref N], bracketed numbers, or raw IDs in prose. Put Ref numbers ONLY in the JSON 'ref' field.
                - Prefer 0, 1, or 2 razor-sharp matches over weak padding. Omit any candidate whose relevance is below 0.72.
            """.trimIndent(),
            schema = schema,
            input = content { text(prompt) },
            primaryThinking = ThinkingLevel.LOW,
            fallbackThinking = ThinkingLevel.MINIMAL,
            maxOutputTokens = 6144
        )

        val itemsById = candidates.associateBy { it.id }
        val pinnedIds = project.pinnedItemIds.toSet()
        data class ScoredProjectMatch(val id: String, val bridge: String, val relevance: Double)
        val validatedMatches = mutableListOf<ScoredProjectMatch>()
        val seenIds = mutableSetOf<String>()
        val matchesArr = json.optJSONArray("matches")
        if (matchesArr != null) {
            for (i in 0 until matchesArr.length()) {
                val obj = matchesArr.optJSONObject(i) ?: continue
                val id = CitationFormatter.resolveRefToItemId(obj.opt("ref"), candidates) ?: continue
                if (id in seenIds) continue
                val targetItem = itemsById[id] ?: continue
                val bridge = CitationFormatter.cleanProse(obj.optCleanString("bridge"), itemsById)
                val relevance = if (obj.has("relevance") && !obj.isNull("relevance")) {
                    obj.optDouble("relevance", Double.NaN).takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0)
                } else null

                if (relevance != null && relevance < 0.70) continue
                if (!ConnectionSignalEvaluator.isHighSignalRationale(bridge)) continue
                if (id !in pinnedIds && !ConnectionSignalEvaluator.isSubstantiveForConnections(targetItem)) continue

                seenIds.add(id)
                validatedMatches.add(ScoredProjectMatch(id = id, bridge = bridge, relevance = relevance ?: 0.75))
            }
        }
        val topMatches = validatedMatches.sortedByDescending { it.relevance }.take(5)
        val ids = topMatches.map { it.id }
        val bridges = topMatches.map { it.bridge }

        val fallbackSynthesis = if (ids.isEmpty()) {
            "No strong archive matches stood out for ${project.title} yet—save more related ideas or expand your project vision and refresh."
        } else {
            "Connected ${ids.size} high-signal items from your archive to ${project.title}."
        }

        return ProjectLensSynthesis(
            synthesis = CitationFormatter.cleanProse(json.optCleanString("synthesis"), itemsById)
                .ifBlank { fallbackSynthesis },
            matchedItemIds = ids,
            matchedBridges = bridges
        )
    }

    suspend fun generateCollision(
        archive: List<MemoryItem>,
        existingPairKeys: Set<String>,
        itemVectors: Map<String, FloatArray> = emptyMap(),
        itemUsageCounts: Map<String, Int> = emptyMap()
    ): CollisionProposal? {
        if (archive.size < 2) return null

        val schema = Schema.obj(
            mapOf(
                "refA" to Schema.integer("Ref number (e.g. 1, 2) of first memory"),
                "refB" to Schema.integer("Ref number of a contrasting second memory from a different domain or era"),
                "headline" to Schema.string("Vivid, provocative concept headline or question (5-11 words)"),
                "synthesis" to Schema.string("2-3 concrete sentences proposing a tangible new object, workflow, or experiment born from colliding both specific items, referring to them only by their human titles"),
                "conceptTags" to Schema.array(Schema.string("Short evocative concept tag")),
                "signalStrength" to Schema.double("Honest 0.0..1.0 score of how concrete, non-obvious, and buildable this crossover is; score below 0.65 if forced or tenuous")
            ),
            optionalProperties = listOf("signalStrength")
        )

        val selection = HybridMemoryRetriever.selectCollisionPool(
            archive = archive,
            itemVectors = itemVectors,
            existingPairKeys = existingPairKeys,
            itemUsageCounts = itemUsageCounts,
            maxPoolSize = 20
        )
        val diversePool = selection.pool
        if (diversePool.size < 2) return null
        val refById = diversePool.mapIndexed { idx, item -> item.id to (idx + 1) }.toMap()
        val avoidedRefPairs = existingPairKeys.mapNotNull { key ->
            val parts = key.split(":")
            if (parts.size == 2) {
                val rA = refById[parts[0]]
                val rB = refById[parts[1]]
                if (rA != null && rB != null) "(Ref $rA + Ref $rB)" else null
            } else null
        }

        val recentlyFeaturedRefs = diversePool.mapIndexedNotNull { idx, item ->
            val uses = itemUsageCounts[item.id] ?: 0
            if (uses > 0) "Ref ${idx + 1} (used ${uses}x)" else null
        }

        val goldilocksHints = selection.goldilocksPairs.mapNotNull { pair ->
            val rA = refById[pair.itemA.id]
            val rB = refById[pair.itemB.id]
            if (rA != null && rB != null) {
                "(Ref $rA + Ref $rB — distinct surface tags, hidden semantic bridge)"
            } else null
        }

        val prompt = buildString {
            appendLine("Select TWO genuinely contrasting memories from DIFFERENT domains, Smart Clusters, or eras below and collide them into one concrete, surprising, buildable concept.")
            if (goldilocksHints.isNotEmpty()) {
                appendLine("High-potential fresh cross-domain pairs discovered in the archive (pick whichever sparks the freshest surprise—do not always pick the first one): ${goldilocksHints.joinToString("; ")}")
            }
            if (recentlyFeaturedRefs.isNotEmpty()) {
                appendLine("Prefer fresh unfeatured memories over these already-featured ones whenever possible: ${recentlyFeaturedRefs.take(12).joinToString(", ")}")
            }
            if (avoidedRefPairs.isNotEmpty()) {
                appendLine("Do NOT reuse these already-generated pairs: ${avoidedRefPairs.take(15).joinToString()}")
            }
            appendLine("\nCross-Era Archive Sample:")
            appendLine(buildArchiveDigest(diversePool))
        }

        val json = generateJsonWithFailover(
            systemPrompt = """
                You are MemoryFlow's Weekly Collision Engine—a lateral-thinking studio partner.
                Quality rules:
                - NEVER pair two items that are already obviously about the same topic or Smart Cluster. Maximize conceptual distance between Item A and Item B while finding a real structural, aesthetic, or behavioral bridge.
                - Strongly favor memories that have NOT been featured in previous collisions so every Discover card feels fresh and surprising.
                - Propose a concrete, vivid concept (what it would look like, feel like, or do) grounded in specific nuggets or whispers from BOTH items—never write abstract platitudes like "Combine these two ideas for innovation."
                - Score signalStrength honestly: if no genuinely sharp, buildable crossover exists in this sample, set signalStrength below 0.50 rather than forcing a generic mashup.
                - In headline and synthesis, refer to items ONLY by their human-readable titles—never include [Ref N], bracketed numbers, or raw IDs.
            """.trimIndent(),
            schema = schema,
            input = content { text(prompt) },
            primaryThinking = ThinkingLevel.LOW,
            fallbackThinking = ThinkingLevel.MINIMAL,
            maxOutputTokens = 4096
        )

        val itemsById = diversePool.associateBy { it.id }
        val aId = CitationFormatter.resolveRefToItemId(json.opt("refA"), diversePool)
        val bId = CitationFormatter.resolveRefToItemId(json.opt("refB"), diversePool)
        if (aId == null || bId == null || aId == bId) {
            Log.w(TAG, "Discarding collision with invalid or self-paired refs ($aId, $bId)")
            return null
        }
        val chosenPairKey = if (aId < bId) "$aId:$bId" else "$bId:$aId"
        if (chosenPairKey in existingPairKeys) {
            Log.w(TAG, "Discarding duplicate collision pair $chosenPairKey rather than mismatching prose")
            return null
        }

        val itemA = itemsById[aId] ?: return null
        val itemB = itemsById[bId] ?: return null
        val cos = itemVectors[aId]?.let { vA ->
            itemVectors[bId]?.let { vB ->
                if (vA.size == vB.size && vA.isNotEmpty()) HybridMemoryRetriever.dotProduct(vA, vB) else null
            }
        }
        if (ConnectionSignalEvaluator.isLikelyDuplicate(itemA, itemB, cos)) {
            Log.w(TAG, "Discarding collision between near-duplicate items ($aId, $bId)")
            return null
        }

        val signalStrength = if (json.has("signalStrength") && !json.isNull("signalStrength")) {
            json.optDouble("signalStrength", Double.NaN).takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0)
        } else null
        if (signalStrength != null && signalStrength < 0.68) {
            Log.i(TAG, "Skipping low-signal collision (signalStrength=$signalStrength)")
            return null
        }

        val headline = CitationFormatter.cleanProse(json.optCleanString("headline"), itemsById)
        val synthesis = CitationFormatter.cleanProse(json.optCleanString("synthesis"), itemsById)
        if (headline.length < 10 || !ConnectionSignalEvaluator.isHighSignalRationale(synthesis, minLength = 28)) {
            Log.i(TAG, "Skipping collision with generic or sparse headline/synthesis")
            return null
        }

        return CollisionProposal(
            itemAId = aId,
            itemBId = bId,
            headline = headline,
            synthesis = synthesis,
            conceptTags = json.optStringList("conceptTags", max = 4)
        )
    }

    private fun buildArchiveDigest(items: List<MemoryItem>): String = buildString {
        items.forEachIndexed { idx, item ->
            val era = formatEraWithMonth(item.createdAt)
            append("[Ref ${idx + 1}] (${item.type}, saved $era) \"${item.title}\"")
            if (!item.userWhisper.isNullOrBlank()) append(" | Why: ${item.userWhisper}")
            if (item.aiSummary.isNotBlank()) append(" | Summary: ${item.aiSummary.take(200)}")
            if (item.nuggets.isNotEmpty()) append(" | Nuggets: ${item.nuggets.take(2).joinToString("; ")}")
            if (!item.aestheticOrTone.isNullOrBlank()) append(" | Vibe: ${item.aestheticOrTone}")
            if (item.concepts.isNotEmpty()) append(" | Concepts: ${item.concepts.take(5).joinToString(", ")}")
            if (item.entities.isNotEmpty()) append(" | Entities: ${item.entities.take(3).joinToString(", ")}")
            appendLine()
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

    private fun JSONObject.optCleanString(key: String): String =
        if (isNull(key)) "" else optString(key, "").trim()

    private fun JSONObject.optStringList(key: String, max: Int): List<String> {
        val arr: JSONArray = optJSONArray(key) ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            if (arr.isNull(i)) continue
            val v = arr.optString(i, "").trim()
            if (v.isNotEmpty() && v !in out) out.add(v)
            if (out.size >= max) break
        }
        return out
    }
}
