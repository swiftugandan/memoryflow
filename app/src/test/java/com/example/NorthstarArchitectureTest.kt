package com.example

import com.example.core.HtmlTextCleaner
import com.example.data.GoogleKeepImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NorthstarArchitectureTest {

    @Test
    fun htmlTextCleaner_decodesNamedAndNumericEntitiesCleanly() {
        val raw = "Design &amp; Craft &#8212; &ldquo;Less, but better&rdquo; &#x2605;   notes"
        val cleaned = HtmlTextCleaner.clean(raw)
        assertEquals("Design & Craft — “Less, but better” ★ notes", cleaned)
    }

    @Test
    fun htmlTextCleaner_preservesIntentionalLineBreaks() {
        val raw = "Line 1 &amp; A\nLine 2 &ndash; B"
        val decoded = HtmlTextCleaner.decodeEntitiesPreservingNewlines(raw)
        assertEquals("Line 1 & A\nLine 2 – B", decoded)
    }

    @Test
    fun keepImporter_parsesHtmlWithoutAllocatingNetworkExtractor() {
        val html = """
            <html><body>
              <div class="title">Rams &amp; Audio Notes</div>
              <div class="content">First bullet<br/>Second bullet &mdash; https://example.com/study</div>
              <span class="label-name">Industrial Design</span>
            </body></html>
        """.trimIndent()
        val parsed = GoogleKeepImporter.parseKeepHtmlContent(html)
        assertNotNull(parsed)
        assertEquals("Rams & Audio Notes", parsed!!.title)
        assertTrue(parsed.body.contains("First bullet"))
        assertTrue(parsed.body.contains("Second bullet —"))
        assertEquals("https://example.com/study", parsed.url)
        assertEquals(listOf("Industrial Design"), parsed.labels)
    }

    @Test
    fun corpusDeltaPlanner_preservesItemEvictedFromBottomOf500ItemWindow() {
        val baseMs = 1_700_000_000_000L
        // Build 460 items in the active window (timestamps baseMs + 10_000 .. baseMs + 470_000)
        val liveItems = (1..460).map { idx ->
            com.example.data.MemoryItem(
                id = "live_$idx",
                title = "Item $idx",
                createdAt = com.google.firebase.Timestamp(java.util.Date(baseMs + idx * 1_000L))
            )
        }
        // Item #0 slid off the bottom of the window (timestamp older than oldest live item)
        // Item #250 was genuinely deleted inside the active window (timestamp newer than oldest live item)
        val removedDocs = listOf(
            com.example.domain.RemovedItemRef(id = "evicted_old", createdAtEpochMs = baseMs - 5_000L),
            com.example.domain.RemovedItemRef(id = "deleted_mid", createdAtEpochMs = baseMs + 250_000L),
            com.example.domain.RemovedItemRef(id = "unknown_ts", createdAtEpochMs = null)
        )
        val cachedIds = liveItems.map { it.id }.toSet() + setOf("evicted_old", "deleted_mid", "unknown_ts", "historical_900")

        val deletions = com.example.domain.CorpusDeltaPlanner.computeWindowSafeDeletions(
            liveItems = liveItems,
            removedDocs = removedDocs,
            cachedItemIds = cachedIds
        )

        assertEquals(setOf("deleted_mid"), deletions)
    }

    @Test
    fun corpusDeltaPlanner_reconcilesAllStaleItemsWhenFullArchiveFitsInWindow() {
        val baseMs = 1_700_000_000_000L
        val liveItems = listOf(
            com.example.data.MemoryItem(id = "m1", title = "A", createdAt = com.google.firebase.Timestamp(java.util.Date(baseMs))),
            com.example.data.MemoryItem(id = "m2", title = "B", createdAt = com.google.firebase.Timestamp(java.util.Date(baseMs + 1_000L)))
        )
        val deletions = com.example.domain.CorpusDeltaPlanner.computeWindowSafeDeletions(
            liveItems = liveItems,
            removedDocs = emptyList(),
            cachedItemIds = setOf("m1", "m2", "deleted_elsewhere")
        )
        assertEquals(setOf("deleted_elsewhere"), deletions)
    }

    @Test
    fun hybridSearch_fusesRoomFtsRankedIdsInLexicalAndVectorModes() {
        val m1 = com.example.data.MemoryItem(
            id = "m1",
            title = "Espresso notes",
            aiSummary = "Dialing in light roasts"
        )
        val m2 = com.example.data.MemoryItem(
            id = "m2",
            title = "Ceramic study",
            aiSummary = "Wheel-thrown stoneware glaze"
        )
        val archive = listOf(m1, m2)

        // Lexical-only mode: FTS4 surfaces m2 even if query token differs from simple BM25 match
        val lexicalFused = com.example.ai.HybridMemoryRetriever.hybridSearch(
            query = "glaz",
            archive = archive,
            queryVector = null,
            itemVectors = emptyMap(),
            ftsRankedIds = listOf("m2")
        )
        assertTrue(lexicalFused.any { it.item.id == "m2" && it.lexicalMatched && !it.isSemanticOnly })

        // Vector + FTS4 mode: FTS4 hit marks lexicalMatched = true and fuses with vector similarity
        val vectors = mapOf(
            "m1" to floatArrayOf(1f, 0f),
            "m2" to floatArrayOf(0f, 1f)
        )
        val hybridFused = com.example.ai.HybridMemoryRetriever.hybridSearch(
            query = "glaz",
            archive = archive,
            queryVector = floatArrayOf(0.95f, 0.31f),
            itemVectors = vectors,
            ftsRankedIds = listOf("m2")
        )
        val m2Hit = hybridFused.firstOrNull { it.item.id == "m2" }
        assertNotNull(m2Hit)
        assertTrue(m2Hit!!.lexicalMatched)
        assertTrue(!m2Hit.isSemanticOnly)
    }

    @Test
    fun pendingDeleteWorker_protectsActiveUndoWindowWhileFlushingExpiredEntries() {
        val nowMs = 1_700_000_010_000L
        val expired = com.example.data.local.PendingDeleteEntity.create(
            userId = "u1",
            targetType = com.example.data.local.PendingDeleteEntity.TYPE_ITEM,
            targetId = "old_item",
            queuedAtEpochMs = nowMs - 6_500L
        )
        val activeUndo = com.example.data.local.PendingDeleteEntity.create(
            userId = "u1",
            targetType = com.example.data.local.PendingDeleteEntity.TYPE_ITEM,
            targetId = "fresh_item",
            queuedAtEpochMs = nowMs - 1_500L
        )

        val (due, deferred) = com.example.work.PendingDeleteWorker.partitionDueDeletes(
            entries = listOf(expired, activeUndo),
            nowMs = nowMs,
            graceWindowMs = com.example.work.PendingDeleteWorker.UNDO_GRACE_WINDOW_MS
        )

        assertEquals(listOf("old_item"), due.map { it.targetId })
        assertEquals(listOf("fresh_item"), deferred.map { it.targetId })
    }

    @Test
    fun semanticIndexManager_skipsUnchangedRoomEntitiesOnForegroundResume() {
        val baseItem = com.example.data.MemoryItem(
            id = "m1",
            userId = "u1",
            title = "Quiet Architecture",
            aiSummary = "Tactile concrete and warm cedar"
        )
        val unchangedEntity = com.example.data.local.CachedMemoryEntity.fromMemoryItem("u1", baseItem)
        val modifiedEntity = com.example.data.local.CachedMemoryEntity.fromMemoryItem(
            "u1",
            baseItem.copy(id = "m2", title = "Updated Title")
        )
        val oldM2 = com.example.data.local.CachedMemoryEntity.fromMemoryItem(
            "u1",
            baseItem.copy(id = "m2", title = "Old Title")
        )
        val brandNewEntity = com.example.data.local.CachedMemoryEntity.fromMemoryItem(
            "u1",
            baseItem.copy(id = "m3", title = "Brand New")
        )

        val changed = com.example.ai.SemanticIndexManager.filterChangedEntities(
            incoming = listOf(unchangedEntity, modifiedEntity, brandNewEntity),
            existingById = mapOf("m1" to unchangedEntity, "m2" to oldM2)
        )

        assertEquals(listOf("m2", "m3"), changed.map { it.itemId })
    }

    @Test
    fun chatSessionCoordinator_buildsThreadSummariesFromMetaWithoutGlobalListener() {
        val olderTs = com.google.firebase.Timestamp(java.util.Date(10_000L))
        val newerTs = com.google.firebase.Timestamp(java.util.Date(20_000L))
        val metas = listOf(
            com.example.data.ChatThreadMeta(
                threadId = "thread_old",
                autoTitle = "Acoustics research",
                lastMessagePreview = "Cedar baffles reduce echo.",
                messageCount = 4,
                pinned = true,
                lastMessageAt = olderTs,
                updatedAt = olderTs
            ),
            com.example.data.ChatThreadMeta(
                threadId = "thread_recent",
                customTitle = "Studio Lighting",
                lastMessagePreview = "Diffused north clerestory",
                messageCount = 2,
                pinned = false,
                lastMessageAt = newerTs,
                updatedAt = newerTs
            )
        )
        val liveActive = listOf(
            com.example.data.WorldChatMessage(
                id = "msg_1",
                threadId = "thread_brand_new",
                role = "user",
                text = "What connects my Japan notes?",
                createdAt = com.google.firebase.Timestamp(java.util.Date(30_000L))
            )
        )

        val summaries = com.example.ui.coordinators.ChatSessionCoordinator.buildThreadSummaries(
            metas = metas,
            activeThreadId = "thread_brand_new",
            activeMessages = liveActive,
            nowMs = 30_000L
        )

        assertEquals(3, summaries.size)
        // New active thread is prepended at index 0, followed by pinned then most-recent
        assertEquals("thread_brand_new", summaries[0].threadId)
        assertEquals("What connects my Japan notes?", summaries[0].title)
        assertEquals(1, summaries[0].messageCount)
        assertEquals("thread_old", summaries[1].threadId)
        assertEquals("Acoustics research", summaries[1].title)
        assertEquals(true, summaries[1].pinned)
        assertEquals("thread_recent", summaries[2].threadId)
        assertEquals("Studio Lighting", summaries[2].title)
    }

    @Test
    fun corpusInsightsStore_detectsRecurringThemesAndCrossClusterBridges() {
        val cats = listOf(
            com.example.data.SmartCategory(id = "c_arch", name = "Architecture"),
            com.example.data.SmartCategory(id = "c_audio", name = "Audio Craft")
        )
        val items = listOf(
            com.example.data.MemoryItem(
                id = "i1",
                title = "Cedar Pavilion",
                categoryId = "c_arch",
                concepts = listOf("Acoustic Warmth", "Cedar"),
                entities = listOf("Tadao Ando")
            ),
            com.example.data.MemoryItem(
                id = "i2",
                title = "Studio Baffles",
                categoryId = "c_audio",
                concepts = listOf("Acoustic Warmth", "Soundproofing"),
                entities = listOf("Tadao Ando")
            )
        )
        val catalog = com.example.ai.EntityIndexEngine.buildCatalog(
            archive = items,
            categoriesById = cats.associateBy { it.id }
        )
        val themes = com.example.domain.CorpusInsightsStore.detectRecurringThemes(items)
        assertEquals(1, themes.size)
        assertEquals("Acoustic Warmth", themes.first().theme)
        assertEquals(2, themes.first().clusterCount)

        val bridges = com.example.domain.CorpusInsightsStore.detectCrossClusterBridges(
            archive = items,
            categories = cats,
            entityCatalog = catalog,
            itemVectors = mapOf(
                "i1" to floatArrayOf(1f, 0f),
                "i2" to floatArrayOf(0.95f, 0.31f)
            )
        )
        assertEquals(1, bridges.size)
        assertEquals(listOf("Tadao Ando"), bridges.first().sharedEntities)
    }

    @Test
    fun thumbnailDiskCache_sanitizesTraversalSegments() {
        val safe = com.example.data.ThumbnailDiskCache.sanitizeSegment("../../etc/passwd")
        assertEquals("______etc_passwd", safe)
    }

    @Test
    fun corpusInsightsStore_signatureChangesForOlderItemsBeyondIndex24() {
        val baseItems = (0 until 40).map { idx ->
            com.example.data.MemoryItem(
                id = "item_$idx",
                title = "Note $idx",
                categoryId = "cat_1",
                concepts = listOf("design"),
                updatedAt = com.google.firebase.Timestamp(java.util.Date(1_000L + idx))
            )
        }
        val editedItems = baseItems.mapIndexed { idx, item ->
            if (idx == 35) {
                item.copy(
                    categoryId = "cat_2",
                    concepts = listOf("design", "architecture"),
                    updatedAt = com.google.firebase.Timestamp(java.util.Date(9_999_000L))
                )
            } else {
                item
            }
        }
        val sigBefore = com.example.domain.CorpusInsightsStore.computeCorpusSignature(baseItems, "item_0", 0)
        val sigAfter = com.example.domain.CorpusInsightsStore.computeCorpusSignature(editedItems, "item_0", 0)
        assertTrue(sigBefore != sigAfter)
    }
}
