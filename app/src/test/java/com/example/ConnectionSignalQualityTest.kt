package com.example

import com.example.ai.ConnectionSignalEvaluator
import com.example.ai.CorpusNeighborhoodEngine
import com.example.ai.EntityIndexEngine
import com.example.ai.HybridMemoryRetriever
import com.example.ai.LocalBridgeBackfillEngine
import com.example.data.CaptureType
import com.example.data.EnrichmentStatus
import com.example.data.MemoryCollision
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.SmartCategory
import com.example.domain.CorpusInsightsStore
import com.example.domain.DailyDotEngine
import com.example.domain.DailyDotKind
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure JVM unit tests verifying that all connection-surfacing engines reject low-signal noise:
 * - Trivial stubs, failed empty captures, and placeholder titles
 * - Generic meta-tags ("inspiration", "notes", "podcast", "recipe")
 * - Embedding-space anisotropy / hubness on denser corpora
 * - Weak uncorroborated semantic echoes & backfill bridges
 * - Generic LLM filler rationales & ungrounded project auto-routing
 * - Single-pair uncorroborated cross-cluster noise and ubiquitous entity hubs
 */
class ConnectionSignalQualityTest {

    private fun unitVec(vararg values: Float): FloatArray {
        val norm = sqrt(values.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-6f)
        return FloatArray(values.size) { values[it] / norm }
    }

    private fun tsDaysAgo(nowMs: Long, daysAgo: Long): Timestamp =
        Timestamp(Date(nowMs - daysAgo * 86_400_000L))

    @Test
    fun evaluator_rejectsFailedEmptyStubsAndPlaceholderTitles_acceptsSubstantiveItems() {
        val failedStub = MemoryItem(
            id = "stub1",
            title = "Saved Memory",
            aiSummary = "Saved in archive. Open in MemoryFlow to retry enrichment.",
            enrichmentStatus = EnrichmentStatus.FAILED.value
        )
        val groceryStub = MemoryItem(
            id = "stub2",
            title = "Groceries",
            aiSummary = "Milk, eggs"
        )
        val substantive = MemoryItem(
            id = "rich1",
            title = "Kanso Silence in Tea Rooms",
            aiSummary = "Eliminating visual clutter allows natural daylight to carry the room's rhythm.",
            concepts = listOf("Minimalism", "Daylight")
        )

        assertFalse(ConnectionSignalEvaluator.isSubstantiveForConnections(failedStub))
        assertFalse(ConnectionSignalEvaluator.isSubstantiveForConnections(groceryStub))
        assertTrue(ConnectionSignalEvaluator.isSubstantiveForConnections(substantive))
    }

    @Test
    fun evaluator_filtersGenericStopConceptsAndEntities_preservesDomainTerms() {
        assertTrue(ConnectionSignalEvaluator.isGenericConcept("Inspiration"))
        assertTrue(ConnectionSignalEvaluator.isGenericConcept("Notes"))
        assertTrue(ConnectionSignalEvaluator.isGenericConcept("article"))
        assertFalse(ConnectionSignalEvaluator.isGenericConcept("Typography"))
        assertFalse(ConnectionSignalEvaluator.isGenericConcept("Quiet Architecture"))

        assertEquals("", EntityIndexEngine.normalizeKey("Podcast"))
        assertEquals("", EntityIndexEngine.normalizeKey("Newsletter"))
        assertEquals("", EntityIndexEngine.normalizeKey("Checklist"))
        assertEquals("dieter rams", EntityIndexEngine.normalizeKey("Dieter Rams"))
    }

    @Test
    fun evaluator_rejectsGenericFillerAndUngroundedLlmBridges() {
        val source = MemoryItem(
            id = "s1",
            title = "Nordic Timber Joinery",
            aiSummary = "Interlocking dry-fit beech mortises eliminate steel fasteners in damp climates.",
            concepts = listOf("Timber Joinery")
        )
        val target = MemoryItem(
            id = "t1",
            title = "Sourdough Cold Fermentation",
            aiSummary = "Retarding dough at 4C develops complex lactic acidity and blistered crust.",
            concepts = listOf("Fermentation")
        )

        // Generic filler rationale must fail
        assertFalse(ConnectionSignalEvaluator.isHighSignalRationale("This relates to your project."))
        assertFalse(ConnectionSignalEvaluator.isHighSignalRationale("Short note"))
        assertTrue(
            ConnectionSignalEvaluator.isHighSignalRationale(
                "Both rely on slow passive material tension rather than mechanical force."
            )
        )

        // Low-strength LLM bridge rejected
        assertFalse(
            ConnectionSignalEvaluator.isHighSignalLlmBridge(
                source = source,
                target = target,
                reason = "Both explore careful patience and craft in everyday materials.",
                llmStrength = 0.55
            )
        )

        // Orthogonal vectors + no corroboration + moderate conviction rejected
        assertFalse(
            ConnectionSignalEvaluator.isHighSignalLlmBridge(
                source = source,
                target = target,
                reason = "Both explore careful patience and craft in everyday materials.",
                llmStrength = 0.78,
                sourceVector = unitVec(1f, 0f, 0f),
                targetVector = unitVec(0f, 1f, 0f)
            )
        )

        // High semantic cosine (0.68, distinct non-duplicate) + strong concrete rationale passes
        assertTrue(
            ConnectionSignalEvaluator.isHighSignalLlmBridge(
                source = source,
                target = target,
                reason = "Both rely on slow passive material equilibrium rather than mechanical force.",
                llmStrength = 0.84,
                sourceVector = unitVec(1f, 0f, 0f),
                targetVector = unitVec(0.68f, 0.733f, 0f)
            )
        )
    }

    @Test
    fun evaluator_calibratesProjectConfidenceDownWhenUngrounded() {
        val project = ProjectLens(
            id = "p1",
            title = "Quiet Ceramic Tea Brand",
            subtitle = "Hand-thrown stoneware teapots and stoneware glaze experiments",
            brainDump = "Exploring ash glazes, shino kilns, and tactile matte handles",
            pinnedItemIds = listOf("pin1")
        )
        val itemVectors = mapOf(
            "pin1" to unitVec(1f, 0f, 0f, 0f)
        )

        // Completely unrelated capture with overconfident LLM score 0.90 must be capped below suggestion floor (0.62)
        val ungrounded = ConnectionSignalEvaluator.calibrateProjectConfidence(
            llmConfidence = 0.90,
            captureText = "Kubernetes pod autoscaling metrics and cluster ingress timeouts",
            captureVector = unitVec(0f, 1f, 0f, 0f),
            project = project,
            itemVectors = itemVectors
        )
        assertTrue("Ungrounded capture must not auto-link; got $ungrounded", ungrounded < 0.62)

        // Strongly aligned capture with high cosine + lexical overlap stays above auto-link (0.80)
        val grounded = ConnectionSignalEvaluator.calibrateProjectConfidence(
            llmConfidence = 0.90,
            captureText = "Wood-fired stoneware ash glaze temperature curves for ceramic teapots",
            captureVector = unitVec(0.92f, 0.39f, 0f, 0f),
            project = project,
            itemVectors = itemVectors
        )
        assertTrue("Grounded capture should remain auto-linkable; got $grounded", grounded >= 0.80)
    }

    @Test
    fun neighborhoodEngine_suppressesWeakUncorroboratedEchoesAndDenseBaselineNoise() {
        val source = MemoryItem(
            id = "src",
            title = "Concrete Courtyard Acoustics",
            aiSummary = "Board-formed concrete walls soften street noise through stepped baffles.",
            categoryId = "cat_arch",
            categoryName = "Quiet Architecture",
            concepts = listOf("Acoustics")
        )
        val weakUncorroborated = MemoryItem(
            id = "weak_echo",
            title = "Winter Marathon Pacing",
            aiSummary = "Negative splits preserve glycogen stores past mile twenty.",
            categoryId = "cat_run",
            categoryName = "Endurance",
            concepts = listOf("Marathon")
        )
        val trivialStub = MemoryItem(
            id = "stub",
            title = "Saved Memory",
            aiSummary = "Saved in archive. Open in MemoryFlow to retry enrichment.",
            enrichmentStatus = EnrichmentStatus.FAILED.value
        )

        // Cosine = 0.42 without corroboration must be suppressed (floor is 0.48 uncorroborated)
        val vectors = mapOf(
            "src" to unitVec(1f, 0f, 0f),
            "weak_echo" to unitVec(0.42f, 0.907f, 0f),
            "stub" to unitVec(0.95f, 0.31f, 0f)
        )
        val result = CorpusNeighborhoodEngine.computeForItem(
            source = source,
            archive = listOf(source, weakUncorroborated, trivialStub),
            itemVectors = vectors
        )
        assertTrue("Weak uncorroborated echo should be suppressed", result.echoes.isEmpty())
        assertTrue("Trivial failed stub should never surface as related/duplicate", result.related.isEmpty() && result.duplicates.isEmpty())

        // Dense anisotropic corpus: 10 items all sitting near cosine ~0.62 to source;
        // a 0.65 neighbor barely above the 0.62 local median must be suppressed.
        val denseArchive = mutableListOf(source)
        val denseVectors = mutableMapOf("src" to unitVec(1f, 0f, 0f))
        for (i in 1..9) {
            val id = "bg_$i"
            denseArchive.add(
                MemoryItem(
                    id = id,
                    title = "Background Note $i on Everyday Routines",
                    aiSummary = "Generic daily reflection number $i about scheduling and focus.",
                    categoryId = "cat_arch",
                    concepts = listOf("Topic$i")
                )
            )
            denseVectors[id] = unitVec(0.62f, 0.784f, 0f)
        }
        val mediocre = MemoryItem(
            id = "mediocre",
            title = "Another Routine Check-In",
            aiSummary = "Notes on planning the upcoming quarter and inbox hygiene.",
            categoryId = "cat_arch",
            concepts = listOf("Planning")
        )
        denseArchive.add(mediocre)
        denseVectors["mediocre"] = unitVec(0.65f, 0.759f, 0f)

        val denseNeighborhood = CorpusNeighborhoodEngine.computeForItem(
            source = source,
            archive = denseArchive,
            itemVectors = denseVectors
        )
        assertTrue(
            "Anisotropic mediocre neighbor barely above corpus median should be filtered",
            denseNeighborhood.related.none { it.item.id == "mediocre" }
        )
    }

    @Test
    fun neighborhoodEngine_lexicalFallbackRejectsSingleGenericConceptOverlap() {
        val a = MemoryItem(
            id = "a",
            title = "Espresso Extraction Yield",
            aiSummary = "Dialing grinder burrs for twenty percent extraction.",
            concepts = listOf("Inspiration", "Coffee")
        )
        val b = MemoryItem(
            id = "b",
            title = "Nordic Wool Sweaters",
            aiSummary = "Hand-knitted Icelandic lopi wool insulates in freezing drizzle.",
            concepts = listOf("Inspiration", "Textiles")
        )
        val result = CorpusNeighborhoodEngine.computeForItem(
            source = a,
            archive = listOf(a, b),
            itemVectors = emptyMap()
        )
        assertTrue(result.related.isEmpty())
        assertTrue(result.echoes.isEmpty())
    }

    @Test
    fun localBridgeBackfill_enforcesHigherFloorAndTargetHubCap() {
        val now = 1_750_000_000_000L
        val targetHub = MemoryItem(
            id = "hub",
            type = CaptureType.KEEP.value,
            enrichmentStatus = EnrichmentStatus.ENRICHED.value,
            title = "Acoustic Timber Craft",
            aiSummary = "Resonant cedar panels and warm tactile joinery in minimalist studios.",
            concepts = listOf("Timber", "Acoustics"),
            relatedItemIds = listOf("already_linked"),
            updatedAt = tsDaysAgo(now, 10)
        )
        val weakUnrelated = MemoryItem(
            id = "weak",
            type = CaptureType.KEEP.value,
            enrichmentStatus = EnrichmentStatus.ENRICHED.value,
            title = "Tax Filing Deadlines",
            aiSummary = "Quarterly estimated tax schedule and form reminders for independent work.",
            concepts = listOf("Taxes"),
            updatedAt = tsDaysAgo(now, 10)
        )
        val items = mutableListOf(targetHub, weakUnrelated)
        val vectors = mutableMapOf(
            "hub" to unitVec(1f, 0f, 0f),
            "weak" to unitVec(0.50f, 0.866f, 0f) // below 0.56 floor
        )
        for (i in 1..6) {
            val id = "src_$i"
            items.add(
                MemoryItem(
                    id = id,
                    type = CaptureType.KEEP.value,
                    enrichmentStatus = EnrichmentStatus.ENRICHED.value,
                    title = "Timber Study $i",
                    aiSummary = "Cedar acoustic panel joint study number $i with mortise detailing.",
                    concepts = listOf("Timber"),
                    updatedAt = tsDaysAgo(now, 10)
                )
            )
            vectors[id] = unitVec(0.84f, 0.54f, 0f)
        }

        val patches = LocalBridgeBackfillEngine.computeBackfillPatches(
            archive = items,
            itemVectors = vectors,
            nowMs = now
        )

        assertTrue("Weak cosine 0.50 item should not get a local bridge", patches.none { it.itemId == "weak" })
        val incomingToHub = patches.count { "hub" in it.relatedItemIds }
        assertTrue("Incoming bridges to a single hub must be capped <= 4; got $incomingToHub", incomingToHub <= 4)
    }

    @Test
    fun corpusInsights_excludesGenericThemesAndUncorroboratedSinglePairCrossBridges() {
        val now = 1_750_000_000_000L
        val archive = listOf(
            MemoryItem(
                id = "m1", title = "Note One", aiSummary = "Long form architectural lighting observations.",
                categoryId = "c1", categoryName = "Architecture", concepts = listOf("Inspiration", "Daylight"),
                createdAt = tsDaysAgo(now, 1)
            ),
            MemoryItem(
                id = "m2", title = "Note Two", aiSummary = "Detailed ceramic glaze studio trials.",
                categoryId = "c2", categoryName = "Ceramics", concepts = listOf("Inspiration", "Stoneware"),
                createdAt = tsDaysAgo(now, 2)
            ),
            MemoryItem(
                id = "m3", title = "Note Three", aiSummary = "Mechanical keyboard switch acoustics.",
                categoryId = "c3", categoryName = "Hardware", concepts = listOf("Inspiration", "Switches"),
                createdAt = tsDaysAgo(now, 3)
            )
        )

        val themes = CorpusInsightsStore.detectRecurringThemes(archive)
        assertTrue("Generic 'Inspiration' tag must never surface as a recurring theme", themes.none { it.theme.equals("Inspiration", true) })

        // Single vector pair at 0.70 (below 0.76 floor) with no shared entities/concepts must NOT form a bridge
        val cats = listOf(
            SmartCategory(id = "c1", name = "Architecture"),
            SmartCategory(id = "c2", name = "Ceramics")
        )
        val entityCatalog = EntityIndexEngine.buildCatalog(archive, cats.associateBy { it.id })
        val weakVecs = mapOf(
            "m1" to unitVec(1f, 0f, 0f),
            "m2" to unitVec(0.70f, 0.714f, 0f)
        )
        val bridges = CorpusInsightsStore.detectCrossClusterBridges(
            archive = archive,
            categories = cats,
            entityCatalog = entityCatalog,
            itemVectors = weakVecs
        )
        assertTrue("Weak 0.70 uncorroborated pair should not create a cross-cluster bridge", bridges.isEmpty())
    }

    @Test
    fun dailyDotEngine_suppressesGenericMomentumWeakEchoesAndLowSignalCollisions() {
        val now = 1_750_000_000_000L
        val recentA = MemoryItem(
            id = "r1",
            title = "Espresso Ratio Log",
            aiSummary = "Adjusting brew ratio for washed Ethiopian light roast beans.",
            concepts = listOf("Notes", "Coffee"),
            createdAt = tsDaysAgo(now, 1)
        )
        val recentB = MemoryItem(
            id = "r2",
            title = "Cycling Climb Cadence",
            aiSummary = "Maintaining eighty-five rpm on steep alpine switchbacks.",
            concepts = listOf("Notes", "Cycling"),
            createdAt = tsDaysAgo(now, 2)
        )
        val oldWeak = MemoryItem(
            id = "old1",
            title = "Ancient Roman Aqueducts",
            aiSummary = "Gravity-fed masonry channels carried mountain water for miles.",
            concepts = listOf("History"),
            createdAt = tsDaysAgo(now, 60)
        )
        val lowSignalCollision = MemoryCollision(
            id = "bad_col",
            itemAId = "r1",
            itemATitle = "Espresso Ratio Log",
            itemBId = "r2",
            itemBTitle = "Cycling Climb Cadence",
            headline = "Short",
            synthesis = "Combine these two ideas for innovation."
        )
        val vectors = mapOf(
            "r1" to unitVec(1f, 0f, 0f),
            "r2" to unitVec(0f, 1f, 0f),
            "old1" to unitVec(0.45f, 0.893f, 0f) // below 0.58 uncorroborated time-capsule floor
        )

        val candidates = DailyDotEngine.computeQueue(
            archive = listOf(recentA, recentB, oldWeak),
            projects = emptyList(),
            collisions = listOf(lowSignalCollision),
            smartCategories = emptyList(),
            itemVectors = vectors,
            nowMs = now
        )

        assertTrue("Low-signal filler collision should be excluded", candidates.none { it.kind == DailyDotKind.COLLISION_SPARK })
        assertTrue("Generic 'Notes' concept must not trigger topic momentum", candidates.none { it.kind == DailyDotKind.TOPIC_MOMENTUM })
        assertTrue("Weak 0.45 uncorroborated time-capsule echo must be suppressed", candidates.none { it.kind == DailyDotKind.TIME_CAPSULE_ECHO })
    }

    @Test
    fun hybridRetriever_collisionPoolFiltersTrivialStubsAndWeakNoisePairs() {
        val richA = MemoryItem(
            id = "a",
            title = "Timber Pavilion Acoustics",
            aiSummary = "Slatted cedar baffles tune reverberation time for chamber concerts.",
            categoryId = "cat_arch",
            concepts = listOf("Acoustics")
        )
        val richB = MemoryItem(
            id = "b",
            title = "Analog Tape Delay Loops",
            aiSummary = "Warm magnetic saturation softens repeating harmonic overtones.",
            categoryId = "cat_music",
            concepts = listOf("Tape Loops")
        )
        val stub = MemoryItem(
            id = "stub",
            title = "Saved Memory",
            aiSummary = "Saved in archive. Open in MemoryFlow to retry enrichment.",
            enrichmentStatus = EnrichmentStatus.FAILED.value
        )

        // Cosine 0.30 is below the tightened 0.36 Goldilocks floor
        val vectors = mapOf(
            "a" to unitVec(1f, 0f, 0f),
            "b" to unitVec(0.30f, 0.954f, 0f),
            "stub" to unitVec(0.48f, 0.877f, 0f)
        )
        val selection = HybridMemoryRetriever.selectCollisionPool(
            archive = listOf(richA, richB, stub),
            itemVectors = vectors,
            random = Random(42)
        )

        assertFalse("Failed stub should be filtered out of collision pool", selection.pool.any { it.id == "stub" })
        assertTrue("Weak 0.30 pair should be excluded from Goldilocks pairs", selection.goldilocksPairs.isEmpty())
    }
}
