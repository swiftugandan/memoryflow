# MemoryFlow — Architecture Reference

> **Status:** Phases 1–4 implemented and verified (Android API 24–37).
>
> **Goal:** Scale MemoryFlow cleanly to **10,000+ memories** as an offline-first personal knowledge engine that joins dots across a user's corpus while keeping modules focused, testable, fast, and safe.

---

## 1. Guiding Architectural Principles

1. **Lazy Process DI + UID-Keyed Session Scope**
   - Process-wide singletons live in a lazy `AppContainer` on `MemoryFlowApplication`.
   - User-bound state, Firestore listeners, semantic index, insight caches, and undo queues live inside `MemoryFlowViewModel` (keyed by Firebase `user.uid` in `rememberMemoryFlowViewModel`) and are torn down cleanly on sign-out or account switch.
2. **Cloud-Authoritative Writes, Local-First Index Reads**
   - Cloud Firestore (`users/{userId}/...`) is the durable multi-device source of truth.
   - Room (`SemanticCacheDatabase` v4) acts as the derived local search (`@Fts4`), vector (`memory_embeddings`), knowledge-graph (`memory_edges`), and durable delete-outbox (`pending_deletes`) mirror.
3. **On-Device Intelligence First, Cloud AI on Demand**
   - MediaPipe Universal Sentence Encoder embeddings, cosine neighborhoods, entity co-occurrence, bridge backfill, recurring-theme detection, cross-cluster bridge detection, and Daily Dot ranking execute locally at zero LLM cost.
   - Firebase AI Logic (Gemini) is reserved for enrichment, multimodal analysis, emergent taxonomy synthesis, collisions, and agentic World Chat.
4. **Unidirectional Data Flow (UDF) with Immutable Projections**
   - Screens render `@Immutable` UI models and emit callbacks to coordinators.
   - Cross-screen one-shot events (snackbars, undo-delete prompts) flow through a buffered `Channel<FeedbackMessage>` collected at the shell `Scaffold`.
5. **Bounded, Modular Files**
   - Keep UI screens, components, and shell modules under 500 LOC, with pure JVM intelligence engines decoupled from Android/Firebase where possible.

---

## 2. Implemented Package & Layer Topology

```text
app/src/main/java/com/example/
├── MainActivity.kt               # Edge-to-edge, App Check init, theme binding, auth gate
├── ShareReceiverActivity.kt      # OS share target (links, text, images, PDFs/docs, audio)
│
├── app/
│   ├── MemoryFlowApplication.kt  # Holds lazy AppContainer (NO eager Firebase/AppCheck in onCreate)
│   └── AppContainer.kt           # Lazy singletons: OkHttp, Firestore, Room, Embedder, ThumbnailDiskCache, Repos, AI
│
├── auth/
│   └── AuthManager.kt            # Google Sign-In via Jetpack Credential Manager + sign-out
│
├── core/
│   ├── AppCheckHelper.kt         # Activity Intent + Worker cold-start App Check initialization
│   ├── ConnectivityMonitor.kt    # NetworkCallback connectivity flow
│   ├── FirestoreErrorHandler.kt  # Typed Firestore error logging & user-facing messages
│   ├── HtmlTextCleaner.kt        # Pure HTML/entity cleaner shared by Keep importer & URL scraper
│   ├── SafeOkHttpClient.kt       # Shared OkHttp pool with public-host SSRF DNS guard
│   └── ThemePreferences.kt       # DataStore prefs (theme, digest toggle, insight dismissals, backfill flag)
│
├── data/
│   ├── Models.kt                 # Firestore/domain models (MemoryItem, ProjectLens, ChatThreadMeta, etc.)
│   ├── MemoryRepository.kt       # Facade over the 6 domain repositories
│   ├── ThumbnailDiskCache.kt     # Bounded LRU memory + atomic disk cache + negative-miss & in-flight coalescing
│   ├── HighResImageStore.kt      # Path-confined per-user full-resolution media storage
│   ├── ImageHelper.kt            # Image decoding, thumbnail encoding, temp capture cleanup
│   ├── VoiceMemoRecorder.kt      # Audio capture & confined temp storage
│   ├── DocumentExtractor.kt      # PDF/document text & cover thumbnail extraction
│   ├── UrlMetadataExtractor.kt   # Safe URL scraping & metadata extraction
│   ├── GoogleKeepImporter.kt     # Google Takeout Keep archive parser
│   ├── ArchiveExporter.kt        # JSON & Markdown archive exporter
│   ├── remote/                   # Aggregate-scoped Firestore repositories (explicit userId everywhere):
│   │   ├── FirestoreSupport.kt
│   │   ├── MemoryItemRepository.kt
│   │   ├── ProjectRepository.kt
│   │   ├── ChatRepository.kt
│   │   ├── TaxonomyRepository.kt
│   │   ├── CollisionRepository.kt
│   │   └── UserAccountRepository.kt
│   └── local/                    # Room v4 (`MIGRATION_2_3`, `MIGRATION_3_4`):
│       ├── SemanticCacheDatabase.kt
│       ├── SemanticCacheDao.kt
│       ├── SemanticCacheEntities.kt
│       ├── FtsQueryBuilder.kt
│       └── VectorBlobCodec.kt
│
├── domain/
│   ├── CorpusDeltaPlanner.kt     # Window-safe Firestore `documentChanges` deletion planner
│   ├── CorpusInsightsStore.kt    # Reactive EntityCatalog, DailyDot queue, 32-entry Neighborhood LRU, Track 2/3 detectors
│   ├── DailyDotEngine.kt         # Deterministic calm insight ranking & rotation
│   └── SingleItemEnrichmentOrchestrator.kt # Unified foreground/background enrichment + InFlightEnrichmentRegistry
│
├── ai/
│   ├── OnDeviceTextEmbedder.kt   # Singleton MediaPipe embedder (unique temp download, MD5/SHA-256 verify, idle close)
│   ├── SemanticIndexManager.kt   # Full-corpus Room mirror + incremental embedding + transactional `memory_edges` sync
│   ├── HybridMemoryRetriever.kt  # RRF hybrid retrieval (dense cosine + Room `@Fts4`/BM25)
│   ├── ConnectionSignalEvaluator.kt # Centralized pure-JVM signal-quality gate (substance, anisotropy, corroboration, calibration)
│   ├── CorpusNeighborhoodEngine.kt / EntityIndexEngine.kt / EmergentTaxonomyEngine.kt / LocalBridgeBackfillEngine.kt
│   ├── MemoryAiService.kt / AutoClassificationAiService.kt # Firebase AI Logic (Gemini)
│   └── agent/                    # Modular AgentX: WorldChatAgent, ChatToolRegistry, ChatToolDeclarations, GroundingContextBuilder
│
├── work/
│   ├── EnrichmentScheduler.kt    # WorkManager scheduling & progress flows
│   ├── EnrichmentWorker.kt       # Dispatcher -> SingleItemEnrichmentHandler, KeepBatchEnrichmentHandler, LocalBridgeBackfillHandler
│   ├── AutoClassifyWorker.kt     # Background taxonomy clustering & classification
│   ├── PendingDeleteWorker.kt    # Durable undo-delete flush surviving process death
│   └── WeeklyCollisionWorker.kt  # Scheduled weekly cross-era collision notifications
│
└── ui/
    ├── MemoryFlowViewModel.kt    # Session coordinator facade keyed by user.uid
    ├── coordinators/             # AccountData, AutoClassification, Capture, ChatSession, Insights, PendingDelete, ProjectsAndCollisions
    ├── navigation/               # Type-safe `@Serializable` routes (`HomeRoute`, `ArchiveRoute(...)`, etc.)
    ├── shell/                    # MemoryFlowAppShell, MemoryFlowShellOverlays, AdaptiveTwoPaneHosts, DetailDestinationHosts, DailyDotActionRouter
    ├── components/               # CaptureSheetContent (+ `capture/`), ClassificationComponents/Dialogs, MemoryVisuals, MemoryThumbnailLoader (`CompositionLocal`), EntityDirectorySheet, DailyDotCard
    ├── screens/                  # Home (+ `home/`), Archive (+ `archive/`), ItemDetail (+ `itemdetail/`), Projects, ProjectDetail (+ `projectdetail/`), Discover (+ `discover/`), ChatWorld (+ `chat/`), Settings (+ `settings/`), AuthScreen
    └── theme/                    # Material 3 Color, Theme (`LocalMemoryFlowColors`), Type
```

---

## 3. Process, Session & Initialization Invariants

- **App Check Cold-Start Ordering (CRITICAL):** Never call `configureAppCheck()` or access `FirebaseFirestore` / `Firebase.ai` inside `MemoryFlowApplication.onCreate()`. Debug App Check tokens arrive via the launch `Intent` extra (`FIREBASE_APPCHECK_DEBUG_TOKEN`) in `MainActivity.onCreate()` and `ShareReceiverActivity.onCreate()`, which MUST execute `configureAppCheck(this, intent)` before any lazy Firebase singleton is accessed. Workers call `ensureAppCheckInitializedForWorker(applicationContext)` at the start of `doWork()`.
- **WorkManager Simplicity:** Keep standard zero-arg `CoroutineWorker(appContext, params)` constructors and resolve shared singletons via `applicationContext.appContainer` rather than overriding `WorkManagerInitializer` in `AndroidManifest.xml`.
- **Embedder Memory & Download Safety:** `OnDeviceTextEmbedder` downloads to a unique temp file under its `initMutex` before atomic `renameTo()`, verifies GCS MD5 + TFLite `"TFL3"` header + at-rest SHA-256 sidecar, and releases the native `TextEmbedder` interpreter after inactivity.

---

## 4. Data, Delta Sync & Media Scaling

### Window-Safe Firestore Delta Sync into Room
Firestore’s live listener (`.orderBy("createdAt", DESC).limit(500)`) updates Room incrementally via `snapshot.documentChanges`:
- **`ADDED` / `MODIFIED`:** Upsert only changed rows into `cached_memories` and atomically refresh explicit bridges in `memory_edges` (`replaceExplicitEdgesForItems`).
- **`REMOVED` (Window-Eviction Guard):** Never blindly delete a Room row on `REMOVED` from a `.limit(500)` query. Only delete on `REMOVED` when `snapshot.size() < 500` or the removed document’s `createdAt` is strictly newer than the oldest document remaining in the live window. Older deletions (> #500) are reconciled during paginated backfill and explicit `onItemDeleted()`.

### Local Room Schema (`SemanticCacheDatabase` v4)
- `cached_memories`: Full-corpus metadata mirror indexed by `(userId, createdAtEpochMs)`.
- `cached_memories_fts`: **`@Fts4(contentEntity = CachedMemoryEntity::class)`** virtual table (API 24–37 safe; never FTS5).
- `memory_embeddings`: `(userId, itemId, modelVersion, contentHash, vectorBlob)` preserved across `MIGRATION_2_3` and `MIGRATION_3_4`.
- `memory_edges`: Normalized local knowledge-graph edges `(userId, sourceId, targetId, kind, weight, rationale)` synced transactionally and consulted by `CorpusInsightsStore`.
- `pending_deletes`: Durable undo-delete queue flushed by `PendingDeleteWorker`.

### Bandwidth & Media Scaling
- **Lazy Thumbnails (`item_media` + `ThumbnailDiskCache`):** New captures write thumbnails to owner-scoped `users/{userId}/item_media/{itemId}` in the same write batch as the lean `items/{itemId}` doc. `ThumbnailDiskCache` provides bounded in-memory LRU, atomic temp-and-rename disk writes with 24 MB eviction, negative-miss TTL caching (preventing repeated Firestore reads on scroll for thumbnail-less items), and per-key in-flight coalescing. Legacy inline `imageBase64Thumbnail` fields remain read-compatible.
- **Transactional Chat Thread Summaries (`chat_threads`):** The permanent global `chat_messages` listener is retired. The thread switcher observes lightweight `chat_threads` metadata maintained via Firestore transactions on send, rename/pin, and message delete, paired with an active-thread-scoped listener (`whereEqualTo("threadId", activeThreadId)`) and a one-time paginated legacy backfill tracked in `ThemePreferences`.

---

## 5. Hybrid Intelligence, Insights & Adaptive UI

- **`ConnectionSignalEvaluator` & `CorpusInsightsStore`:** All on-device and Gemini-authored connection pipelines share `ConnectionSignalEvaluator` to filter non-substantive stubs, generic stop-concepts/entities, near-duplicates, dense-corpus embedding anisotropy, generic boilerplate rationales, and ungrounded project auto-routing. `CorpusInsightsStore` runs on `Dispatchers.Default` with full-corpus signature hashing for its 32-entry Neighborhood LRU cache, persisted `memory_edges` consultation, canonical `entityCatalog`, `dailyDotQueue`, and Track 2/3 `recurringThemes` + `crossClusterBridges` surfaced on `DiscoverScreen`.
- **Modular AgentX (`ai/agent/`):** `WorldChatAgent` coordinates `ChatToolRegistry`, `ChatToolDeclarations`, and `GroundingContextBuilder` for bounded tool-calling, Turn-0 anchor pinning, and streaming synthesis.
- **Lifecycle-Safe Listeners & Adaptive Layout:** Listeners use `SharingStarted.WhileSubscribed(5_000)` + `collectAsStateWithLifecycle()`. `MemoryFlowAppShell` adapts between `NavigationBar` (compact) and `NavigationRail` + two-pane List-Detail (`AdaptiveTwoPaneHosts`) on expanded screens (`>= 600.dp`).

---

## 6. Security, Privacy & Testing Guardrails

- **Zero-Trust Cloud Rules (`firestore.rules`):** Every path under `users/{userId}` (`items`, `item_media`, `projects`, `collisions`, `chat_messages`, `chat_threads`, `smart_categories`) enforces owner-only access, field allowlists, size bounds, and immutable `userId`/`createdAt`.
- **Account Isolation & Backup Hygiene:** Sign-out cancels user WorkManager jobs, commits pending deletes, clears Room user rows, deletes high-res media and `ThumbnailDiskCache` entries, and wipes user insight preferences while preserving device theme. `backup_rules.xml` and `data_extraction_rules.xml` exclude local caches, models, DBs, and private photos.
- **Testing:** Run all JVM unit and Robolectric Compose UI tests via `./gradlew :app:testDebugUnitTest` (Robolectric pinned to `@Config(sdk = [36])`, Compose rules via `androidx.compose.ui.test.junit4.v2.createComposeRule()`). Never add `androidTest/` emulator tests.

---

## 7. Completed Roadmap

| Phase | Focus | Key Deliverables | Status |
| :--- | :--- | :--- | :--- |
| **Phase 1** | **Process Container & Shared Resources** | `MemoryFlowApplication` + lazy `AppContainer`; shared `OkHttpClient`, `OnDeviceTextEmbedder`, `Firestore`, `Room`, `ThemePreferences`; pure `HtmlTextCleaner`. | **Done** |
| **Phase 2** | **Lifecycle, Delta Sync & Routing Hygiene** | Background-safe `WhileSubscribed(5_000)` listeners; window-safe `documentChanges` delta sync; buffered `Channel<FeedbackMessage>`; typed `ArchiveRoute` arguments. | **Done** |
| **Phase 3** | **Domain Modularity & AgentX** | 6 domain repositories; split `EnrichmentWorker` handlers; modular `WorldChatAgent` (`ChatToolRegistry`, `GroundingContextBuilder`); 7 ViewModel coordinators; thin `MainActivity`. | **Done** |
| **Phase 4** | **10,000+ Scale & Track 2/3 Readiness** | Room v4 `@Fts4`, `pending_deletes` + `PendingDeleteWorker`, transactional `memory_edges` (`MIGRATION_2_3`/`MIGRATION_3_4`), transactional `chat_threads` summaries retiring global chat listener, lazy `item_media` + hardened `ThumbnailDiskCache`, `CorpusInsightsStore` + Discover pattern/bridge cards, and `< 500` LOC UI modularization. | **Done** |
