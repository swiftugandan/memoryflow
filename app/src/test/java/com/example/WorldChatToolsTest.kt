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

        assertEquals("Action", intentResp.response["resolved_intent"]!!.jsonPrimitive.content)
        val intentMatches = intentResp.response["matches"]!!.jsonArray
        assertEquals(1, intentMatches.size)
        assertEquals("Build K-Means++ Clustering Pipeline", intentMatches[0].jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals(3, refTable.size)
    }
}
