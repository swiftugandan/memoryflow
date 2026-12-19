package com.example

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.CaptureType
import com.example.data.ClassificationState
import com.example.data.EnrichmentStatus
import com.example.data.HighResImageStore
import com.example.data.ImageHelper
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.local.CachedMemoryEntity
import com.example.data.local.MemoryEmbeddingEntity
import com.example.data.local.SemanticCacheDatabase
import com.example.data.local.VectorBlobCodec
import com.google.firebase.Timestamp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SemanticCacheRobolectricTest {

    private lateinit var context: Context
    private lateinit var database: SemanticCacheDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, SemanticCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun roomSemanticCache_upsertsRoundTripsAndPrunesDeletedItems() = runBlocking {
        val dao = database.semanticCacheDao()
        val uid = "user_alpha"
        val now = System.currentTimeMillis()

        val kept = MemoryItem(
            id = "mem_kept",
            userId = uid,
            type = CaptureType.URL.value,
            title = "Quiet Architecture",
            rawUrl = "https://example.com/quiet",
            userWhisper = "Clerestory daylight reference",
            aiSummary = "Explores natural light and acoustic calm.",
            concepts = listOf("architecture", "daylight"),
            enrichmentStatus = EnrichmentStatus.ENRICHED.value,
            createdAt = Timestamp(Date(now - 10_000L)),
            updatedAt = Timestamp(Date(now))
        )
        val stale = MemoryItem(
            id = "mem_stale",
            userId = uid,
            type = CaptureType.TEXT.value,
            title = "Deleted Scratch Note",
            aiSummary = "Should be removed during reconciliation.",
            concepts = listOf("draft"),
            enrichmentStatus = EnrichmentStatus.ENRICHED.value,
            createdAt = Timestamp(Date(now - 20_000L)),
            updatedAt = Timestamp(Date(now - 20_000L))
        )

        dao.upsertCachedMemories(
            listOf(
                CachedMemoryEntity.fromMemoryItem(uid, kept),
                CachedMemoryEntity.fromMemoryItem(uid, stale)
            )
        )
        val vec = floatArrayOf(0.6f, 0.8f, 0.0f)
        dao.upsertEmbeddings(
            listOf(
                MemoryEmbeddingEntity(
                    userId = uid,
                    itemId = kept.id,
                    contentHash = "hash_kept",
                    modelVersion = "v1",
                    dimensions = vec.size,
                    vectorBlob = VectorBlobCodec.encode(vec),
                    indexedAtEpochMs = now
                ),
                MemoryEmbeddingEntity(
                    userId = uid,
                    itemId = stale.id,
                    contentHash = "hash_stale",
                    modelVersion = "v1",
                    dimensions = vec.size,
                    vectorBlob = VectorBlobCodec.encode(vec),
                    indexedAtEpochMs = now
                )
            )
        )

        val initialCached = dao.getCachedMemories(uid)
        assertEquals(2, initialCached.size)
        val restoredKept = initialCached.first { it.itemId == kept.id }.toMemoryItem()
        assertEquals(kept.title, restoredKept.title)
        assertEquals(kept.concepts, restoredKept.concepts)
        assertEquals(kept.userWhisper, restoredKept.userWhisper)

        // Simulate reconciliation pruning stale remote deletions
        val cloudIds = setOf(kept.id)
        for (entity in initialCached) {
            if (entity.itemId !in cloudIds) {
                dao.deleteCachedMemory(uid, entity.itemId)
                dao.deleteEmbedding(uid, entity.itemId)
            }
        }

        val remainingItems = dao.getCachedMemories(uid)
        val remainingVectors = dao.getEmbeddingsForUser(uid)
        assertEquals(listOf("mem_kept"), remainingItems.map { it.itemId })
        assertEquals(listOf("mem_kept"), remainingVectors.map { it.itemId })
    }

    @Test
    fun imageHelper_enforcesCaptureDirConfinementAndCleansStaleFiles() {
        val capturesDir = File(context.cacheDir, "camera_captures").apply { mkdirs() }
        val freshFile = File(capturesDir, "fresh_capture.jpg").apply { writeText("fresh") }
        val staleFile = File(capturesDir, "stale_capture.jpg").apply {
            writeText("stale")
            setLastModified(System.currentTimeMillis() - 48L * 60L * 60L * 1000L)
        }
        val outsideFile = File(context.cacheDir, "outside_secret.txt").apply { writeText("do not touch") }

        // Valid inside camera_captures
        val resolvedInside = ImageHelper.resolveConfinedCaptureFile(context, freshFile.absolutePath)
        assertNotNull(resolvedInside)
        assertEquals(freshFile.canonicalPath, resolvedInside!!.canonicalPath)

        // Traversal & outside paths must be rejected
        val traversalPath = File(capturesDir, "../outside_secret.txt").absolutePath
        assertNull(ImageHelper.resolveConfinedCaptureFile(context, traversalPath))
        assertNull(ImageHelper.resolveConfinedCaptureFile(context, outsideFile.absolutePath))
        assertNull(ImageHelper.resolveConfinedCaptureFile(context, Uri.fromFile(outsideFile).toString()))

        // Stale cleanup removes only aged files in camera_captures
        ImageHelper.cleanupStaleCaptures(context, maxAgeMs = 24L * 60L * 60L * 1000L)
        assertFalse("Expected stale capture to be deleted", staleFile.exists())
        assertTrue("Expected fresh capture to be preserved", freshFile.exists())
        assertTrue("Expected outside file to remain untouched", outsideFile.exists())

        // Clean up test artifacts
        freshFile.delete()
        outsideFile.delete()
    }

    @Test
    fun highResImageStore_enforcesConfinementAndPrunesLruOverBudget() {
        val uid = "user_highres_test"
        // Pure traversal segments with no safe characters must be rejected
        assertNull(HighResImageStore.resolveImageFile(context, "../..", "item_1"))
        assertNull(HighResImageStore.resolveImageFile(context, uid, "../.."))

        // Mixed traversal attempts are sanitized and remain strictly confined within user's folder
        val userDir = HighResImageStore.resolveUserDir(context, uid)!!
        val confined = HighResImageStore.resolveImageFile(context, uid, "../../evil_item")
        assertNotNull(confined)
        assertTrue(confined!!.canonicalPath.startsWith("${userDir.canonicalPath}${File.separator}"))

        // LRU pruning removes oldest files first until within byte budget
        val now = System.currentTimeMillis()
        val oldest = File(userDir, "old.jpg").apply {
            writeBytes(ByteArray(1024) { 1 })
            setLastModified(now - 30_000L)
        }
        val middle = File(userDir, "mid.jpg").apply {
            writeBytes(ByteArray(1024) { 2 })
            setLastModified(now - 20_000L)
        }
        val newest = File(userDir, "new.jpg").apply {
            writeBytes(ByteArray(1024) { 3 })
            setLastModified(now - 10_000L)
        }

        HighResImageStore.pruneLruIfNeeded(userDir, maxTotalBytes = 1500L)
        assertFalse("Oldest file should be evicted", oldest.exists())
        assertFalse("Middle file should be evicted to fit budget", middle.exists())
        assertTrue("Newest file should remain", newest.exists())

        // Account wipe removes all local high-res files for user
        HighResImageStore.clearForUser(context, uid)
        assertFalse(newest.exists())
    }

    @Test
    fun roomSemanticCache_preservesClassificationFieldsRoundTrip() = runBlocking {
        val dao = database.semanticCacheDao()
        val uid = "user_classify_roundtrip"
        val now = System.currentTimeMillis()
        val item = MemoryItem(
            id = "mem_classified_1",
            userId = uid,
            type = CaptureType.URL.value,
            title = "Quiet Timber Pavilion",
            aiSummary = "Study of cedar acoustics and diffused daylight.",
            concepts = listOf("architecture", "acoustics"),
            categoryId = "cat_spatial",
            categoryName = "Spatial Design",
            intent = MemoryIntent.INSPIRATION.value,
            classificationConfidence = 0.71,
            classificationState = ClassificationState.NEEDS_REVIEW.value,
            classificationLocked = true,
            suggestedProjectId = "proj_studio",
            suggestedProjectReason = "Aligns with your Backyard Studio acoustic ceiling notes.",
            createdAt = Timestamp(Date(now)),
            updatedAt = Timestamp(Date(now))
        )

        dao.upsertCachedMemories(listOf(CachedMemoryEntity.fromMemoryItem(uid, item)))
        val restored = dao.getCachedMemories(uid).single().toMemoryItem()

        assertEquals("cat_spatial", restored.categoryId)
        assertEquals("Spatial Design", restored.categoryName)
        assertEquals(MemoryIntent.INSPIRATION, restored.intentEnum())
        assertEquals(0.71, restored.classificationConfidence ?: 0.0, 0.0001)
        assertEquals(ClassificationState.NEEDS_REVIEW, restored.classificationStateEnum())
        assertTrue(restored.classificationLocked)
        assertEquals("proj_studio", restored.suggestedProjectId)
        assertEquals("Aligns with your Backyard Studio acoustic ceiling notes.", restored.suggestedProjectReason)
    }
}
