package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CachedMemoryEntity
import com.example.data.local.FtsQueryBuilder
import com.example.data.local.MemoryEdgeEntity
import com.example.data.local.PendingDeleteEntity
import com.example.data.local.SemanticCacheDatabase
import com.example.data.local.VectorBlobCodec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SemanticCacheRoomTest {

    private fun sampleEntity(
        userId: String = "user_1",
        itemId: String,
        title: String,
        aiSummary: String = "",
        rawText: String? = null,
        conceptsJson: String = "[]",
        createdAtEpochMs: Long = 1000L
    ): CachedMemoryEntity = CachedMemoryEntity(
        userId = userId,
        itemId = itemId,
        type = "text",
        title = title,
        rawUrl = null,
        sourceDomain = null,
        rawText = rawText,
        imageUrl = null,
        imageBase64Thumbnail = null,
        userWhisper = null,
        aiSummary = aiSummary,
        aestheticOrTone = null,
        conceptsJson = conceptsJson,
        entitiesJson = "[]",
        nuggetsJson = "[]",
        relatedItemIdsJson = "[]",
        relatedBridgesJson = "[]",
        enrichmentStatus = "enriched",
        bookmarked = false,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = createdAtEpochMs
    )

    @Test
    fun ftsQueryBuilder_sanitizesOperatorsAndSpecialSyntax() {
        assertEquals("brutalist* architecture* 1970*", FtsQueryBuilder.buildMatchQuery("Brutalist AND \"architecture\" (1970)!"))
        assertEquals("kyoto* ramen* tokyo*", FtsQueryBuilder.buildMatchQuery("kyoto:ramen* -tokyo OR NOT"))
        assertNull(FtsQueryBuilder.buildMatchQuery("a ! ? AND OR"))
    }

    @Test
    fun fts4Index_searchesAndStaysSyncedOnUpdateAndDelete() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SemanticCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.semanticCacheDao()
            dao.upsertCachedMemories(
                listOf(
                    sampleEntity(
                        itemId = "m1",
                        title = "Tokyo Brutalist Concrete",
                        aiSummary = "Notes on Tadao Ando churches and shadow geometry",
                        createdAtEpochMs = 2000L
                    ),
                    sampleEntity(
                        itemId = "m2",
                        title = "Sourdough Hydration Log",
                        aiSummary = "78% hydration country loaf fermentation schedule",
                        createdAtEpochMs = 3000L
                    ),
                    sampleEntity(
                        userId = "other_user",
                        itemId = "m3",
                        title = "Brutalist Concrete Tower",
                        aiSummary = "Belongs to another user",
                        createdAtEpochMs = 4000L
                    )
                )
            )

            val brutalistQuery = FtsQueryBuilder.buildMatchQuery("brutalist")!!
            val hits = dao.searchCachedMemoryIdsFts("user_1", brutalistQuery, limit = 10)
            assertEquals(listOf("m1"), hits)

            // Updating title updates FTS4 via triggers
            dao.upsertCachedMemories(
                listOf(
                    sampleEntity(
                        itemId = "m1",
                        title = "Kyoto Timber Pavilions",
                        aiSummary = "Warm cedar joinery notes",
                        createdAtEpochMs = 2000L
                    )
                )
            )
            assertTrue(dao.searchCachedMemoryIdsFts("user_1", brutalistQuery, limit = 10).isEmpty())
            assertEquals(
                listOf("m1"),
                dao.searchCachedMemoryIdsFts("user_1", FtsQueryBuilder.buildMatchQuery("cedar")!!, limit = 10)
            )

            // Deleting item removes it from FTS4 via triggers
            dao.deleteCachedMemory("user_1", "m1")
            assertTrue(
                dao.searchCachedMemoryIdsFts("user_1", FtsQueryBuilder.buildMatchQuery("cedar")!!, limit = 10).isEmpty()
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun pendingDeletes_persistsAndRemovesEntriesByUser() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SemanticCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.semanticCacheDao()
            val itemDel = PendingDeleteEntity.create("user_1", PendingDeleteEntity.TYPE_ITEM, "item_42", 100L)
            val projDel = PendingDeleteEntity.create("user_1", PendingDeleteEntity.TYPE_PROJECT, "proj_7", 200L)
            val otherDel = PendingDeleteEntity.create("user_2", PendingDeleteEntity.TYPE_ITEM, "item_99", 300L)

            dao.upsertPendingDeletes(listOf(itemDel, projDel, otherDel))
            val user1List = dao.getPendingDeletesForUser("user_1")
            assertEquals(listOf("item_42", "proj_7"), user1List.map { it.targetId })

            dao.deletePendingDelete(itemDel.key)
            assertEquals(listOf("proj_7"), dao.getPendingDeletesForUser("user_1").map { it.targetId })
            assertEquals(listOf("item_99"), dao.getPendingDeletesForUser("user_2").map { it.targetId })
        } finally {
            db.close()
        }
    }

    @Test
    fun migration2To3_preservesEmbeddingsAndRebuildsFts4Index() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_v2_to_v3.db"
        context.deleteDatabase(dbName)

        // Create a real v2 SQLite database matching SemanticCacheDatabase v2 schema
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            rawDb.execSQL(
                """
                CREATE TABLE `cached_memories` (
                    `userId` TEXT NOT NULL,
                    `itemId` TEXT NOT NULL,
                    `type` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `rawUrl` TEXT,
                    `sourceDomain` TEXT,
                    `rawText` TEXT,
                    `imageUrl` TEXT,
                    `imageBase64Thumbnail` TEXT,
                    `userWhisper` TEXT,
                    `aiSummary` TEXT NOT NULL,
                    `aestheticOrTone` TEXT,
                    `conceptsJson` TEXT NOT NULL,
                    `entitiesJson` TEXT NOT NULL,
                    `nuggetsJson` TEXT NOT NULL,
                    `relatedItemIdsJson` TEXT NOT NULL,
                    `relatedBridgesJson` TEXT NOT NULL,
                    `enrichmentStatus` TEXT NOT NULL,
                    `bookmarked` INTEGER NOT NULL,
                    `categoryId` TEXT,
                    `categoryName` TEXT,
                    `intent` TEXT,
                    `classificationConfidence` REAL,
                    `classificationState` TEXT,
                    `classificationLocked` INTEGER NOT NULL,
                    `suggestedProjectId` TEXT,
                    `suggestedProjectReason` TEXT,
                    `createdAtEpochMs` INTEGER NOT NULL,
                    `updatedAtEpochMs` INTEGER NOT NULL,
                    PRIMARY KEY(`userId`, `itemId`)
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE `memory_embeddings` (
                    `userId` TEXT NOT NULL,
                    `itemId` TEXT NOT NULL,
                    `contentHash` TEXT NOT NULL,
                    `modelVersion` TEXT NOT NULL,
                    `dimensions` INTEGER NOT NULL,
                    `vectorBlob` BLOB NOT NULL,
                    `indexedAtEpochMs` INTEGER NOT NULL,
                    PRIMARY KEY(`userId`, `itemId`)
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                INSERT INTO `cached_memories` (
                    userId, itemId, type, title, aiSummary, conceptsJson, entitiesJson,
                    nuggetsJson, relatedItemIdsJson, relatedBridgesJson, enrichmentStatus,
                    bookmarked, classificationLocked, createdAtEpochMs, updatedAtEpochMs
                ) VALUES (
                    'u1', 'legacy_item', 'text', 'Bioluminescent Reef Notes',
                    'Marine biology sketches from Okinawa night dive', '["Ocean"]', '[]',
                    '[]', '[]', '[]', 'enriched', 0, 0, 5000, 5000
                )
                """.trimIndent()
            )
            val blob = VectorBlobCodec.encode(floatArrayOf(0.6f, 0.8f))
            rawDb.execSQL(
                """
                INSERT INTO `memory_embeddings` (
                    userId, itemId, contentHash, modelVersion, dimensions, vectorBlob, indexedAtEpochMs
                ) VALUES ('u1', 'legacy_item', 'hash_abc', 'use_v1', 2, ?, 5000)
                """.trimIndent(),
                arrayOf(blob)
            )
            rawDb.version = 2
        } finally {
            rawDb.close()
        }

        // Open with Room v4 + MIGRATION_2_3 + MIGRATION_3_4 (NO destructive fallback so Room strictly validates schema!)
        val migratedDb = Room.databaseBuilder(context, SemanticCacheDatabase::class.java, dbName)
            .addMigrations(SemanticCacheDatabase.MIGRATION_2_3, SemanticCacheDatabase.MIGRATION_3_4)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migratedDb.semanticCacheDao()

            // Existing embeddings survived migration intact
            val embeddings = dao.getEmbeddingsForUser("u1")
            assertEquals(1, embeddings.size)
            assertEquals("legacy_item", embeddings.first().itemId)
            assertEquals("hash_abc", embeddings.first().contentHash)
            val decoded = VectorBlobCodec.decode(embeddings.first().vectorBlob)
            assertEquals(2, decoded.size)
            assertEquals(0.6f, decoded[0], 0.0001f)

            // Existing cached memory was automatically rebuilt into FTS4 during migration
            val ftsHits = dao.searchCachedMemoryIdsFts("u1", FtsQueryBuilder.buildMatchQuery("bioluminescent okinawa")!!, 10)
            assertEquals(listOf("legacy_item"), ftsHits)

            // pending_deletes and memory_edges tables work immediately after chained migration
            val pending = PendingDeleteEntity.create("u1", PendingDeleteEntity.TYPE_ITEM, "legacy_item")
            dao.upsertPendingDeletes(listOf(pending))
            assertEquals(1, dao.getPendingDeletesForUser("u1").size)

            dao.upsertMemoryEdges(
                listOf(
                    MemoryEdgeEntity(
                        userId = "u1",
                        sourceId = "legacy_item",
                        targetId = "item_2",
                        kind = MemoryEdgeEntity.KIND_EXPLICIT_BRIDGE,
                        weight = 0.92f,
                        rationale = "Shared marine biology motif",
                        updatedAtEpochMs = 6000L
                    )
                )
            )
            assertEquals(1, dao.getEdgesTouchingItem("u1", "legacy_item").size)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun memoryEdges_queriesByItemAndCleansUpOnDelete() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SemanticCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.semanticCacheDao()
            dao.upsertMemoryEdges(
                listOf(
                    MemoryEdgeEntity("user_1", "a", "b", MemoryEdgeEntity.KIND_EXPLICIT_BRIDGE, 1.0f, "Bridge A->B", 100L),
                    MemoryEdgeEntity("user_1", "c", "a", MemoryEdgeEntity.KIND_SEMANTIC_NEIGHBOR, 0.84f, null, 200L),
                    MemoryEdgeEntity("user_2", "a", "z", MemoryEdgeEntity.KIND_EXPLICIT_BRIDGE, 1.0f, "Other user", 300L)
                )
            )

            val touchingA = dao.getEdgesTouchingItem("user_1", "a")
            assertEquals(2, touchingA.size)
            assertEquals("b", touchingA.first().targetId)

            dao.deleteEdgesForItem("user_1", "a")
            assertTrue(dao.getEdgesTouchingItem("user_1", "a").isEmpty())
            assertEquals(1, dao.getEdgesForUser("user_2").size)
        } finally {
            db.close()
        }
    }

    @Test
    fun memoryEdges_replaceExplicitEdgesAtomicallyPreservesSemanticNeighbors() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SemanticCacheDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.semanticCacheDao()
            dao.upsertMemoryEdges(
                listOf(
                    MemoryEdgeEntity("u1", "a", "old_target", MemoryEdgeEntity.KIND_EXPLICIT_BRIDGE, 1.0f, "Old", 100L),
                    MemoryEdgeEntity("u1", "a", "sem_target", MemoryEdgeEntity.KIND_SEMANTIC_NEIGHBOR, 0.85f, null, 150L)
                )
            )
            dao.replaceExplicitEdgesForItems(
                userId = "u1",
                sourceIds = listOf("a"),
                edges = listOf(
                    MemoryEdgeEntity("u1", "a", "new_target", MemoryEdgeEntity.KIND_EXPLICIT_BRIDGE, 1.0f, "New", 200L)
                )
            )
            val edges = dao.getEdgesForSource("u1", "a")
            assertEquals(setOf("new_target", "sem_target"), edges.map { it.targetId }.toSet())
        } finally {
            db.close()
        }
    }

    @Test
    fun thumbnailDiskCache_cachesNegativeMissesWithoutCachingTransientErrors() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var nowMs = 10_000L
        val cache = com.example.data.ThumbnailDiskCache(
            missTtlMs = 5_000L,
            clockMs = { nowMs }
        )
        var remoteCalls = 0

        // First call returns null -> cached as a negative miss
        val first = cache.loadThumbnail(context, "u1", "keep_note_1", null) {
            remoteCalls++
            null
        }
        assertEquals(null, first)
        assertEquals(1, remoteCalls)
        assertTrue(cache.isKnownMissing("u1", "keep_note_1"))

        // Second call within TTL skips remote fetch completely
        val second = cache.loadThumbnail(context, "u1", "keep_note_1", null) {
            remoteCalls++
            null
        }
        assertEquals(null, second)
        assertEquals(1, remoteCalls)

        // After TTL expires, remote fetch is allowed again
        nowMs += 6_000L
        cache.loadThumbnail(context, "u1", "keep_note_1", null) {
            remoteCalls++
            null
        }
        assertEquals(2, remoteCalls)

        // Transient exception must NOT be cached as a negative miss
        var errorCalls = 0
        cache.loadThumbnail(context, "u1", "flaky_item", null) {
            errorCalls++
            throw java.io.IOException("Offline")
        }
        assertEquals(1, errorCalls)
        assertTrue(!cache.isKnownMissing("u1", "flaky_item"))
        cache.loadThumbnail(context, "u1", "flaky_item", null) {
            errorCalls++
            null
        }
        assertEquals(2, errorCalls)
        assertTrue(cache.isKnownMissing("u1", "flaky_item"))
    }
}
