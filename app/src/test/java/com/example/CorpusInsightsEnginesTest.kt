package com.example

import com.example.ai.CorpusNeighborhoodEngine
import com.example.ai.EntityIndexEngine
import com.example.ai.LocalBridgeBackfillEngine
import com.example.ai.NeighborTier
import com.example.data.CaptureType
import com.example.data.EnrichmentStatus
import com.example.data.MemoryCollision
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.SmartCategory
import com.example.domain.DailyDotEngine
import com.example.domain.DailyDotKind
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import java.util.TimeZone
import kotlin.math.sqrt

class CorpusInsightsEnginesTest {

    private fun unitVec(vararg values: Float): FloatArray {
        val norm = sqrt(values.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-6f)
        return FloatArray(values.size) { values[it] / norm }
    }

    private fun tsDaysAgo(nowMs: Long, daysAgo: Long): Timestamp =
        Timestamp(Date(nowMs - daysAgo * 86_400_000L))

    // --- EntityIndexEngine ---

    @Test
    fun entityIndex_normalizesCasingFiltersGenericStopsAndDetectsBridgeEntities() {
        val cats = mapOf(
            "cat_design" to SmartCategory(id = "cat_design", name = "Industrial Design"),
            "cat_music" to SmartCategory(id = "cat_music", name = "Audio & Hardware")
        )
        val archive = listOf(
            MemoryItem(
                id = "a1",
                title = "Braun T3 Pocket Radio",
                entities = listOf("Dieter Rams", "Braun", "book", "2024"),
                categoryId = "cat_design",
                categoryName = "Industrial Design"
            ),
            MemoryItem(
                id = "a2",
                title = "OP-1 Field Synth Notes",
                entities = listOf("dieter rams.", "Teenage Engineering", "app"),
                categoryId = "cat_music",
                categoryName = "Audio & Hardware"
            ),
            MemoryItem(
                id = "a3",
                title = "Ten Principles of Good Design",
                entities = listOf("Dieter   Rams", "Vitsœ"),
                categoryId = "cat_design",
                categoryName = "Industrial Design"
            )
        )

        val catalog = EntityIndexEngine.buildCatalog(archive, cats)
        val rams = catalog.first { it.key == "dieter rams" }

        assertEquals("Dieter Rams", rams.displayName)
        assertEquals(3, rams.count)
        assertTrue(rams.isBridgeEntity)
        assertEquals(setOf("cat_design", "cat_music"), rams.clusterIds)
        // Generic stop words and pure numbers must be excluded
        assertTrue(catalog.none { it.key == "book" || it.key == "app" || it.key == "2024" })

        val filtered = EntityIndexEngine.filterArchiveByEntity("dieter rams", archive)
        assertEquals(listOf("a1", "a2", "a3"), filtered.map { it.id })

        val browse = EntityIndexEngine.browseEntityForAgent("Dieter Rams", archive, cats)
        assertEquals(3, browse.totalMentions)
        assertEquals(2, browse.spansClusters.size)
        assertTrue(browse.coOccurringEntities.any { it.equals("Braun", ignoreCase = true) })
    }

    // --- CorpusNeighborhoodEngine ---

    @Test
    fun neighborhoodEngine_partitionsDuplicateRelatedAndCrossDomainEchoAndExcludesBridged() {
        val nowMs = 1_760_000_000_000L
        val cats = mapOf(
            "c_arch" to SmartCategory(id = "c_arch", name = "Architecture"),
            "c_sound" to SmartCategory(id = "c_sound", name = "Acoustics")
        )

        val source = MemoryItem(
            id = "src",
            title = "Timber Acoustic Slats",
            concepts = listOf("timber", "acoustics"),
            entities = listOf("Peter Zumthor"),
            categoryId = "c_arch",
            categoryName = "Architecture",
            createdAt = tsDaysAgo(nowMs, 2)
        )
        val duplicate = MemoryItem(
            id = "dup",
            title = "Timber Acoustic Slats Copy",
            concepts = listOf("timber", "acoustics"),
            categoryId = "c_arch",
            categoryName = "Architecture",
            createdAt = tsDaysAgo(nowMs, 3)
        )
        val related = MemoryItem(
            id = "rel",
            title = "Nordic Wood Joinery",
            concepts = listOf("timber"),
            categoryId = "c_arch",
            categoryName = "Architecture",
            createdAt = tsDaysAgo(nowMs, 10)
        )
        val sameClusterLow = MemoryItem(
            id = "same_low",
            title = "Concrete Courtyard Study",
            concepts = listOf("concrete"),
            categoryId = "c_arch",
            categoryName = "Architecture",
            createdAt = tsDaysAgo(nowMs, 12)
        )
        val echo = MemoryItem(
            id = "echo",
            title = "Concert Hall Reverb Decay",
            concepts = listOf("reverb"),
            entities = listOf("Peter Zumthor"),
            categoryId = "c_sound",
            categoryName = "Acoustics",
            createdAt = tsDaysAgo(nowMs, 60)
        )
        val alreadyBridged = MemoryItem(
            id = "bridged",
            title = "Already Linked Wood Note",
            categoryId = "c_arch",
            categoryName = "Architecture"
        )

        val vectors = mapOf(
            "src" to unitVec(1.0f, 0.0f, 0.0f),
            "dup" to unitVec(0.95f, 0.31f, 0.0f),        // cos ~ 0.95 -> POSSIBLE_DUPLICATE
            "rel" to unitVec(0.68f, 0.73f, 0.0f),        // cos ~ 0.68 -> CLOSELY_RELATED
            "same_low" to unitVec(0.45f, 0.89f, 0.0f),   // cos ~ 0.45 same cluster -> NOT echo
            "echo" to unitVec(0.44f, 0.0f, 0.90f),       // cos ~ 0.44 different cluster -> CROSS_DOMAIN_ECHO
            "bridged" to unitVec(0.90f, 0.43f, 0.0f)     // excluded
        )

        val result = CorpusNeighborhoodEngine.computeForItem(
            source = source,
            archive = listOf(source, duplicate, related, sameClusterLow, echo, alreadyBridged),
            itemVectors = vectors,
            excludedIds = setOf("bridged"),
            categoriesById = cats
        )

        assertFalse(result.isDegradedLexical)
        assertEquals(listOf("dup"), result.duplicates.map { it.item.id })
        assertEquals(NeighborTier.POSSIBLE_DUPLICATE, result.duplicates.first().tier)
        assertEquals(listOf("rel"), result.related.map { it.item.id })
        assertEquals(listOf("echo"), result.echoes.map { it.item.id })
        assertTrue(result.allNeighbors.none { it.item.id == "same_low" })
        assertTrue(result.allNeighbors.none { it.item.id == "bridged" })
        assertTrue(result.echoes.first().rationale.isNotBlank())
    }

    @Test
    fun neighborhoodEngine_fallsBackToLexicalWhenVectorsUnavailable() {
        val source = MemoryItem(
            id = "s1",
            title = "Kyoto Pour-Over Coffee Guide",
            aiSummary = "Single-origin light roast extraction notes.",
            concepts = listOf("coffee", "kyoto", "extraction")
        )
        val match = MemoryItem(
            id = "s2",
            title = "Specialty Coffee Grinder Calibration",
            aiSummary = "Dialing in light roast extraction for pour-over.",
            concepts = listOf("coffee", "extraction")
        )

        val result = CorpusNeighborhoodEngine.computeForItem(
            source = source,
            archive = listOf(source, match),
            itemVectors = emptyMap()
        )

        assertTrue(result.isDegradedLexical)
        assertEquals(listOf("s2"), result.related.map { it.item.id })
        assertTrue(result.related.first().isLexicalFallback)
    }

    // --- LocalBridgeBackfillEngine ---

    @Test
    fun localBridgeBackfill_linksSubstantiveUnlinkedKeepNotesAndSkipsInFlightAndTrivial() {
        val nowMs = 1_760_000_000_000L
        val keepSubstantive = MemoryItem(
            id = "k1",
            type = CaptureType.KEEP.value,
            title = "Espresso Water Chemistry",
            aiSummary = "Magnesium and bicarbonate balance for light roast espresso clarity.",
            concepts = listOf("coffee", "chemistry"),
            enrichmentStatus = EnrichmentStatus.ENRICHED.value,
            createdAt = tsDaysAgo(nowMs, 20),
            updatedAt = tsDaysAgo(nowMs, 10)
        )
        val keepTrivial = MemoryItem(
            id = "k2",
            type = CaptureType.KEEP.value,
            title = "Groceries",
            aiSummary = "Milk, eggs",
            enrichmentStatus = EnrichmentStatus.ENRICHED.value,
            createdAt = tsDaysAgo(nowMs, 5),
            updatedAt = tsDaysAgo(nowMs, 5)
        )
        val keepInFlight = MemoryItem(
            id = "k3",
            type = CaptureType.KEEP.value,
            title = "In-Flight Keep Note",
            aiSummary = "Detailed research note about roasting curves and heat transfer.",
            concepts = listOf("coffee"),
            enrichmentStatus = EnrichmentStatus.ENRICHED.value,
            updatedAt = tsDaysAgo(nowMs, 5)
        )
        val keepRecentlyEdited = MemoryItem(
            id = "k4",
            type = CaptureType.KEEP.value,
            title = "Just Edited Keep Note",
            aiSummary = "Detailed research note edited ten seconds ago.",
            concepts = listOf("coffee"),
            enrichmentStatus = EnrichmentStatus.ENRICHED.value,
            updatedAt = Timestamp(Date(nowMs - 10_000L))
        )
        val targetArticle = MemoryItem(
            id = "u1",
            type = CaptureType.URL.value,
            title = "Specialty Coffee Extraction Guide",
            aiSummary = "Water mineral profiles and grind distribution.",
            concepts = listOf("coffee", "extraction"),
            enrichmentStatus = EnrichmentStatus.ENRICHED.value,
            createdAt = tsDaysAgo(nowMs, 40)
        )

        val archive = listOf(keepSubstantive, keepTrivial, keepInFlight, keepRecentlyEdited, targetArticle)
        assertTrue(LocalBridgeBackfillEngine.isEligibleForBackfill(keepSubstantive))
        assertFalse(LocalBridgeBackfillEngine.isEligibleForBackfill(keepTrivial))

        val fpBefore = LocalBridgeBackfillEngine.unlinkedEligibleFingerprint(archive)
        assertTrue(fpBefore.isNotEmpty())

        val vectors = mapOf(
            "k1" to unitVec(1.0f, 0.0f),
            "k3" to unitVec(0.9f, 0.43f),
            "k4" to unitVec(0.9f, 0.43f),
            "u1" to unitVec(0.85f, 0.52f) // cos = 0.85 >= 0.48
        )

        val patches = LocalBridgeBackfillEngine.computeBackfillPatches(
            archive = archive,
            itemVectors = vectors,
            inFlightIds = setOf("k3"),
            nowMs = nowMs
        )

        assertEquals(listOf("k1"), patches.map { it.itemId })
        assertTrue("u1" in patches.first().relatedItemIds)
        assertTrue(patches.first().relatedItemIds.size <= LocalBridgeBackfillEngine.MAX_LOCAL_BRIDGES)
        assertEquals(patches.first().relatedItemIds.size, patches.first().relatedBridges.size)
        assertTrue(patches.first().relatedBridges.all { it.isNotBlank() })

        val afterArchive = archive.map {
            if (it.id == "k1") it.copy(relatedItemIds = listOf("u1")) else it
        }
        val fpAfter = LocalBridgeBackfillEngine.unlinkedEligibleFingerprint(afterArchive)
        assertNotEquals(fpBefore, fpAfter)
    }

    // --- DailyDotEngine ---

    @Test
    fun dailyDotEngine_computesApi24DayKeyAndQueuesAllSignalsWithKeepSpikeGuard() {
        val utc = TimeZone.getTimeZone("UTC")
        // 2026-12-23T12:00:00Z
        val cal = java.util.Calendar.getInstance(utc).apply {
            set(2026, java.util.Calendar.DECEMBER, 23, 12, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val nowMs = cal.timeInMillis
        assertEquals(20261223, DailyDotEngine.dayKeyFor(nowMs, utc))

        val cats = listOf(
            SmartCategory(id = "c_design", name = "Design"),
            SmartCategory(id = "c_code", name = "Engineering")
        )

        // 4 organic multi-day captures on "Typography" (should trigger TOPIC_MOMENTUM)
        val organicItems = listOf(
            MemoryItem(
                id = "t1", title = "Swiss Grid Typography", concepts = listOf("Typography"),
                entities = listOf("Josef Muller"), categoryId = "c_design", categoryName = "Design",
                createdAt = tsDaysAgo(nowMs, 1)
            ),
            MemoryItem(
                id = "t2", title = "Variable Font Hinting", concepts = listOf("Typography"),
                entities = listOf("Josef Muller"), categoryId = "c_code", categoryName = "Engineering",
                createdAt = tsDaysAgo(nowMs, 2)
            ),
            MemoryItem(
                id = "t3", title = "Editorial Kerning Rules", concepts = listOf("Typography"),
                entities = listOf("Josef Muller"), categoryId = "c_design", categoryName = "Design",
                createdAt = tsDaysAgo(nowMs, 4)
            ),
            MemoryItem(
                id = "t4", title = "Optical Size Scaling", concepts = listOf("Typography"),
                categoryId = "c_design", categoryName = "Design",
                createdAt = tsDaysAgo(nowMs, 6)
            )
        )
        // Old memory 90 days ago for TIME_CAPSULE_ECHO
        val oldEcho = MemoryItem(
            id = "old1",
            title = "Letterpress Type Specimen 1968",
            concepts = listOf("letterpress"),
            categoryId = "c_design",
            categoryName = "Design",
            createdAt = tsDaysAgo(nowMs, 90)
        )
        // Project anchor + unlinked recent candidate for PROJECT_BRIDGE
        val projAnchor = MemoryItem(
            id = "p_anchor",
            title = "Studio Lighting Plan",
            categoryId = "c_design",
            createdAt = tsDaysAgo(nowMs, 30)
        )
        val projCandidate = MemoryItem(
            id = "p_cand",
            title = "Warm Diffuser LED Strip",
            categoryId = "c_design",
            createdAt = tsDaysAgo(nowMs, 3)
        )
        val project = ProjectLens(
            id = "proj_1",
            title = "Studio Redesign",
            status = ProjectStatus.IN_PROGRESS.value,
            pinnedItemIds = listOf("p_anchor")
        )
        val collision = MemoryCollision(
            id = "col_1",
            itemAId = "t1",
            itemATitle = "Swiss Grid Typography",
            itemBId = "old1",
            itemBTitle = "Letterpress Type Specimen 1968",
            headline = "Swiss grids meet tactile letterpress",
            synthesis = "Combine mathematical grids with physical print texture."
        )

        val archive = organicItems + listOf(oldEcho, projAnchor, projCandidate)
        val vectors = mapOf(
            "t1" to unitVec(1.0f, 0.0f, 0.0f),
            "old1" to unitVec(0.60f, 0.80f, 0.0f),        // cos = 0.60 in [0.42, 0.78]
            "p_anchor" to unitVec(0.0f, 0.0f, 1.0f),
            "p_cand" to unitVec(0.0f, 0.40f, 0.916f)      // cos = 0.916 >= 0.48
        )

        val queue = DailyDotEngine.computeQueue(
            archive = archive,
            projects = listOf(project),
            collisions = listOf(collision),
            smartCategories = cats,
            itemVectors = vectors,
            nowMs = nowMs,
            timeZone = utc
        )

        val kinds = queue.map { it.kind }
        assertTrue(DailyDotKind.COLLISION_SPARK in kinds)
        assertTrue(DailyDotKind.TOPIC_MOMENTUM in kinds)
        assertTrue(DailyDotKind.TIME_CAPSULE_ECHO in kinds)
        assertTrue(DailyDotKind.PROJECT_BRIDGE in kinds)
        assertTrue(DailyDotKind.BRIDGE_ENTITY in kinds)

        // Dismissing the first card cycles cleanly to the next card
        val firstId = queue.first().id
        val nextQueue = DailyDotEngine.computeQueue(
            archive = archive,
            projects = listOf(project),
            collisions = listOf(collision),
            smartCategories = cats,
            itemVectors = vectors,
            dismissedIdsToday = setOf(firstId),
            nowMs = nowMs,
            timeZone = utc
        )
        assertEquals(queue.size - 1, nextQueue.size)
        assertTrue(nextQueue.none { it.id == firstId })
    }

    @Test
    fun dailyDotEngine_suppressesTopicMomentumForBulkKeepImportSpike() {
        val utc = TimeZone.getTimeZone("UTC")
        val nowMs = 1_760_000_000_000L
        // 12 Keep notes all imported within the same 30 seconds -> bulk spike, must NOT trigger momentum
        val bulkKeepNotes = (1..12).map { i ->
            MemoryItem(
                id = "bk_$i",
                type = CaptureType.KEEP.value,
                title = "Imported Recipe $i",
                concepts = listOf("Pasta"),
                createdAt = Timestamp(Date(nowMs - 60_000L + i * 1_000L))
            )
        }

        val queue = DailyDotEngine.computeQueue(
            archive = bulkKeepNotes,
            projects = emptyList(),
            collisions = emptyList(),
            smartCategories = emptyList(),
            itemVectors = emptyMap(),
            nowMs = nowMs,
            timeZone = utc
        )

        assertTrue(queue.none { it.kind == DailyDotKind.TOPIC_MOMENTUM })
    }

    @Test
    fun neighborhoodEngine_appliesLowerThresholdOnlyToUncategorizedPairs() {
        val source = MemoryItem(
            id = "src",
            title = "Categorized Source",
            categoryId = "cat_a",
            categoryName = "Theme A"
        )
        val sameCatMid = MemoryItem(
            id = "same_mid",
            title = "Categorized Same Cluster",
            categoryId = "cat_a",
            categoryName = "Theme A"
        )
        val uncatMid = MemoryItem(
            id = "uncat_mid",
            title = "Uncategorized Neighbor",
            categoryId = null
        )
        val vectors = mapOf(
            "src" to unitVec(1.0f, 0.0f),
            "same_mid" to unitVec(0.50f, 0.866f),  // cos = 0.50, categorized same cluster -> excluded
            "uncat_mid" to unitVec(0.50f, -0.866f) // cos = 0.50, uncategorized -> closely related
        )

        val res = CorpusNeighborhoodEngine.computeForItem(
            source = source,
            archive = listOf(source, sameCatMid, uncatMid),
            itemVectors = vectors
        )
        assertEquals(listOf("uncat_mid"), res.related.map { it.item.id })
        assertTrue(res.allNeighbors.none { it.item.id == "same_mid" })
    }

    @Test
    fun localBridgeBackfill_isolatedLeadingKeepNoteDoesNotStarveSubsequentBatchItems() {
        val nowMs = 1_760_000_000_000L
        val isolatedKeep = MemoryItem(
            id = "k_iso",
            type = CaptureType.KEEP.value,
            title = "Isolated Keep Note",
            aiSummary = "An isolated note with zero close neighbors anywhere in the corpus.",
            concepts = listOf("unique"),
            enrichmentStatus = EnrichmentStatus.ENRICHED.value,
            updatedAt = tsDaysAgo(nowMs, 5)
        )
        val matchableKeep = MemoryItem(
            id = "k_match",
            type = CaptureType.KEEP.value,
            title = "Matchable Keep Note",
            aiSummary = "Substantive note that clearly matches a saved article.",
            concepts = listOf("design"),
            enrichmentStatus = EnrichmentStatus.ENRICHED.value,
            updatedAt = tsDaysAgo(nowMs, 5)
        )
        val target = MemoryItem(
            id = "u_target",
            type = CaptureType.URL.value,
            title = "Saved Design Article",
            aiSummary = "Core industrial design principles.",
            concepts = listOf("design"),
            enrichmentStatus = EnrichmentStatus.ENRICHED.value
        )
        val vectors = mapOf(
            "k_iso" to unitVec(0.0f, 0.0f, 1.0f),
            "k_match" to unitVec(1.0f, 0.0f, 0.0f),
            "u_target" to unitVec(0.90f, 0.436f, 0.0f)
        )

        val patches = LocalBridgeBackfillEngine.computeBackfillPatches(
            archive = listOf(isolatedKeep, matchableKeep, target),
            itemVectors = vectors,
            maxItems = 1,
            nowMs = nowMs
        )
        assertEquals(listOf("k_match"), patches.map { it.itemId })
        assertEquals(listOf("u_target"), patches.first().relatedItemIds)
    }
}
