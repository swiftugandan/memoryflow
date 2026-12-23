package com.example

import com.example.ai.HybridMemoryRetriever
import com.example.ai.LocalMemoryRetriever
import com.example.data.MemoryCollision
import com.example.data.MemoryItem
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import kotlin.random.Random

class RetrievalAndCollisionDiversityTest {

    @Test
    fun selectForChat_loadsUpTo36MemoriesByDefaultInsteadOfCappingAt16() {
        val now = System.currentTimeMillis()
        val archive = (1..60).map { i ->
            MemoryItem(
                id = "mem_$i",
                title = "Design & Architecture Note #$i",
                aiSummary = "Insights on craft, typography, acoustics, and spatial rituals #$i.",
                concepts = listOf("design", "cluster_${i % 6}"),
                categoryId = "cat_${i % 6}",
                createdAt = Timestamp(Date(now - i * 86_400_000L))
            )
        }
        val queryVec = HybridMemoryRetriever.l2Normalize(floatArrayOf(1f, 0f, 0f))
        val itemVectors = archive.associate { item ->
            val idx = item.id.removePrefix("mem_").toInt()
            item.id to HybridMemoryRetriever.l2Normalize(
                floatArrayOf(0.8f, (idx % 10) * 0.05f, 0.2f)
            )
        }

        val hybridSelected = HybridMemoryRetriever.selectForChat(
            queryText = "spatial craft rituals",
            archive = archive,
            queryVector = queryVec,
            itemVectors = itemVectors,
            anchoredItemIds = listOf("mem_55", "mem_58")
        )
        assertEquals(36, hybridSelected.size)
        assertTrue(hybridSelected.any { it.id == "mem_55" })
        assertTrue(hybridSelected.any { it.id == "mem_58" })

        val lexicalSelected = LocalMemoryRetriever.selectForChat(
            queryText = "spatial craft rituals",
            archive = archive,
            anchoredItemIds = listOf("mem_60")
        )
        assertEquals(36, lexicalSelected.size)
        assertTrue(lexicalSelected.any { it.id == "mem_60" })
    }

    @Test
    fun selectCollisionPool_enforcesVertexDisjointPairsAgainstHubMemory() {
        val now = System.currentTimeMillis()
        // Create a classic "hub" memory that is oldest, has a whisper, and sits at ~0.43 cosine
        // from 8 different memories, plus other fresh items that also pair with each other.
        val hub = MemoryItem(
            id = "hub_dominant",
            title = "Universal Creative Principles",
            userWhisper = "My favorite note of all time",
            concepts = listOf("philosophy"),
            categoryId = "cat_hub",
            createdAt = Timestamp(Date(now - 400L * 86_400_000L))
        )

        val spokes = (1..8).map { i ->
            MemoryItem(
                id = "spoke_$i",
                title = "Domain Idea #$i",
                concepts = listOf("topic_$i"),
                categoryId = "cat_$i",
                createdAt = Timestamp(Date(now - i * 10L * 86_400_000L))
            )
        }

        // 9-dim space: axis 0 is the hub axis.
        // Hub = [1, 0, ...]; every spoke has 0.43 on axis 0 (so cos(hub, spoke_i) = 0.43).
        // Each pair of spokes (1,2), (3,4), (5,6), (7,8) shares a small positive component on its own
        // private axis so cos(spoke_{2k-1}, spoke_{2k}) is also ~0.43 (Goldilocks!).
        val vectors = mutableMapOf<String, FloatArray>()
        vectors[hub.id] = FloatArray(13).apply { this[0] = 1f }
        spokes.forEachIndexed { idx, spoke ->
            val raw = FloatArray(13)
            raw[0] = 0.43f
            val pairAxis = 1 + (idx / 2)      // shared within (0,1), (2,3), (4,5), (6,7)
            val privateAxis = 5 + idx          // unique orthogonal axis per spoke
            raw[pairAxis] = 0.495f
            raw[privateAxis] = 0.755f
            vectors[spoke.id] = HybridMemoryRetriever.l2Normalize(raw)
        }

        val selection = HybridMemoryRetriever.selectCollisionPool(
            archive = listOf(hub) + spokes,
            itemVectors = vectors,
            random = Random(42)
        )

        assertTrue("Expected at least 3 vertex-disjoint Goldilocks pairs", selection.goldilocksPairs.size >= 3)
        val allIdsInHints = selection.goldilocksPairs.flatMap { listOf(it.itemA.id, it.itemB.id) }
        // Vertex-disjoint guarantee: NO memory ID can appear more than once across suggested pairs
        assertEquals(
            "No single hub memory may repeat across Goldilocks pair hints",
            allIdsInHints.size,
            allIdsInHints.toSet().size
        )
        assertTrue(
            "Hub memory should appear at most once in suggested pairs",
            allIdsInHints.count { it == hub.id } <= 1
        )
    }

    @Test
    fun selectCollisionPool_deprioritizesPreviouslyFeaturedHubMemories() {
        val now = System.currentTimeMillis()
        val hub = MemoryItem(
            id = "hub_old",
            title = "Old Hub Note",
            userWhisper = "Rich whisper",
            concepts = listOf("craft"),
            categoryId = "cat_a",
            createdAt = Timestamp(Date(now - 365L * 86_400_000L))
        )
        val partner1 = MemoryItem(
            id = "p1",
            title = "Partner One",
            concepts = listOf("sound"),
            categoryId = "cat_b",
            createdAt = Timestamp(Date(now - 5L * 86_400_000L))
        )
        val freshA = MemoryItem(
            id = "fresh_a",
            title = "Botanical Fermentation",
            concepts = listOf("botany"),
            categoryId = "cat_c",
            createdAt = Timestamp(Date(now - 200L * 86_400_000L))
        )
        val freshB = MemoryItem(
            id = "fresh_b",
            title = "Modular Ceramic Kilns",
            concepts = listOf("ceramics"),
            categoryId = "cat_d",
            createdAt = Timestamp(Date(now - 20L * 86_400_000L))
        )

        // Both (hub_old, p1) and (fresh_a, fresh_b) sit at cos = 0.43
        val vectors = mapOf(
            "hub_old" to HybridMemoryRetriever.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f)),
            "p1" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.43f, 0.90f, 0f, 0f)),
            "fresh_a" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0f, 0f, 1f, 0f)),
            "fresh_b" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0f, 0f, 0.43f, 0.90f))
        )

        // Simulate that hub_old was ALREADY featured in an earlier collision
        val priorCollisions = listOf(
            MemoryCollision(id = "c1", itemAId = "hub_old", itemBId = "some_other_item")
        )
        val usageCounts = HybridMemoryRetriever.buildItemUsageCounts(priorCollisions)
        assertEquals(1, usageCounts["hub_old"])

        val selection = HybridMemoryRetriever.selectCollisionPool(
            archive = listOf(hub, partner1, freshA, freshB),
            itemVectors = vectors,
            itemUsageCounts = usageCounts,
            random = Random(7)
        )

        assertTrue(selection.goldilocksPairs.isNotEmpty())
        val topPairIds = setOf(
            selection.goldilocksPairs.first().itemA.id,
            selection.goldilocksPairs.first().itemB.id
        )
        assertEquals(
            "Fresh unused pair must outrank a pair reusing an already-featured hub memory",
            setOf("fresh_a", "fresh_b"),
            topPairIds
        )
        assertFalse(topPairIds.contains("hub_old"))
    }

    @Test
    fun selectCollisionPool_prefersCrossCategoryOverSameCategoryPairs() {
        val now = System.currentTimeMillis()
        val anchor = MemoryItem(
            id = "a",
            title = "Quiet Architecture",
            concepts = listOf("space"),
            categoryId = "cat_arch",
            createdAt = Timestamp(Date(now - 100L * 86_400_000L))
        )
        val sameCat = MemoryItem(
            id = "same_cat",
            title = "Brutalist Concrete Courtyard",
            concepts = listOf("concrete"),
            categoryId = "cat_arch",
            createdAt = Timestamp(Date(now - 10L * 86_400_000L))
        )
        val diffCat = MemoryItem(
            id = "diff_cat",
            title = "Ambient Tape Loops",
            concepts = listOf("audio"),
            categoryId = "cat_music",
            createdAt = Timestamp(Date(now - 10L * 86_400_000L))
        )

        val vectors = mapOf(
            "a" to HybridMemoryRetriever.l2Normalize(floatArrayOf(1f, 0f, 0f)),
            "same_cat" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.43f, 0.90f, 0f)),
            "diff_cat" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.43f, 0f, 0.90f))
        )

        val selection = HybridMemoryRetriever.selectCollisionPool(
            archive = listOf(anchor, sameCat, diffCat),
            itemVectors = vectors,
            random = Random(99)
        )

        val topPairIds = setOf(
            selection.goldilocksPairs.first().itemA.id,
            selection.goldilocksPairs.first().itemB.id
        )
        assertEquals(setOf("a", "diff_cat"), topPairIds)
    }
}
