package com.example

import com.example.ai.HybridMemoryRetriever
import com.example.ai.WorldChatAgent
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.SmartCategory
import com.google.firebase.ai.type.FunctionCallPart
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldChatToolsTest {

    private val categories = listOf(
        SmartCategory(id = "cat_arch", name = "Architecture & Spaces", description = "Spatial design and buildings"),
        SmartCategory(id = "cat_ai", name = "AI Engineering", description = "LLMs, retrieval, and agents")
    )

    private val archive = listOf(
        MemoryItem(
            id = "m1",
            title = "Timber Pavilion Acoustic Study",
            aiSummary = "Notes on warm timber acoustics and daylighting.",
            categoryId = "cat_arch",
            categoryName = "Architecture & Spaces",
            intent = MemoryIntent.INSPIRATION.value
        ),
        MemoryItem(
            id = "m2",
            title = "Build K-Means++ Clustering Pipeline",
            aiSummary = "Actionable checklist for emergent archive clustering.",
            categoryId = "cat_ai",
            categoryName = "AI Engineering",
            intent = MemoryIntent.ACTION.value
        ),
        MemoryItem(
            id = "m3",
            title = "Modular Kitchen Lighting Spec",
            aiSummary = "Recessed indirect LED strip dimensions.",
            categoryId = "cat_arch",
            categoryName = "Architecture & Spaces",
            intent = MemoryIntent.REFERENCE.value
        )
    )

    @Test
    fun resolveIntentQuery_handlesCanonicalNamesAndSynonyms() {
        assertEquals(MemoryIntent.ACTION, HybridMemoryRetriever.resolveIntentQuery("todo"))
        assertEquals(MemoryIntent.ACTION, HybridMemoryRetriever.resolveIntentQuery("action_items"))
        assertEquals(MemoryIntent.INSPIRATION, HybridMemoryRetriever.resolveIntentQuery("vibe"))
        assertEquals(MemoryIntent.REFERENCE, HybridMemoryRetriever.resolveIntentQuery("documentation"))
        assertEquals(MemoryIntent.IDEA, HybridMemoryRetriever.resolveIntentQuery("brainstorm"))
        assertEquals(MemoryIntent.REFLECTION, HybridMemoryRetriever.resolveIntentQuery("journal"))
    }

    @Test
    fun browseByCategoryAndIntent_filtersArchiveAccurately() {
        val archByName = HybridMemoryRetriever.browseByCategory(
            categoryQuery = "Architecture",
            archive = archive,
            smartCategories = categories,
            limit = 10
        )
        assertEquals(listOf("m1", "m3"), archByName.map { it.id })

        val aiById = HybridMemoryRetriever.browseByCategory(
            categoryQuery = "cat_ai",
            archive = archive,
            smartCategories = categories,
            limit = 10
        )
        assertEquals(listOf("m2"), aiById.map { it.id })

        val actions = HybridMemoryRetriever.browseByIntent(
            intentQuery = "action",
            archive = archive,
            limit = 10
        )
        assertEquals(listOf("m2"), actions.map { it.id })
    }

    @Test
    fun worldChatAgent_executeLocalTool_browseCategoryAndIntent() = runBlocking {
        val agent = WorldChatAgent()
        val refTable = mutableListOf<MemoryItem>()
        val accessed = mutableSetOf<String>()
        val activities = mutableListOf<String>()

        val catCall = FunctionCallPart(
            name = "browse_category",
            args = mapOf("category" to JsonPrimitive("Architecture & Spaces"))
        )
        val catResp = agent.executeLocalTool(
            call = catCall,
            archive = archive,
            projects = emptyList(),
            smartCategories = categories,
            refTable = refTable,
            accessedItemIds = accessed,
            onToolActivity = { activities.add(it) }
        )

        val catMatches = catResp.response["matches"]!!.jsonArray
        assertEquals(2, catMatches.size)
        assertEquals(2, refTable.size)
        assertTrue(activities.any { it.contains("Architecture") })

        val intentCall = FunctionCallPart(
            name = "browse_intent",
            args = mapOf("intent" to JsonPrimitive("todo"))
        )
        val intentResp = agent.executeLocalTool(
            call = intentCall,
            archive = archive,
            projects = emptyList(),
            smartCategories = categories,
            refTable = refTable,
            accessedItemIds = accessed,
            onToolActivity = { activities.add(it) }
        )

        assertEquals("Action", intentResp.response["intent"]!!.jsonPrimitive.content)
        val intentMatches = intentResp.response["matches"]!!.jsonArray
        assertEquals(1, intentMatches.size)
        assertEquals("Build K-Means++ Clustering Pipeline", intentMatches[0].jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals(3, refTable.size)
    }

    @Test
    fun worldChatAgent_executeLocalTool_browseEntityFindSimilarAndReadFullMemory() = runBlocking {
        val enrichedArchive = listOf(
            MemoryItem(
                id = "m1",
                title = "Timber Pavilion Acoustic Study",
                aiSummary = "Notes on warm timber acoustics and daylighting.",
                categoryId = "cat_arch",
                categoryName = "Architecture & Spaces",
                entities = listOf("Dieter Rams", "Zumthor"),
                concepts = listOf("timber", "acoustics"),
                relatedItemIds = listOf("m3"),
                relatedBridges = listOf("Shared architectural lighting and timber framing")
            ),
            MemoryItem(
                id = "m2",
                title = "Minimalist AI Interface Principles",
                aiSummary = "Applying industrial minimalism to agentic UI.",
                categoryId = "cat_ai",
                categoryName = "AI Engineering",
                entities = listOf("dieter rams", "Braun"),
                concepts = listOf("minimalism")
            ),
            MemoryItem(
                id = "m3",
                title = "Modular Kitchen Lighting Spec",
                aiSummary = "Recessed indirect LED strip dimensions.",
                categoryId = "cat_arch",
                categoryName = "Architecture & Spaces",
                entities = listOf("Zumthor"),
                concepts = listOf("lighting")
            )
        )

        val vectors = mapOf(
            "m1" to floatArrayOf(1.0f, 0.0f, 0.0f),
            "m2" to floatArrayOf(0.42f, 0.907f, 0.0f), // cos ~ 0.42 cross-cluster -> echo
            "m3" to floatArrayOf(0.70f, 0.0f, 0.714f)  // cos ~ 0.70 same-cluster -> closely related
        )

        val agent = WorldChatAgent()
        val refTable = mutableListOf<MemoryItem>()
        val accessed = mutableSetOf<String>()
        val activities = mutableListOf<String>()

        // 1. browse_entity
        val entityResp = agent.executeLocalTool(
            call = FunctionCallPart(
                name = "browse_entity",
                args = mapOf("entity" to JsonPrimitive("Dieter Rams"))
            ),
            archive = enrichedArchive,
            projects = emptyList(),
            smartCategories = categories,
            itemVectors = vectors,
            refTable = refTable,
            accessedItemIds = accessed,
            onToolActivity = { activities.add(it) }
        )
        assertEquals("Dieter Rams", entityResp.response["entity"]!!.jsonPrimitive.content)
        assertEquals(2, entityResp.response["total_mentions"]!!.jsonPrimitive.content.toInt())
        assertTrue(entityResp.response["spans_clusters"]!!.jsonPrimitive.content.contains("Architecture & Spaces"))
        assertTrue(entityResp.response["spans_clusters"]!!.jsonPrimitive.content.contains("AI Engineering"))
        assertEquals(2, entityResp.response["matches"]!!.jsonArray.size)

        // 2. find_similar_items by ref in cross_domain mode
        val echoResp = agent.executeLocalTool(
            call = FunctionCallPart(
                name = "find_similar_items",
                args = mapOf(
                    "ref" to JsonPrimitive(1),
                    "mode" to JsonPrimitive("cross_domain")
                )
            ),
            archive = enrichedArchive,
            projects = emptyList(),
            smartCategories = categories,
            itemVectors = vectors,
            refTable = refTable,
            accessedItemIds = accessed,
            onToolActivity = { activities.add(it) }
        )
        val echoNeighbors = echoResp.response["neighbors"]!!.jsonArray
        assertEquals(1, echoNeighbors.size)
        assertEquals("Minimalist AI Interface Principles", echoNeighbors[0].jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals("cross_domain_echo", echoNeighbors[0].jsonObject["tier"]!!.jsonPrimitive.content)

        // 3. find_similar_items by title_query in all mode
        val titleResp = agent.executeLocalTool(
            call = FunctionCallPart(
                name = "find_similar_items",
                args = mapOf(
                    "title_query" to JsonPrimitive("Timber Pavilion"),
                    "mode" to JsonPrimitive("all")
                )
            ),
            archive = enrichedArchive,
            projects = emptyList(),
            smartCategories = categories,
            itemVectors = vectors,
            refTable = refTable,
            accessedItemIds = accessed,
            onToolActivity = { activities.add(it) }
        )
        assertEquals(2, titleResp.response["neighbors"]!!.jsonArray.size)

        // 4. read_full_memory includes entities and linked_memories
        val fullResp = agent.executeLocalTool(
            call = FunctionCallPart(
                name = "read_full_memory",
                args = mapOf("ref" to JsonPrimitive(1))
            ),
            archive = enrichedArchive,
            projects = emptyList(),
            smartCategories = categories,
            itemVectors = vectors,
            refTable = refTable,
            accessedItemIds = accessed,
            onToolActivity = { activities.add(it) }
        )
        assertTrue(fullResp.response["entities"]!!.jsonPrimitive.content.contains("Dieter Rams"))
        assertTrue(fullResp.response["linked_memories"]!!.jsonPrimitive.content.contains("Modular Kitchen Lighting Spec"))

        // 5. Archive World Map annotates bridge entity cluster count
        val worldMap = HybridMemoryRetriever.buildArchiveWorldMap(enrichedArchive)
        assertTrue(worldMap.contains("Dieter Rams (2 · 2 clusters)"))
    }
}
