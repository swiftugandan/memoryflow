package com.example

import com.example.ai.CitationFormatter
import com.example.ai.EmergentTaxonomyEngine
import com.example.ai.HybridMemoryRetriever
import com.example.ai.LocalMemoryRetriever
import com.example.ai.MemoryAiService
import com.example.ai.OnDeviceTextEmbedder
import com.example.ai.WorldChatAgent
import org.json.JSONArray
import org.json.JSONObject
import com.example.data.ArchiveExporter
import com.example.data.CaptureType
import com.example.data.ClassificationState
import com.example.data.CoverStyle
import com.example.data.EnrichmentStatus
import com.example.data.GoogleKeepImporter
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.UrlMetadataExtractor
import com.example.data.WorldChatMessage
import com.example.data.local.VectorBlobCodec
import com.example.data.pruneDeletedItemFromProject
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Date
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MemoryFlowLogicTest {

    @Test
    fun extractFirstUrlAndDomain_handlesEmbeddedLinksAndTrailingPunctuation() {
        val text = "Loved this essay (https://www.calmtech.com/principles.html). Worth revisiting!"
        val url = UrlMetadataExtractor.extractFirstUrl(text)
        assertEquals("https://www.calmtech.com/principles.html", url)
        assertEquals("calmtech.com", UrlMetadataExtractor.extractDomain(url!!))
        assertNull(UrlMetadataExtractor.extractFirstUrl("Just a plain thought with no link"))
    }

    @Test
    fun keepJsonParser_extractsChecklistLabelsTimestampsAndSubstantiveFlag() {
        val createdUsec = 1715000000000000L // May 2024
        val sampleJson = """
            [
              {
                "title": "Backyard Studio Ideas",
                "textContent": "Use warm cedar slats and natural clerestory light.",
                "listContent": [
                  {"text": "Measure south wall", "isChecked": true},
                  {"text": "Source acoustic felt", "isChecked": false}
                ],
                "labels": [{"name": "Architecture"}, {"name": "Studio"}],
                "annotations": [{"url": "https://example.com/studio-light"}],
                "createdTimestampUsec": $createdUsec,
                "isTrashed": false
              },
              {
                "title": "Groceries",
                "textContent": "",
                "listContent": [
                  {"text": "Milk", "isChecked": false},
                  {"text": "Eggs", "isChecked": true}
                ],
                "isTrashed": false
              },
              {
                "title": "Deleted Draft",
                "textContent": "Should be ignored",
                "isTrashed": true
              }
            ]
        """.trimIndent()

        val parsed = GoogleKeepImporter.parseKeepJsonContent(sampleJson)
        assertEquals(2, parsed.size)

        val studio = parsed[0]
        assertEquals("Backyard Studio Ideas", studio.title)
        assertTrue(studio.body.contains("[x] Measure south wall"))
        assertTrue(studio.body.contains("[ ] Source acoustic felt"))
        assertEquals(listOf("Architecture", "Studio"), studio.labels)
        assertEquals("https://example.com/studio-light", studio.url)
        assertEquals(createdUsec / 1000L, studio.createdEpochMillis)
        assertTrue(studio.isSubstantive)
        assertTrue(studio.stableId.startsWith("keep_"))

        // Deterministic stableId on re-parse for idempotent Keep re-imports
        val reparsed = GoogleKeepImporter.parseKeepJsonContent(sampleJson)
        assertEquals(studio.stableId, reparsed[0].stableId)

        // Short grocery checklist should be saved as raw text without incurring AI enrichment cost
        val groceries = parsed[1]
        assertEquals("Groceries", groceries.title)
        assertFalse(groceries.isSubstantive)
    }

    @Test
    fun localRetriever_surfacesOldHighRelevanceMemoryAboveRecentNoise() {
        val now = System.currentTimeMillis()
        val oldGem = MemoryItem(
            id = "old_calm_tech",
            title = "Calm Technology Manifesto",
            userWhisper = "Avoid manipulative streak counters in habit apps",
            aiSummary = "Amber Case argues technology should recede into the periphery and respect human attention.",
            concepts = listOf("calm-technology", "habit-design", "humane-ux"),
            nuggets = listOf("Streak counters punish rest days instead of celebrating consistency."),
            createdAt = Timestamp(Date(now - 540L * 86_400_000L)) // ~18 months ago
        )

        val recentNoise = (1..35).map { idx ->
            MemoryItem(
                id = "recent_$idx",
                title = "Sourdough Hydration Experiment #$idx",
                aiSummary = "Notes on flour protein ratios, bulk fermentation temperature, and Dutch oven steam.",
                concepts = listOf("baking", "bread", "fermentation"),
                createdAt = Timestamp(Date(now - idx * 3_600_000L))
            )
        }

        val archive = recentNoise + oldGem
        val selected = LocalMemoryRetriever.selectForQuery(
            queryText = "Local-first habit tracker that avoids stressful streak counters using calm technology",
            archive = archive,
            maxResults = 10
        )

        assertEquals(10, selected.size)
        assertEquals("old_calm_tech", selected.first().id)
    }

    @Test
    fun localRetriever_selectForCollisionSpansEarliestAndLatestEras() {
        val now = System.currentTimeMillis()
        val archive = (0 until 40).map { idx ->
            MemoryItem(
                id = "era_$idx",
                title = "Idea from era $idx",
                aiSummary = "Substantive observation about creative craft, materials, and systems #$idx.",
                concepts = listOf("theme_${idx % 12}"),
                createdAt = Timestamp(Date(now - (40 - idx) * 30L * 86_400_000L))
            )
        }

        val pool = LocalMemoryRetriever.selectForCollision(archive, maxResults = 12)
        assertEquals(12, pool.size)
        val oldestSelected = pool.minOf { it.createdAt!!.toDate().time }
        val newestSelected = pool.maxOf { it.createdAt!!.toDate().time }
        val spanDays = (newestSelected - oldestSelected) / 86_400_000L
        assertNotNull(oldestSelected)
        assertTrue("Expected cross-era span > 600 days, got $spanDays", spanDays > 600L)
    }

    @Test
    fun localRetriever_rankSearchFindsMultiWordMatchesAcrossWhisperAndNuggets() {
        val studio = MemoryItem(
            id = "studio",
            title = "Backyard Workspace",
            userWhisper = "Warm cedar acoustics",
            nuggets = listOf("Use high clerestory windows for diffused daylight"),
            concepts = listOf("architecture", "daylight")
        )
        val unrelated = MemoryItem(
            id = "coffee",
            title = "Espresso Dial-in",
            aiSummary = "18g in, 36g out in 29 seconds.",
            concepts = listOf("coffee")
        )

        val results = LocalMemoryRetriever.rankSearch("cedar daylight", listOf(unrelated, studio))
        assertEquals(1, results.size)
        assertEquals("studio", results.first().id)
    }

    @Test
    fun htmlCleaner_decodesNumericAndTypographicEntities() {
        val extractor = UrlMetadataExtractor()
        val cleaned = extractor.cleanHtmlText("Don&#8217;t build streaks&mdash;build calm habits&#x2026;")
        assertEquals("Don’t build streaks—build calm habits…", cleaned)
    }

    @Test
    fun domainEnums_fallBackSafelyOnUnknownValues() {
        assertEquals(CaptureType.TEXT, CaptureType.fromValue("unknown_type"))
        assertEquals(CaptureType.URL, CaptureType.fromValue("URL"))
        assertEquals(EnrichmentStatus.PENDING, EnrichmentStatus.fromValue("unexpected"))
        assertEquals(ProjectStatus.IN_PROGRESS, ProjectStatus.fromValue(null))
        assertEquals(CoverStyle.STUDIO, CoverStyle.fromValue("missing"))
    }

    @Test
    fun parseJsonSafely_handlesRawFencedAndWrappedJsonAndRejectsBlank() {
        val service = MemoryAiService()

        val raw = service.parseJsonSafely("""{"reply":"Hello from your archive","citedItemIds":["a"]}""")
        assertEquals("Hello from your archive", raw.getString("reply"))

        val fenced = service.parseJsonSafely("```json\n{\"reply\":\"Fenced reply\"}\n```")
        assertEquals("Fenced reply", fenced.getString("reply"))

        val wrapped = service.parseJsonSafely("Sure! Here is the JSON:\n{\"reply\":\"Extracted cleanly\"}\nThanks.")
        assertEquals("Extracted cleanly", wrapped.getString("reply"))

        var threwOnEmpty = false
        try {
            service.parseJsonSafely("   ")
        } catch (_: IllegalStateException) {
            threwOnEmpty = true
        }
        assertTrue("Expected empty payload to throw IllegalStateException", threwOnEmpty)
    }

    @Test
    fun citationFormatter_resolvesNumericRefsAndStripsLeakedDocumentIds() {
        val calm = MemoryItem(id = "8fK2xPq9LmN3vRtY1wZ0", title = "Calm Technology Manifesto")
        val keep = MemoryItem(id = "keep_9a8f12c34b567890", title = "Backyard Studio Ideas")
        val indexed = listOf(calm, keep)
        val byId = indexed.associateBy { it.id }

        // 1-based ref resolution
        val resolved = CitationFormatter.resolveRefArray(JSONArray(listOf(2, 1, 99, 1)), indexed)
        assertEquals(listOf(keep.id, calm.id), resolved)

        // When title is already adjacent, strip redundant (id=...) cleanly
        val withAdjacentId = "Your note \"Calm Technology Manifesto\" [id=8fK2xPq9LmN3vRtY1wZ0] pairs well with \"Backyard Studio Ideas\" (keep_9a8f12c34b567890) [Ref 1, 2]."
        assertEquals(
            "Your note \"Calm Technology Manifesto\" pairs well with \"Backyard Studio Ideas\".",
            CitationFormatter.cleanProse(withAdjacentId, byId)
        )

        // When raw ID appears without the title, substitute the readable title
        val withStandaloneId = "Build on id=8fK2xPq9LmN3vRtY1wZ0 and keep_9a8f12c34b567890 for a calmer workspace."
        assertEquals(
            "Build on \"Calm Technology Manifesto\" and \"Backyard Studio Ideas\" for a calmer workspace.",
            CitationFormatter.cleanProse(withStandaloneId, byId)
        )

        // Unrecognized/deleted random Firestore IDs are also scrubbed
        val withUnknownId = "This echoes an older save (AbCd1234EfGh5678IjKl) from last year."
        assertEquals(
            "This echoes an older save from last year.",
            CitationFormatter.cleanProse(withUnknownId, byId)
        )
    }

    @Test
    fun localRetriever_selectForChatPreservesStickyAnchorsAndStemsPlurals() {
        val anchor = MemoryItem(
            id = "anchor_light",
            title = "Warm Paper Lantern Diffusion",
            aiSummary = "Notes on rice paper diffusion and warm 2700K LED strips."
        )
        val habitNote = MemoryItem(
            id = "habit_note",
            title = "Gentle Habit Design",
            aiSummary = "Designing calm rituals without punitive streaks.",
            rawText = "Intro paragraph about focus.\n\nA practical habit loop uses tactile cues and gentle weekly reflection instead of red streak alerts."
        )
        val noise = (1..25).map { idx ->
            MemoryItem(
                id = "noise_$idx",
                title = "Gardening Note #$idx",
                aiSummary = "Compost ratios and spring tomato pruning #$idx."
            )
        }

        // Short follow-up query with no lexical overlap with the anchor still retains anchor_light
        val selected = LocalMemoryRetriever.selectForChat(
            queryText = "How would I build this with better habits?",
            archive = noise + habitNote + anchor,
            anchoredItemIds = listOf("anchor_light"),
            maxResults = 8
        )
        assertTrue(selected.any { it.id == "anchor_light" })
        assertTrue(selected.any { it.id == "habit_note" })

        val snippet = LocalMemoryRetriever.extractRelevantSnippet(
            rawText = habitNote.rawText,
            queryText = "weekly reflection alerts",
            maxChars = 160
        )
        assertNotNull(snippet)
        assertTrue(snippet!!.contains("weekly reflection"))
    }

    @Test
    fun worldChatAgent_buildsAlternatingHistoryAndParsesStreamTrailers() {
        val calm = MemoryItem(id = "doc_calm_001", title = "Calm Technology Manifesto")
        val lamp = MemoryItem(id = "doc_lamp_002", title = "Ambient Desk Light")
        val refTable = listOf(calm, lamp)
        val byId = refTable.associateBy { it.id }

        // History deduplicates trailing retried user prompt & skips legacy snag messages
        val rawHistory = listOf(
            WorldChatMessage(id = "1", role = "user", text = "What themes stand out?"),
            WorldChatMessage(id = "2", role = "model", text = "Calm design and warm lighting stand out."),
            WorldChatMessage(id = "3", role = "model", text = "I hit a snag synthesizing your archive."),
            WorldChatMessage(id = "4", role = "user", text = "Turn that into a weekend build")
        )
        val history = WorldChatAgent.buildMultiTurnHistory(
            threadHistory = rawHistory,
            currentQuestion = "Turn that into a weekend build",
            allItemsById = byId
        )
        assertEquals(2, history.size)
        assertEquals("user", history[0].role)
        assertEquals("model", history[1].role)

        // Streaming trailer hiding prevents partial [[SOURCES: flicker
        val partialStream = "Combine **Calm Technology Manifesto** with a soft lamp.\n[[SOURCES: 1"
        assertEquals(
            "Combine **Calm Technology Manifesto** with a soft lamp.",
            WorldChatAgent.stripStreamingTrailer(partialStream)
        )

        // Final reply parsing extracts sources, idea card, and strips trailers cleanly
        val completeStream = """
            Combine **Calm Technology Manifesto** with your **Ambient Desk Light** notes for a calm workspace indicator.
            [[SOURCES: 1, 2]]
            [[IDEA: Peripheral Focus Lantern | A dimmable cedar-and-paper desk light that shifts gently from warm amber to soft daylight without notifications. | calm-tech, lighting, weekend-build]]
        """.trimIndent()
        val parsed = WorldChatAgent.parseFinalReply(
            rawText = completeStream,
            refTable = refTable,
            allItemsById = byId
        )
        assertEquals(listOf("doc_calm_001", "doc_lamp_002"), parsed.citedItemIds)
        assertEquals("Peripheral Focus Lantern", parsed.ideaTitle)
        assertTrue(parsed.ideaBody!!.contains("cedar-and-paper"))
        assertEquals(listOf("calm-tech", "lighting", "weekend-build"), parsed.ideaTags)
        assertFalse(parsed.reply.contains("[[SOURCES"))
        assertFalse(parsed.reply.contains("[[IDEA"))
    }

    @Test
    fun hybridRetriever_fusesVectorsWithLexicalAndMarksSemanticOnlyDiscoveries() {
        val cabin = MemoryItem(
            id = "cabin_note",
            title = "Cabin Weekend",
            aiSummary = "Left my laptop closed for three days and listened to rain on the tin roof.",
            concepts = listOf("solitude", "rest")
        )
        val burnoutEssay = MemoryItem(
            id = "burnout_essay",
            title = "Digital Burnout Recovery",
            aiSummary = "Recovering from constant context switching and screen fatigue.",
            concepts = listOf("burnout", "attention")
        )
        val recipe = MemoryItem(
            id = "pasta_recipe",
            title = "Cacio e Pepe Ratios",
            aiSummary = "Pecorino romano emulsion with toasted black pepper.",
            concepts = listOf("cooking")
        )

        // Query: "creative burnout" has ZERO keyword overlap with cabin_note, but shares strong vector direction
        val queryVec = HybridMemoryRetriever.l2Normalize(floatArrayOf(0.95f, 0.30f, 0.0f))
        val itemVectors = mapOf(
            "burnout_essay" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.92f, 0.38f, 0.05f)),
            "cabin_note" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.88f, 0.45f, 0.10f)),
            "pasta_recipe" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.0f, 0.05f, 0.99f))
        )

        val hits = HybridMemoryRetriever.hybridSearch(
            query = "creative burnout",
            archive = listOf(recipe, cabin, burnoutEssay),
            queryVector = queryVec,
            itemVectors = itemVectors
        )

        // Both burnout_essay (lexical + vector) and cabin_note (semantic-only) surface; pasta_recipe excluded
        assertEquals(2, hits.size)
        assertEquals("burnout_essay", hits[0].item.id)
        assertFalse(hits[0].isSemanticOnly)
        assertEquals("cabin_note", hits[1].item.id)
        assertTrue(hits[1].isSemanticOnly)
        assertTrue((hits[1].cosineSimilarity ?: 0f) > 0.9f)

        // VectorBlobCodec round-trip fidelity
        val blob = VectorBlobCodec.encode(queryVec)
        val decoded = VectorBlobCodec.decode(blob)
        assertEquals(queryVec.size, decoded.size)
        assertEquals(1.0f, HybridMemoryRetriever.dotProduct(queryVec, decoded), 0.0001f)
    }

    @Test
    fun hybridRetriever_selectsGoldilocksCollisionPairsAndBuildsWorldMap() {
        val now = System.currentTimeMillis()
        val itemA = MemoryItem(
            id = "a_zen",
            title = "Japanese Tea Room Joinery",
            concepts = listOf("craft", "architecture"),
            entities = listOf("Kengo Kuma"),
            createdAt = Timestamp(Date(now - 300L * 86_400_000L))
        )
        val itemNearDup = MemoryItem(
            id = "b_dup",
            title = "Wooden Joinery Techniques",
            concepts = listOf("craft", "architecture"),
            createdAt = Timestamp(Date(now - 295L * 86_400_000L))
        )
        val itemGoldilocks = MemoryItem(
            id = "c_bridge",
            title = "Minimalist Audio Synthesizer Interface",
            concepts = listOf("music", "tactile-ux"),
            entities = listOf("Teenage Engineering"),
            createdAt = Timestamp(Date(now - 10L * 86_400_000L))
        )
        val itemUnrelated = MemoryItem(
            id = "d_far",
            title = "Tax Filing Checklist",
            concepts = listOf("finance"),
            createdAt = Timestamp(Date(now - 5L * 86_400_000L))
        )

        val vectors = mapOf(
            "a_zen" to HybridMemoryRetriever.l2Normalize(floatArrayOf(1.0f, 0.0f, 0.0f)),
            "b_dup" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.99f, 0.14f, 0.0f)), // cos ~0.99 (too similar)
            "c_bridge" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.45f, 0.89f, 0.0f)), // cos 0.45 (Goldilocks!)
            "d_far" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.0f, 0.0f, 1.0f)) // cos 0.0 (too distant)
        )

        val selection = HybridMemoryRetriever.selectCollisionPool(
            archive = listOf(itemA, itemNearDup, itemGoldilocks, itemUnrelated),
            itemVectors = vectors
        )
        assertTrue(selection.goldilocksPairs.isNotEmpty())
        val topPairIds = setOf(selection.goldilocksPairs.first().itemA.id, selection.goldilocksPairs.first().itemB.id)
        assertEquals(setOf("a_zen", "c_bridge"), topPairIds)

        // Archive World Map & content hash sensitivity
        val map = HybridMemoryRetriever.buildArchiveWorldMap(listOf(itemA, itemNearDup, itemGoldilocks))
        assertTrue(map.contains("Total memories: 3"))
        assertTrue(map.contains("craft (2)"))
        assertTrue(map.contains("Kengo Kuma"))

        val hash1 = HybridMemoryRetriever.contentHashFor(itemA)
        val hash2 = HybridMemoryRetriever.contentHashFor(itemA.copy(userWhisper = "Inspires quiet studio cabinetry"))
        assertFalse("Expected content hash to change when whisper changes", hash1 == hash2)
    }

    @Test
    fun urlExtractor_rejectsNonPublicUrlsAndEnforcesContentTypeAndReadBounds() {
        assertTrue(UrlMetadataExtractor.isPublicWebUrl("https://calmtech.com/principles"))
        assertTrue(UrlMetadataExtractor.isPublicWebUrl("http://example.org/essay"))

        assertFalse(UrlMetadataExtractor.isPublicWebUrl("file:///etc/passwd"))
        assertFalse(UrlMetadataExtractor.isPublicWebUrl("javascript:alert(1)"))
        assertFalse(UrlMetadataExtractor.isPublicWebUrl("http://localhost:8080/admin"))
        assertFalse(UrlMetadataExtractor.isPublicWebUrl("http://127.0.0.1/secret"))
        assertFalse(UrlMetadataExtractor.isPublicWebUrl("http://169.254.169.254/latest/meta-data/"))
        assertFalse(UrlMetadataExtractor.isPublicWebUrl("http://10.0.0.5/internal"))
        assertFalse(UrlMetadataExtractor.isPublicWebUrl("http://192.168.1.1/router"))
        assertFalse(UrlMetadataExtractor.isPublicWebUrl("http://100.64.0.1/cgnat"))
        assertFalse(UrlMetadataExtractor.isPublicWebUrl("http://my-printer.local/status"))

        assertTrue(UrlMetadataExtractor.isSupportedTextContentType("text/html; charset=utf-8"))
        assertTrue(UrlMetadataExtractor.isSupportedTextContentType("application/xhtml+xml"))
        assertTrue(UrlMetadataExtractor.isSupportedTextContentType("text/plain"))
        assertFalse(UrlMetadataExtractor.isSupportedTextContentType("application/pdf"))
        assertFalse(UrlMetadataExtractor.isSupportedTextContentType("video/mp4"))

        val oversized = "A".repeat(4096)
        val capped = UrlMetadataExtractor.readBoundedUtf8(ByteArrayInputStream(oversized.toByteArray()), maxBytes = 256)
        assertEquals(256, capped.length)
    }

    @Test
    fun keepImporter_readBoundedBytesRejectsOversizedEntries() {
        val small = "hello keep".toByteArray()
        val ok = GoogleKeepImporter.readBoundedBytes(ByteArrayInputStream(small), maxBytes = 64)
        assertNotNull(ok)
        assertEquals("hello keep", String(ok!!))

        val tooLarge = ByteArray(128) { 65 }
        val rejected = GoogleKeepImporter.readBoundedBytes(ByteArrayInputStream(tooLarge), maxBytes = 64)
        assertNull("Expected oversized entry to return null", rejected)
    }

    @Test
    fun pruneDeletedItemFromProject_removesDeadIdAndPreservesBridgeAlignment() {
        val pruned = pruneDeletedItemFromProject(
            pinnedItemIds = listOf("a", "dead_item", "c"),
            matchedItemIds = listOf("a", "dead_item", "b", "c"),
            matchedBridges = listOf("Bridge A", "Dead bridge", "Bridge B", "Bridge C"),
            deletedItemId = "dead_item"
        )
        assertEquals(listOf("a", "c"), pruned.pinnedItemIds)
        assertEquals(listOf("a", "b", "c"), pruned.matchedItemIds)
        assertEquals(listOf("Bridge A", "Bridge B", "Bridge C"), pruned.matchedBridges)
    }

    @Test
    fun archiveExporter_buildsValidJsonAndMarkdownZipBundle() {
        val now = Timestamp(Date(1715000000000L))
        val items = listOf(
            MemoryItem(
                id = "mem_1",
                type = CaptureType.DOCUMENT.value,
                title = "Quiet Architecture Notes",
                userWhisper = "Clerestory light inspiration",
                aiSummary = "Explores acoustic warmth and diffused cedar ceilings.",
                concepts = listOf("architecture", "daylight"),
                nuggets = listOf("South-facing clerestory windows soften glare."),
                bookmarked = true,
                createdAt = now
            )
        )
        val projects = listOf(
            ProjectLens(
                id = "proj_1",
                title = "Backyard Studio",
                subtitle = "Timber framing and acoustic panels",
                brainDump = "Build a quiet cedar workspace.",
                pinnedItemIds = listOf("mem_1"),
                updatedAt = now
            )
        )

        val jsonText = ArchiveExporter.buildJsonExport(items, projects)
        val root = JSONObject(jsonText)
        assertEquals(1, root.getInt("schemaVersion"))
        assertEquals(1, root.getInt("memoriesCount"))
        assertEquals(1, root.getInt("projectsCount"))
        assertEquals("Quiet Architecture Notes", root.getJSONArray("memories").getJSONObject(0).getString("title"))
        assertEquals("Backyard Studio", root.getJSONArray("projects").getJSONObject(0).getString("title"))

        val zipBytes = ArchiveExporter.buildMarkdownZipBytes(items, projects)
        val entries = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        assertTrue(entries.containsKey("README.md"))
        val memEntry = entries.entries.firstOrNull { it.key.startsWith("memories/") && it.key.endsWith(".md") }
        val projEntry = entries.entries.firstOrNull { it.key.startsWith("projects/") && it.key.endsWith(".md") }
        assertNotNull(memEntry)
        assertNotNull(projEntry)
        assertTrue(memEntry!!.value.contains("title: \"Quiet Architecture Notes\""))
        assertTrue(memEntry.value.contains("type: document"))
        assertTrue(projEntry!!.value.contains("Quiet Architecture Notes (Pinned)"))
    }

    @Test
    fun keepHtmlParser_extractsTitleBodyLabelsAndLocalImageRef() {
        val sampleHtml = """
            <html><body>
              <div class="note">
                <div class="title">Cedar Acoustic Wall</div>
                <div class="content">Use slotted cedar battens over recycled wool.<br/>See https://example.com/acoustics</div>
                <div class="attachments"><img src="1715000_wall.jpg" /></div>
                <div class="labels"><span class="label-name">Studio</span><span class="label-name">Materials</span></div>
              </div>
            </body></html>
        """.trimIndent()

        val parsed = GoogleKeepImporter.parseKeepHtmlContent(sampleHtml)
        assertNotNull(parsed)
        assertEquals("Cedar Acoustic Wall", parsed!!.title)
        assertTrue(parsed.body.contains("slotted cedar battens"))
        assertEquals("https://example.com/acoustics", parsed.url)
        assertEquals(listOf("Studio", "Materials"), parsed.labels)
        assertEquals("1715000_wall.jpg", parsed.attachmentRef)
        assertTrue(parsed.isSubstantive)

        // Trashed HTML notes must be ignored
        val trashedHtml = """<html><body><div class="note trashed"><div class="title">Old</div></div></body></html>"""
        assertNull(GoogleKeepImporter.parseKeepHtmlContent(trashedHtml))
    }

    @Test
    fun onDeviceEmbedder_verifiesTfliteMagicAndSha256Integrity() {
        val md5 = OnDeviceTextEmbedder.extractGcsMd5Header(
            listOf("crc32c=abc123==, md5=1B2M2Y8AsgTpgAmY7PhCfg==")
        )
        assertEquals("1B2M2Y8AsgTpgAmY7PhCfg==", md5)
        assertNull(OnDeviceTextEmbedder.extractGcsMd5Header(listOf("crc32c=onlycrc==")))

        val validFile = File.createTempFile("tflite_ok_", ".tflite")
        val badMagicFile = File.createTempFile("tflite_bad_", ".tflite")
        try {
            // FlatBuffer header: 4-byte root offset followed by "TFL3" magic
            val tfliteBytes = byteArrayOf(0x18, 0x00, 0x00, 0x00, 'T'.code.toByte(), 'F'.code.toByte(), 'L'.code.toByte(), '3'.code.toByte(), 0x01, 0x02)
            validFile.writeBytes(tfliteBytes)
            badMagicFile.writeBytes("NOT_A_TFLITE_MODEL".toByteArray())

            assertTrue(OnDeviceTextEmbedder.hasValidTfliteMagic(validFile))
            assertFalse(OnDeviceTextEmbedder.hasValidTfliteMagic(badMagicFile))

            val expectedSha = OnDeviceTextEmbedder.computeSha256Hex(validFile)
            assertTrue(OnDeviceTextEmbedder.verifyModelFileIntegrity(validFile, expectedSha))
            assertFalse(OnDeviceTextEmbedder.verifyModelFileIntegrity(validFile, "0000deadbeef"))
            assertFalse(OnDeviceTextEmbedder.verifyModelFileIntegrity(badMagicFile, OnDeviceTextEmbedder.computeSha256Hex(badMagicFile)))

            // Tampering a single byte invalidates at-rest SHA-256 verification
            validFile.writeBytes(tfliteBytes + byteArrayOf(0x7F))
            assertFalse(OnDeviceTextEmbedder.verifyModelFileIntegrity(validFile, expectedSha))
        } finally {
            validFile.delete()
            badMagicFile.delete()
        }
    }

    @Test
    fun emergentTaxonomyEngine_clustersVectorsAndCalibratesConfidence() {
        val arch1 = MemoryItem(id = "a1", title = "Cedar Joinery", concepts = listOf("architecture", "wood"), categoryId = "cat_arch")
        val arch2 = MemoryItem(id = "a2", title = "Clerestory Light", concepts = listOf("architecture", "daylight"), categoryId = "cat_arch")
        val arch3 = MemoryItem(id = "a3", title = "Acoustic Timber Wall", concepts = listOf("architecture", "acoustics"), categoryId = "cat_arch")
        val cook1 = MemoryItem(id = "c1", title = "Sourdough Hydration", concepts = listOf("baking", "bread"), categoryId = "cat_cook")
        val cook2 = MemoryItem(id = "c2", title = "Cacio e Pepe", concepts = listOf("cooking", "pasta"), categoryId = "cat_cook")

        val vectors = mapOf(
            "a1" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.98f, 0.12f, 0.0f)),
            "a2" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.95f, 0.22f, 0.05f)),
            "a3" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.96f, 0.18f, -0.02f)),
            "c1" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.05f, 0.99f, 0.02f)),
            "c2" to HybridMemoryRetriever.l2Normalize(floatArrayOf(0.08f, 0.97f, -0.04f))
        )

        val buckets = EmergentTaxonomyEngine.clusterArchive(
            items = listOf(arch1, arch2, arch3, cook1, cook2),
            itemVectors = vectors
        )
        assertEquals(2, buckets.size)
        val bucketSets = buckets.map { it.itemIds.toSet() }.toSet()
        assertEquals(setOf(setOf("a1", "a2", "a3"), setOf("c1", "c2")), bucketSets)

        val centroids = EmergentTaxonomyEngine.computeCategoryCentroids(
            items = listOf(arch1, arch2, arch3, cook1, cook2),
            itemVectors = vectors
        )
        assertNotNull(centroids["cat_arch"])
        assertNotNull(centroids["cat_cook"])

        val alignedConf = EmergentTaxonomyEngine.calibrateConfidence(
            llmConfidence = 0.85,
            itemVector = vectors["a1"],
            categoryCentroid = centroids["cat_arch"]
        )
        val misalignedConf = EmergentTaxonomyEngine.calibrateConfidence(
            llmConfidence = 0.85,
            itemVector = vectors["a1"],
            categoryCentroid = centroids["cat_cook"]
        )
        assertTrue("Aligned confidence ($alignedConf) should exceed misaligned ($misalignedConf)", alignedConf > misalignedConf)
        assertTrue("Aligned confidence should pass auto-apply threshold", alignedConf >= EmergentTaxonomyEngine.AUTO_APPLY_CONFIDENCE_THRESHOLD)
        assertTrue("Misaligned confidence should fall below auto-apply threshold", misalignedConf < EmergentTaxonomyEngine.AUTO_APPLY_CONFIDENCE_THRESHOLD)

        assertEquals(
            ClassificationState.AUTO_APPLIED,
            EmergentTaxonomyEngine.decideClassificationState(
                calibratedConfidence = 0.84,
                hasValidCategory = true,
                hasBorderlineProjectSuggestion = false
            )
        )
        assertEquals(
            ClassificationState.NEEDS_REVIEW,
            EmergentTaxonomyEngine.decideClassificationState(
                calibratedConfidence = 0.84,
                hasValidCategory = true,
                hasBorderlineProjectSuggestion = true
            )
        )
        assertEquals(
            ClassificationState.NEEDS_REVIEW,
            EmergentTaxonomyEngine.decideClassificationState(
                calibratedConfidence = 0.65,
                hasValidCategory = true,
                hasBorderlineProjectSuggestion = false
            )
        )
    }

    @Test
    fun emergentTaxonomyEngine_fallsBackToConceptAffinityWithoutVectors() {
        val items = listOf(
            MemoryItem(id = "d1", title = "Swiss Grid", concepts = listOf("design", "typography")),
            MemoryItem(id = "d2", title = "Editorial Kerning", concepts = listOf("design", "typography")),
            MemoryItem(id = "r1", title = "Marathon Pace", concepts = listOf("running", "endurance")),
            MemoryItem(id = "r2", title = "Zone 2 Heart Rate", concepts = listOf("running", "endurance"))
        )
        val buckets = EmergentTaxonomyEngine.clusterArchive(items = items, itemVectors = emptyMap())
        assertEquals(2, buckets.size)
        val allAssigned = buckets.flatMap { it.itemIds }.toSet()
        assertEquals(setOf("d1", "d2", "r1", "r2"), allAssigned)
        assertTrue(buckets.all { it.exemplarTitles.isNotEmpty() && it.topConcepts.isNotEmpty() })
        assertEquals(MemoryIntent.REFERENCE, MemoryIntent.fromValue("reference"))
        assertNull(MemoryIntent.fromValue("invalid"))
    }
}



