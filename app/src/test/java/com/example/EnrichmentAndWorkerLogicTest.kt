package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.RawClusterBucket
import com.example.data.ClassificationState
import com.example.data.MemoryCollision
import com.example.data.MemoryItem
import com.example.domain.InFlightEnrichmentRegistry
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.ItemDetailRoute
import com.example.ui.navigation.ProjectDetailRoute
import com.example.work.AutoClassifyWorkProgress
import com.example.work.AutoClassifyWorker
import com.example.work.WeeklyCollisionWorker
import com.google.firebase.Timestamp
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EnrichmentAndWorkerLogicTest {

    @After
    fun tearDown() {
        InFlightEnrichmentRegistry.clearForTests()
    }

    @Test
    fun inFlightRegistry_enforcesSingleFlightPerItem() {
        assertFalse(InFlightEnrichmentRegistry.tryAcquire(""))
        assertTrue(InFlightEnrichmentRegistry.tryAcquire("item-42"))
        assertTrue(InFlightEnrichmentRegistry.isInFlight("item-42"))
        assertFalse(InFlightEnrichmentRegistry.tryAcquire("item-42"))

        InFlightEnrichmentRegistry.release("item-42")
        assertFalse(InFlightEnrichmentRegistry.isInFlight("item-42"))
        assertTrue(InFlightEnrichmentRegistry.tryAcquire("item-42"))
    }

    @Test
    fun mergeBucketCentroids_averagesAndNormalizesVectors() {
        val b0 = RawClusterBucket(
            clusterIndex = 0,
            itemIds = listOf("a"),
            exemplarTitles = listOf("A"),
            exemplarSnippets = emptyList(),
            topConcepts = emptyList(),
            centroid = floatArrayOf(1f, 0f, 0f)
        )
        val b1 = RawClusterBucket(
            clusterIndex = 1,
            itemIds = listOf("b"),
            exemplarTitles = listOf("B"),
            exemplarSnippets = emptyList(),
            topConcepts = emptyList(),
            centroid = floatArrayOf(0f, 1f, 0f)
        )
        val merged = AutoClassifyWorker.mergeBucketCentroids(listOf(b0, b1), listOf(0, 1))
        assertNotNull(merged)
        val expected = 1f / sqrt(2f)
        assertEquals(expected, merged!![0], 0.001f)
        assertEquals(expected, merged[1], 0.001f)
        assertEquals(0f, merged[2], 0.001f)

        assertNull(AutoClassifyWorker.mergeBucketCentroids(listOf(b0), listOf(99)))
    }

    @Test
    fun selectTargetsForClassification_respectsLocksAndWatermarkContinuation() {
        val watermarkMs = 1_700_000_000_000L
        val locked = MemoryItem(
            id = "locked",
            classificationLocked = true,
            classificationState = ClassificationState.USER_CONFIRMED.value,
            categoryId = "c1",
            updatedAt = Timestamp(Date(watermarkMs - 10_000L))
        )
        val staleBeforeWatermark = MemoryItem(
            id = "stale",
            classificationLocked = false,
            classificationState = ClassificationState.AUTO_APPLIED.value,
            categoryId = "c1",
            updatedAt = Timestamp(Date(watermarkMs - 5_000L))
        )
        val freshAfterWatermark = MemoryItem(
            id = "fresh",
            classificationLocked = false,
            classificationState = ClassificationState.AUTO_APPLIED.value,
            categoryId = "c2",
            updatedAt = Timestamp(Date(watermarkMs + 5_000L))
        )
        val unclassified = MemoryItem(
            id = "unclassified",
            classificationLocked = false,
            classificationState = ClassificationState.UNCLASSIFIED.value,
            updatedAt = Timestamp(Date(watermarkMs + 10_000L))
        )
        val all = listOf(locked, staleBeforeWatermark, freshAfterWatermark, unclassified)

        val forceTargets = AutoClassifyWorker.selectTargetsForClassification(
            allItems = all,
            forceRecluster = true,
            reclusterWatermarkMs = watermarkMs
        ).map { it.id }
        assertEquals(listOf("stale", "fresh", "unclassified"), forceTargets)

        val continuationTargets = AutoClassifyWorker.selectTargetsForClassification(
            allItems = all,
            forceRecluster = false,
            reclusterWatermarkMs = watermarkMs
        ).map { it.id }
        assertEquals(listOf("stale", "unclassified"), continuationTargets)

        val incrementalTargets = AutoClassifyWorker.selectTargetsForClassification(
            allItems = all,
            forceRecluster = false,
            reclusterWatermarkMs = 0L
        ).map { it.id }
        assertEquals(listOf("unclassified"), incrementalTargets)
    }

    @Test
    fun autoClassifyWorkProgress_formatsLocalizedLabels() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val idle = AutoClassifyWorkProgress(isRunning = false, stage = AutoClassifyWorker.STAGE_CLUSTERING)
        assertNull(idle.toUserFacingLabel(context))

        val clustering = AutoClassifyWorkProgress(isRunning = true, stage = AutoClassifyWorker.STAGE_CLUSTERING)
        assertEquals(
            context.getString(R.string.classification_stage_clustering),
            clustering.toUserFacingLabel(context)
        )

        val classifying = AutoClassifyWorkProgress(
            isRunning = true,
            stage = AutoClassifyWorker.STAGE_CLASSIFYING,
            processedCount = 14,
            totalCount = 42
        )
        assertEquals(
            context.getString(R.string.classification_stage_classifying_progress, 14, 42),
            classifying.toUserFacingLabel(context)
        )
    }

    @Test
    fun weeklyCollisionWorker_deduplicatesPairsOrderIndependently() {
        assertEquals("a:b", WeeklyCollisionWorker.canonicalPairKey("b", "a"))
        assertEquals("a:b", WeeklyCollisionWorker.canonicalPairKey("a", "b"))

        val existing = listOf(
            MemoryCollision(id = "c1", itemAId = "z9", itemBId = "a1"),
            MemoryCollision(id = "c2", itemAId = "", itemBId = "x")
        )
        val keys = WeeklyCollisionWorker.buildExistingPairKeys(existing)
        assertEquals(setOf("a1:z9"), keys)
    }

    @Test
    fun typeSafeNavigationRoutes_serializeAndDeserializeCleanly() {
        val itemJson = Json.encodeToString(ItemDetailRoute("mem_123"))
        assertEquals(ItemDetailRoute("mem_123"), Json.decodeFromString<ItemDetailRoute>(itemJson))

        val projJson = Json.encodeToString(ProjectDetailRoute("proj_99"))
        assertEquals(ProjectDetailRoute("proj_99"), Json.decodeFromString<ProjectDetailRoute>(projJson))

        val homeJson = Json.encodeToString(HomeRoute)
        assertEquals(HomeRoute, Json.decodeFromString<HomeRoute>(homeJson))
    }
}
