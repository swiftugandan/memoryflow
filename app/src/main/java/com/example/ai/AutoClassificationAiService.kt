package com.example.ai

import android.util.Log
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.google.firebase.Firebase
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
import org.json.JSONException
import org.json.JSONObject

private const val CLS_TAG = "AutoClassificationAi"
private const val CLS_PRIMARY_MODEL = "gemini-4-hydrogen"
private const val CLS_FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val CLS_PRIMARY_TIMEOUT_MS = 25_000L
private const val CLS_FALLBACK_TIMEOUT_MS = 35_000L

data class SynthesizedClusterProposal(
    val name: String,
    val description: String,
    val iconKey: ClusterIconKey,
    val colorToken: ClusterColorToken,
    val keywords: List<String>,
    val matchedExistingCategoryId: String? = null,
    val sourceBucketIndices: List<Int> = emptyList()
)

data class BatchClassificationProposal(
    val itemId: String,
    val categoryId: String?,
    val proposedNewCategoryName: String?,
    val intent: MemoryIntent,
    val llmConfidence: Double,
    val matchedProjectId: String?,
    val projectBridgeReason: String?,
    val projectConfidence: Double
)

/**
 * Gemini-backed emergent taxonomy synthesizer and batched archive classifier via Firebase AI Logic.
 */
class AutoClassificationAiService {

    /**
     * Names, describes, and harmonizes local cluster buckets into 2–10 crisp editorial Smart Clusters
     * while preserving any user-renamed clusters.
     */
    suspend fun synthesizeEmergentClusters(
        buckets: List<RawClusterBucket>,
        existingCategories: List<SmartCategory> = emptyList()
    ): List<SynthesizedClusterProposal> {
        if (buckets.isEmpty()) return emptyList()

        val iconValues = ClusterIconKey.entries.map { it.value }
        val colorValues = ClusterColorToken.entries.map { it.value }

        val schema = Schema.obj(
            mapOf(
                "clusters" to Schema.array(
                    Schema.obj(
                        mapOf(
                            "name" to Schema.string("Crisp, evocative 2-3 word editorial theme title (never generic like 'Miscellaneous' or 'General')"),
                            "description" to Schema.string("1 concise sentence describing what memories belong in this space"),
                            "iconKey" to Schema.enumeration(iconValues, "Best matching Material icon key"),
                            "colorToken" to Schema.enumeration(colorValues, "Distinct editorial color accent"),
                            "keywords" to Schema.array(Schema.string("Key theme word or short concept")),
                            "existingCatRef" to Schema.integer("Optional 1-based ref to an existing category if this cluster continues or refines it", nullable = true),
                            "sourceBucketRefs" to Schema.array(Schema.integer("1-based Bucket index that formed this cluster"), nullable = true)
                        ),
                        optionalProperties = listOf("existingCatRef", "sourceBucketRefs")
                    )
                )
            )
        )

        val prompt = buildString {
            appendLine("Synthesize clean, non-overlapping emergent Smart Clusters from the user's personal memory archive buckets below.")
            appendLine("Target count: ${buckets.size.coerceIn(2, 10)} distinct clusters (merge near-duplicate buckets if they belong together).")
            if (existingCategories.isNotEmpty()) {
                appendLine("\nExisting Smart Clusters (preserve user-edited names when semantically matching by referencing existingCatRef):")
                existingCategories.forEachIndexed { idx, cat ->
                    val lockHint = if (cat.userEdited) " [USER-NAMED: preserve name]" else ""
                    appendLine("[Existing ${idx + 1}] \"${cat.name}\"$lockHint — ${cat.description} | Keywords: ${cat.keywords.joinToString(", ")}")
                }
            }
            appendLine("\nDiscovered Archive Buckets:")
            buckets.forEachIndexed { idx, bucket ->
                appendLine("--- Bucket ${idx + 1} (${bucket.itemIds.size} memories) ---")
                if (bucket.topConcepts.isNotEmpty()) {
                    appendLine("Top concepts: ${bucket.topConcepts.joinToString(", ")}")
                }
                bucket.exemplarSnippets.take(5).forEach { snippet ->
                    appendLine("• $snippet")
                }
            }
        }

        val json = generateJsonWithFailover(
            systemPrompt = """
                You are MemoryFlow's Taxonomy Architect. Your job is to discover crisp, memorable, human-grade Smart Clusters that emerge naturally from a person's saved ideas.
                Rules:
                - Every cluster name must be 2–3 words, warm and editorial (e.g. "Quiet Architecture", "Humane Product Craft", "Culinary Rituals", "Analog Sound").
                - NEVER create vague buckets like "Miscellaneous", "Other", "General Notes", or "Bookmarks".
                - Distribute colorToken values evenly across clusters so adjacent pills feel visually distinct.
                - If an existing cluster is marked [USER-NAMED], keep its exact name and link it with existingCatRef.
            """.trimIndent(),
            schema = schema,
            input = content { text(prompt) },
            maxOutputTokens = 4096
        )

        val arr = json.optJSONArray("clusters") ?: return emptyList()
        val proposals = mutableListOf<SynthesizedClusterProposal>()
        val seenNames = mutableSetOf<String>()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val existingRef = if (obj.has("existingCatRef") && !obj.isNull("existingCatRef")) {
                obj.optInt("existingCatRef", -1)
            } else -1
            val matchedExisting = existingCategories.getOrNull(existingRef - 1)
            val rawName = obj.optString("name", "").trim()
            val finalName = if (matchedExisting?.userEdited == true) {
                matchedExisting.name
            } else {
                rawName.take(60)
            }
            if (finalName.isBlank() || !seenNames.add(finalName.lowercase())) continue

            val desc = obj.optString("description", "").trim().take(240)
            val icon = ClusterIconKey.fromValue(obj.optString("iconKey", ""))
            val color = ClusterColorToken.fromValue(obj.optString("colorToken", ""))
            val kwArr = obj.optJSONArray("keywords")
            val keywords = mutableListOf<String>()
            if (kwArr != null) {
                for (k in 0 until kwArr.length()) {
                    val v = kwArr.optString(k, "").trim()
                    if (v.isNotEmpty() && v !in keywords) keywords.add(v)
                    if (keywords.size >= 8) break
                }
            }
            val bucketRefsArr = obj.optJSONArray("sourceBucketRefs")
            val sourceBucketIndices = mutableListOf<Int>()
            if (bucketRefsArr != null) {
                for (b in 0 until bucketRefsArr.length()) {
                    val ref = bucketRefsArr.optInt(b, -1)
                    if (ref in 1..buckets.size && (ref - 1) !in sourceBucketIndices) {
                        sourceBucketIndices.add(ref - 1)
                    }
                }
            }
            if (sourceBucketIndices.isEmpty() && i < buckets.size) {
                sourceBucketIndices.add(i)
            }
            proposals.add(
                SynthesizedClusterProposal(
                    name = finalName,
                    description = desc.ifBlank { "Emergent cluster of related memories." },
                    iconKey = icon,
                    colorToken = color,
                    keywords = keywords,
                    matchedExistingCategoryId = matchedExisting?.id,
                    sourceBucketIndices = sourceBucketIndices
                )
            )
            if (proposals.size >= 10) break
        }
        return proposals
    }

    /**
     * Classifies up to 12 existing memories in a single fast `gemini-3.5-flash-lite` structured JSON call:
     * assigns an Emergent Smart Cluster, Intent type, calibrated confidence, and optional Project Lens match.
     */
    suspend fun classifyMemoryBatch(
        batch: List<MemoryItem>,
        categories: List<SmartCategory>,
        activeProjects: List<ProjectLens>
    ): Map<String, BatchClassificationProposal> {
        if (batch.isEmpty()) return emptyMap()

        val intentValues = MemoryIntent.entries.map { it.value }
        val itemProps = mutableMapOf<String, Schema>(
            "itemIndex" to Schema.integer("1-based itemIndex from input"),
            "categoryRef" to Schema.integer("1-based Smart Cluster ref from the list below, or null if none fit well", nullable = true),
            "proposedCategoryName" to Schema.string("Short 2-3 word cluster name ONLY if categoryRef is null", nullable = true),
            "intent" to Schema.enumeration(intentValues, "Functional intent: inspiration, reference, idea, action, or reflection"),
            "confidence" to Schema.double("Honest confidence score between 0.0 and 1.0 (use < 0.75 if ambiguous between two clusters)"),
            "projectRef" to Schema.integer("1-based Active Project ref ONLY when this memory concretely helps that project, else null", nullable = true),
            "projectReason" to Schema.string("Specific 1-sentence reason connecting this memory to the project", nullable = true),
            "projectConfidence" to Schema.double("Confidence 0.0..1.0 for the project match (0.0 if projectRef is null)", nullable = true)
        )

        val schema = Schema.obj(
            mapOf(
                "classifications" to Schema.array(
                    Schema.obj(
                        itemProps,
                        optionalProperties = listOf(
                            "categoryRef",
                            "proposedCategoryName",
                            "projectRef",
                            "projectReason",
                            "projectConfidence"
                        )
                    )
                )
            )
        )

        val prompt = buildString {
            appendLine("Classify every memory below by Smart Cluster, Intent, and optional Active Project routing.")
            appendLine("\nAvailable Smart Clusters:")
            if (categories.isEmpty()) {
                appendLine("(None yet — set categoryRef to null and propose a crisp 2-3 word proposedCategoryName)")
            } else {
                categories.forEachIndexed { idx, cat ->
                    appendLine("[Cat ${idx + 1}] \"${cat.name}\" — ${cat.description} (${cat.keywords.take(5).joinToString(", ")})")
                }
            }
            if (activeProjects.isNotEmpty()) {
                appendLine("\nActive Project Lenses (ONLY route when there is a concrete, high-leverage connection):")
                activeProjects.forEachIndexed { idx, proj ->
                    val vision = proj.subtitle.ifBlank { proj.brainDump.take(120) }
                    appendLine("[Proj ${idx + 1}] \"${proj.title}\" — $vision")
                }
            }
            appendLine("\nMemories to classify (preserve exact 1-based itemIndex):")
            batch.forEachIndexed { idx, item ->
                appendLine("---")
                appendLine("itemIndex: ${idx + 1}")
                appendLine("title: ${item.title}")
                appendLine("format: ${item.captureTypeEnum().label}")
                if (!item.userWhisper.isNullOrBlank()) appendLine("why_saved: ${item.userWhisper}")
                if (item.aiSummary.isNotBlank()) appendLine("summary: ${item.aiSummary.take(260)}")
                if (item.concepts.isNotEmpty()) appendLine("concepts: ${item.concepts.take(6).joinToString(", ")}")
            }
        }

        val rawText = withTimeout(CLS_FALLBACK_TIMEOUT_MS) {
            streamJsonWithModel(
                modelName = CLS_FALLBACK_MODEL,
                thinkingLevel = ThinkingLevel.MINIMAL,
                maxOutputTokens = 8192,
                systemPrompt = """
                    You are MemoryFlow's Auto-Classification Engine.
                    Rules:
                    - Intent definitions:
                      * inspiration: visual mood, aesthetic cue, creative spark, design reference.
                      * reference: article, guide, tool, recipe, spec, book, or factual resource to look up later.
                      * idea: original concept, hypothesis, product spark, or brainwave.
                      * action: checklist, task, place to visit, thing to try/buy, or concrete decision.
                      * reflection: personal journal, quote, lesson learned, or introspective note.
                    - Be calibrated with confidence: return 0.82–0.96 for unmistakable fits, and 0.45–0.74 whenever a memory straddles two clusters or has sparse context.
                    - Be strictly conservative with projectRef: leave projectRef null unless the memory concretely advances a specific decision, principle, or open question for that project (projectConfidence >= 0.72). Never write generic filler like "Relates to your project."
                """.trimIndent(),
                schema = schema,
                input = content { text(prompt) }
            )
        }

        val json = parseJsonSafely(rawText)
        val arr = json.optJSONArray("classifications") ?: return emptyMap()
        val results = mutableMapOf<String, BatchClassificationProposal>()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val itemIdx = obj.optInt("itemIndex", -1)
            val original = batch.getOrNull(itemIdx - 1) ?: continue

            val catRef = if (obj.has("categoryRef") && !obj.isNull("categoryRef")) obj.optInt("categoryRef", -1) else -1
            val matchedCat = categories.getOrNull(catRef - 1)
            val proposedName = if (matchedCat == null && obj.has("proposedCategoryName") && !obj.isNull("proposedCategoryName")) {
                obj.optString("proposedCategoryName", "").trim().take(60).takeIf { it.isNotEmpty() }
            } else null

            val intent = MemoryIntent.fromValue(obj.optString("intent", "")) ?: MemoryIntent.REFERENCE
            val conf = obj.optDouble("confidence", 0.72).takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0) ?: 0.72

            val projRef = if (obj.has("projectRef") && !obj.isNull("projectRef")) obj.optInt("projectRef", -1) else -1
            val matchedProj = activeProjects.getOrNull(projRef - 1)
            val projReason = if (matchedProj != null && obj.has("projectReason") && !obj.isNull("projectReason")) {
                obj.optString("projectReason", "").trim().take(360).takeIf { it.isNotEmpty() }
            } else null
            val projConf = if (matchedProj != null) {
                obj.optDouble("projectConfidence", 0.0).takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0) ?: 0.0
            } else 0.0

            results[original.id] = BatchClassificationProposal(
                itemId = original.id,
                categoryId = matchedCat?.id,
                proposedNewCategoryName = proposedName,
                intent = intent,
                llmConfidence = conf,
                matchedProjectId = matchedProj?.id,
                projectBridgeReason = projReason,
                projectConfidence = projConf
            )
        }
        return results
    }

    private suspend fun generateJsonWithFailover(
        systemPrompt: String,
        schema: Schema,
        input: Content,
        maxOutputTokens: Int = 4096
    ): JSONObject {
        try {
            return withTimeout(CLS_PRIMARY_TIMEOUT_MS) {
                val raw = streamJsonWithModel(
                    modelName = CLS_PRIMARY_MODEL,
                    thinkingLevel = ThinkingLevel.LOW,
                    maxOutputTokens = maxOutputTokens,
                    systemPrompt = systemPrompt,
                    schema = schema,
                    input = input
                )
                parseJsonSafely(raw)
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(CLS_TAG, "Primary model timed out; failing over to $CLS_FALLBACK_MODEL", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(CLS_TAG, "Primary model hit transient error (${e::class.simpleName}); failing over", e)
        }

        return withTimeout(CLS_FALLBACK_TIMEOUT_MS) {
            val raw = streamJsonWithModel(
                modelName = CLS_FALLBACK_MODEL,
                thinkingLevel = ThinkingLevel.MINIMAL,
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
            if (!delta.isNullOrEmpty()) sb.append(delta)
        }
        val out = sb.toString()
        if (out.isBlank()) throw IllegalStateException("Empty JSON response from classifier model.")
        return out
    }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException ||
            e is QuotaExceededException ||
            e is ResponseStoppedException ||
            e is JSONException ||
            e is IllegalStateException
        ) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || Regex("\\b(?:400|401|403)\\b").containsMatchIn(msg)) return false
            return Regex("\\b(?:429|503|504)\\b").containsMatchIn(msg) ||
                listOf("unavailable", "overloaded", "quota", "rate limit", "resource exhausted").any { it in msg }
        }
        return false
    }

    private fun parseJsonSafely(rawText: String): JSONObject {
        val trimmed = rawText.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (trimmed.isEmpty()) throw IllegalStateException("Empty JSON payload")
        return try {
            JSONObject(trimmed)
        } catch (err: JSONException) {
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            if (start >= 0 && end > start) JSONObject(trimmed.substring(start, end + 1)) else throw err
        }
    }
}
