# MemoryFlow — Northstar Architecture (Reviewed)

> **Status:** Implemented & verified across Phases 1–3 and core Phase 4 foundations (Android API 24–37, lazy `AppContainer` preserving Firebase App Check ordering, window-safe Firestore delta sync, 6 domain repositories, Room v3 `@Fts4` + `MIGRATION_2_3` + `PendingDeleteWorker`, modular AgentX/Workers/ViewModel coordinators, and decomposed Compose UI shells & screens).
>
> **Goal:** Scale MemoryFlow cleanly to **10,000+ memories** as an offline-first personal knowledge engine that joins dots across a user's corpus while keeping files modular, testable, fast, and safe for both human engineers and coding agents.

---

## 1. Guiding Architectural Principles

1. **Strict Scope Separation (`AppScope` vs. `UserSessionScope` vs. `FeatureScope`)**
   - Process-wide infrastructure lives once in a lazy `AppContainer` on `MemoryFlowApplication`.
   - User-bound caches, sync engines, insight stores, and undo queues live in a `UserSessionScope` keyed by Firebase UID and torn down deterministically on sign-out or account switch.
2. **Cloud-Authoritative Writes, Local-First Index Reads**
   - Firestore (`users/{userId}/...`) is the durable multi-device source of truth.
   - Room (`SemanticCacheDatabase`) acts as the **derived local search, vector, and corpus-index mirror** so every screen, insight engine, and AI tool queries one consistent local projection without repeating cloud reads.
3. **On-Device Intelligence First, Cloud AI on Demand**
   - Embeddings, cosine neighborhoods, entity co-occurrence, bridge backfill, and Daily Dot ranking execute locally on-device at zero LLM cost.
   - Firebase AI Logic (Gemini) is reserved for high-leverage enrichment, multimodal understanding, cluster synthesis, collisions, and agentic chat.
4. **Unidirectional Data Flow (UDF) with Immutable Projections**
   - Firestore DTOs stay in the data layer; screens render `@Immutable` UI projection models and emit typed intents.
   - Cross-screen one-shot events (snackbars, undo-delete actions) flow through a session-scoped buffered `Channel` (`UserFeedbackBus`) so back-navigation never kills an Undo prompt.
5. **Bounded, Agent-Friendly Files**
   - Target **< 400 lines per file** with single-purpose modules, explicit `userId` parameters in repositories, and zero Android/Firebase imports inside pure intelligence engines.

---

## 2. Target Package & Layer Topology

Within `:app`, enforce one-way dependencies:
`feature/*` → `domain/*`, `intelligence/*`, `data/model/*`, `core/*`
`domain/*` → `data/*`, `intelligence/*`, `core/*`
`intelligence/insights/*` & `intelligence/retrieval/*` → `data/model/*`, `core/common/*` *(pure JVM Kotlin)*

```text
app/src/main/java/com/example/
├── app/                          # Process entry, lazy DI graph, user session lifecycle
│   ├── MemoryFlowApplication.kt  # Holds lazy AppContainer (NO eager Firebase/AppCheck in onCreate)
│   ├── AppContainer.kt           # Process singletons (OkHttp, Firestore, Room, Embedder, Prefs, Repos)
│   └── UserSessionManager.kt     # Creates/cancels UserSessionScope keyed by Firebase UID
│
├── core/                         # Shared infrastructure (zero feature coupling)
│   ├── common/                   # AppDispatchers, Clock, HtmlTextCleaner, Result/Error mapping
│   ├── network/                  # Shared SafeOkHttpClient (public-host DNS guard), ConnectivityMonitor
│   ├── security/                 # AppCheckHelper (Activity Intent + Worker cold-start init)
│   ├── preferences/              # AppPreferences (theme) vs UserInsightPreferences (cleared on sign-out)
│   └── ui/                       # Material 3 Theme, Color, Type, shared primitives, WindowSizeClass helpers
│
├── data/                         # Domain-scoped repositories & local/media storage
│   ├── model/                    # Domain models (Memory, ProjectLens, Collision, ChatThread, SmartCategory)
│   ├── remote/                   # Firestore DTOs + mappers, split by aggregate (explicit userId everywhere):
│   │   ├── MemoryItemRepository.kt
│   │   ├── ProjectRepository.kt
│   │   ├── ChatRepository.kt
│   │   ├── TaxonomyRepository.kt
│   │   ├── CollisionRepository.kt
│   │   └── UserAccountRepository.kt
│   ├── local/                    # Room DB (targeted migrations), DAOs, @Fts4 lexical index, VectorBlobCodec
│   ├── media/                    # HighResImageStore, ThumbnailDiskCache, ImageHelper, VoiceMemoRecorder, DocumentExtractor
│   └── portability/              # GoogleKeepImporter, ArchiveExporter, UrlMetadataExtractor
│
├── intelligence/                 # On-device + cloud AI subsystems
│   ├── embedding/                # Singleton OnDeviceTextEmbedder (unique temp file + idle auto-close), SemanticIndexEngine
│   ├── retrieval/                # HybridMemoryRetriever (RRF: dense cosine + Room @Fts4/BM25)
│   ├── insights/                 # CorpusNeighborhoodEngine, EntityIndexEngine, LocalBridgeBackfillEngine, DailyDotEngine, EmergentTaxonomyEngine
│   ├── cloud/                    # MemoryAiService, AutoClassificationAiService (Firebase AI Logic)
│   └── agent/                    # WorldChatAgent, ChatToolRegistry (pluggable AgentTool classes), GroundingContextBuilder, CitationFormatter
│
├── domain/                       # Cross-repository orchestrators & sync
│   ├── capture/                  # CaptureMemoryUseCase, SingleItemEnrichmentOrchestrator, InFlightEnrichmentRegistry
│   ├── insights/                 # CorpusInsightsStore (reactive EntityCatalog + DailyDot + Neighborhood LRU cache)
│   ├── sync/                     # CorpusDeltaSyncEngine (window-safe Firestore documentChanges -> Room)
│   └── account/                  # SignOutUseCase, DeleteAccountUseCase, DurableUndoDeleteManager
│
├── work/                         # WorkManager workers (read AppContainer via Context extension)
│   ├── WorkScheduler.kt
│   ├── SingleEnrichmentWorker.kt
│   ├── KeepBatchEnrichmentWorker.kt
│   ├── LocalBridgeBackfillWorker.kt
│   ├── AutoClassifyWorker.kt
│   └── WeeklyCollisionWorker.kt
│
└── feature/                      # Self-contained UI vertical slices
    ├── auth/                     # AuthScreen, AuthManager (Credential Manager Google Sign-In)
    ├── shell/                    # Thin MainActivity, MemoryFlowAppShell, MemoryFlowNavHost, UserFeedbackBus
    ├── home/                     # HomeViewModel, HomeScreen, DailyDotCard, BentoGrid
    ├── archive/                  # ArchiveViewModel, ArchiveScreen, EntityDirectorySheet, ReviewQueueSheet
    ├── itemdetail/               # ItemDetailViewModel, ItemDetailScreen, NeighborhoodSection, ClassificationEditor
    ├── projects/                 # ProjectsViewModel, ProjectsScreen, ProjectDetailScreen
    ├── discover/                 # DiscoverViewModel, DiscoverScreen, CollisionCard
    ├── chat/                     # ChatViewModel, ChatWorldScreen, ChatMessageList, ChatComposerBar, ChatThreadsSheet
    ├── capture/                  # CaptureViewModel, CaptureSheetContent, ShareReceiverActivity
    └── settings/                 # SettingsViewModel, SettingsScreen, SemanticIndexStatusCard
```

---

## 3. Process, Session & DI Architecture

### Two-Tier Lazy Manual DI (`AppContainer` + `UserSessionScope`)

```text
MemoryFlowApplication
 └── appContainer: AppContainer (Process Singleton; Firebase/AI properties strictly `by lazy`)
      ├── appDispatchers: AppDispatchers
      ├── safeHttpClient: OkHttpClient (single shared pool; public-host DNS guard)
      ├── firestore: FirebaseFirestore (lazy — resolved once from firestore_database_id)
      ├── semanticDb: SemanticCacheDatabase (single Room instance)
      ├── textEmbedder: OnDeviceTextEmbedder (single mmap + Mutex + unique temp file + idle auto-close)
      ├── appPreferences: AppPreferences (device-wide theme; survives sign-out)
      ├── userInsightPrefs: UserInsightPreferences (dismissals, backfill fingerprints; wiped on sign-out)
      ├── urlMetadataExtractor: UrlMetadataExtractor (reuses safeHttpClient)
      ├── aiServices: MemoryAiService, AutoClassificationAiService, WorldChatAgent (lazy)
      ├── repositories: MemoryItem/Project/Chat/Taxonomy/Collision/UserAccount (lazy)
      └── userSessionManager: UserSessionManager
           └── UserSessionScope (keyed by UID; cancelled on sign-out/switch)
                ├── sessionScope: CoroutineScope (SupervisorJob)
                ├── corpusDeltaSyncEngine: CorpusDeltaSyncEngine
                ├── semanticIndexEngine: SemanticIndexEngine
                ├── corpusInsightsStore: CorpusInsightsStore
                ├── userFeedbackBus: Channel<FeedbackEvent> (buffered, cross-screen snackbar + undo)
                └── durableUndoDeleteManager: DurableUndoDeleteManager
```

### Critical Initialization & Worker Invariants
- **App Check Debug Token Ordering (CRITICAL):** Never call `configureAppCheck()` or access `FirebaseFirestore` / `Firebase.ai` inside `MemoryFlowApplication.onCreate()`. Debug App Check tokens arrive via the launch `Intent` extra (`FIREBASE_APPCHECK_DEBUG_TOKEN`) in `MainActivity.onCreate()` and `ShareReceiverActivity.onCreate()`, which MUST execute `configureAppCheck(this, intent)` before any lazy Firebase singleton is accessed. Workers call `ensureAppCheckInitializedForWorker(applicationContext)` at the start of `doWork()`.
- **WorkManager Simplicity:** Keep standard zero-arg `CoroutineWorker(appContext, params)` constructors and resolve shared singletons via `applicationContext.appContainer` rather than overriding `WorkManagerInitializer` in `AndroidManifest.xml`. This keeps both production WorkManager and Robolectric tests rock-solid.
- **Embedder Memory & Download Safety:** `OnDeviceTextEmbedder` downloads to `File.createTempFile("use_model_", ".tmp", modelsDir())` under its `initMutex` before atomic `renameTo()`, verifies GCS MD5 + TFLite `"TFL3"` header + at-rest SHA-256 sidecar, and releases the native `TextEmbedder` interpreter after ~2–3 minutes of inactivity (re-mapping cleanly from disk in ~50 ms when needed).
- **Pure HTML Cleaner:** Extract `HtmlTextCleaner` as a stateless object in `core/common/` so `GoogleKeepImporter` never allocates a `UrlMetadataExtractor` or `OkHttpClient` per imported note.

---

## 4. Data, Delta Sync & Knowledge-Graph Storage

### Window-Safe Firestore Delta Sync into Room
Firestore’s live listener (`.orderBy("createdAt", DESC).limit(500)`) updates Room incrementally via `snapshot.documentChanges` instead of rewriting up to 500 rows on every mutation:

- **`ADDED` / `MODIFIED`:** Upsert only changed rows into `cached_memories` (`O(changed)` instead of `O(500)`).
- **`REMOVED` (Window-Eviction Guard):** Never blindly delete a Room row on `REMOVED` from a `.limit(500)` query—adding item #501 evicts item #500 from the top-500 window even though #500 still exists in Firestore. Only delete from Room on `REMOVED` when:
  1. `snapshot.size() < 500` (the entire archive fits in the live window), **or**
  2. The removed document’s `createdAt` is strictly newer than the oldest document remaining in the snapshot.
  Older deletions (> #500) are reconciled during paginated backfill and explicit `onItemDeleted()`.

### Local Room Schema (`SemanticCacheDatabase`)
- `cached_memories`: Full-corpus metadata projection indexed by `(userId, createdAtEpochMs)`, `categoryId`, `enrichmentStatus`.
- `cached_memories_fts`: **`@Fts4(contentEntity = CachedMemoryEntity::class)`** virtual table (API 24–37 safe — do **not** use FTS5, which lacks Room native annotations and reliable API 24–29 SQLite support).
- `memory_embeddings`: `(userId, itemId, modelVersion, contentHash, vectorBlob)` — preserved across schema bumps via targeted `Migration(n, n+1)` so users do not re-embed thousands of notes after an app update.
- `memory_edges` *(Phase 4)*: Normalized local + cloud graph edges `(userId, sourceId, targetId, kind, weight, rationale)` powering Track 2/3 graph exploration.
- `pending_deletes` *(Phase 4)*: Durable undo-delete queue flushed by a short-delayed WorkManager job, replacing best-effort `onCleared()` flushes that can be dropped on process death.

### Bandwidth & Media Scaling (Without Unprovisioned Firebase Storage)
- **Thumbnails:** Keep hot `items` documents lean by either capping thumbnail payloads (~35–50 KB) with disk-backed decoding (`ThumbnailDiskCache` + `HighResImageStore`) or moving thumbnail blobs to a lazy-loaded Firestore subcollection (`users/{userId}/item_media/{itemId}`), avoiding any dependency on unprovisioned Firebase Storage.
- **Chat Thread Summaries (Rules-Gated):** Do not drop the global `observeChatMessages` listener until:
  1. `firestore.rules` (`isValidChatThreadMeta`) is updated and deployed to allow summary fields (`lastMessagePreview`, `messageCount`), and
  2. A one-time backfill populates `chat_threads/{threadId}` docs for existing conversations created before thread metadata existed.

---

## 5. Hybrid Intelligence & AgentX Pipeline

### Reactive On-Device Insights (`CorpusInsightsStore`)
Lives in `UserSessionScope` and computes on `Dispatchers.Default` with debounced invalidation on corpus/vector deltas:
- **Entity Index:** Normalized entities, bridge-entity distinct theme counts, and fast archive filtering.
- **Neighborhood LRU Cache:** Per-item `ItemNeighborhood` (Related, Cross-Domain Echoes, Time-Capsule Echoes) invalidated when `vectorsVersion` bumps.
- **Daily Dot Feed:** Deterministic, diversity-filtered daily insights backed by `UserInsightPreferences`.
- **Extensibility:** Ready for Track 2/3 engines (Recurring Theme Detector, Contradiction Surfacer, Weekly Synthesis Brief) without adding UI or ViewModel bloat.

### Modular AgentX (`WorldChatAgent`)
- **`ChatToolRegistry`**: Pluggable `AgentTool` interface — each tool (`search_memories`, `get_memory_details`, `browse_by_category`, `browse_by_intent`, `browse_by_concept`, `browse_by_entity`, `get_item_neighborhood`, `browse_by_timeline`, `list_projects`) is self-contained with its own schema, input validation, and unit test.
- **`GroundingContextBuilder`**: Single deterministic builder for Turn-0 anchor pinning (Daily Dot, Echo Compare, Entity Trace, Discover Collision, Project Lens), World Map summary, and context-window budgeting.
- **`ChatStreamEngine`**: Manages Gemini streaming, bounded tool-call loops, fallback thinking levels, timeout handling, and clean cancellation.

---

## 6. Presentation, Lifecycle & Adaptive UI

- **Thin `MainActivity` + Typed Routes:** `MainActivity` shrinks to edge-to-edge setup, App Check init, theme binding, and auth gating. Replace mutable `pendingArchive*` flags with typed parameters on `@Serializable data class ArchiveRoute(initialQuery, initialCategoryId, initialEntity, openReviewQueue)`.
- **Background-Safe Firestore Listeners (No Extra Lifecycle Lib Needed):** Remove permanent `viewModelScope.launch { liveItemsState.collect ... }` loops from `ViewModel.init`. With `SharingStarted.WhileSubscribed(5_000)` and `collectAsStateWithLifecycle()`, Firestore listeners naturally pause 5 seconds after backgrounding. Run pending-item resume and auto-classification checks on foreground entry (`ON_START`) or explicit capture/import events.
- **Cross-Screen Undo & Feedback (`UserFeedbackBus`):** Keep snackbar and undo-delete state in `UserSessionScope` and collect it in `MemoryFlowAppShell`'s `Scaffold`, so popping `ItemDetailScreen` after tapping Delete never cancels the Undo snackbar.
- **Composable Stability & File Splitting:** Introduce `@Immutable` UI list-item models for `LazyColumn` rows and decompose 1,000+ line screens (`ChatWorldScreen`, `ItemDetailScreen`, `ArchiveScreen`, `CaptureSheetContent`) into focused sub-files (< 350 lines each).

---

## 7. Security, Privacy & Testing Guardrails

- **Zero-Trust Cloud Rules:** All Firestore paths remain strictly owner-scoped under `users/{userId}` with field allowlists, size bounds, and immutable `userId`/`createdAt`.
- **Account Isolation:** Sign-out cancels `UserSessionScope` and user WorkManager jobs, clears Room user rows, deletes local high-res media, and clears `UserInsightPreferences` while preserving device `AppPreferences`.
- **Backup Hygiene:** `backup_rules.xml` and `data_extraction_rules.xml` exclude local Room DBs, embeddings, models, high-res photos, DataStore, and SharedPreferences.
- **Testing Pyramid:**
  - Pure JVM unit tests for all retrieval, insight, delta-sync, and `AgentTool` classes.
  - Coroutine ViewModel tests (`runTest`) for state transitions, cancellation, and offline degradation.
  - Robolectric Compose CUJ tests using `androidx.compose.ui.test.junit4.v2.createComposeRule()` and `@Config(sdk = [36])`.

---

## 8. Phased Migration Roadmap (Incremental, Always Green)

| Phase | Focus | Concrete Deliverables | Status |
| :--- | :--- | :--- | :--- |
| **Phase 1** | **Process Container & Shared Resources** | Add `MemoryFlowApplication` + lazy `AppContainer` (keeping App Check in Activity/Worker cold starts); share one `OkHttpClient`, `OnDeviceTextEmbedder` (unique temp file + idle auto-close), `Firestore`, `Room`, and preferences across Activities and Workers; extract pure `HtmlTextCleaner`. | **Done** |
| **Phase 2** | **Lifecycle, Delta Sync & Routing Hygiene** | Remove permanent `ViewModel.init` `liveItemsState` collectors; implement window-safe `documentChanges` delta sync into Room; move snackbars/undo to buffered `Channel<FeedbackMessage>`; migrate `pendingArchive*` flags into typed `ArchiveRoute` arguments. | **Done** |
| **Phase 3** | **Domain Modularity & AgentX** | Split `MemoryRepository` by aggregate with explicit `userId` everywhere; split `EnrichmentWorker` handlers; modularize `WorldChatAgent` into `ChatToolRegistry` + `GroundingContextBuilder` + `ChatToolDeclarations`; split ViewModel coordinators; decompose `MainActivity`, `ChatWorldScreen`, `ItemDetailScreen`, and `ArchiveScreen` and add `@Immutable` annotations. | **Done** |
| **Phase 4** | **10,000+ Scale & Track 2/3 Readiness** | Add Room `@Fts4`, `pending_deletes` + `PendingDeleteWorker`, and targeted `MIGRATION_2_3` preserving embeddings (**Done**). Future: `memory_edges`, rules-gated thread-summary backfill, lazy `item_media` thumbnails + `ThumbnailDiskCache`, and Track 2/3 insight engines on `CorpusInsightsStore`. | **Core Done** |
