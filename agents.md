# MemoryFlow — Agent & Engineering Guide

MemoryFlow is an Android (Kotlin + Jetpack Compose Material 3) personal knowledge and insight-joining application backed by Firebase Auth (Google Sign-In via Credential Manager), Cloud Firestore, Firebase AI Logic (Gemini), on-device MediaPipe embeddings, Room local caching, and WorkManager.

---

## Architecture Reference

**Before designing new features or modifying existing subsystems, read [`docs/NORTHSTAR_ARCHITECTURE.md`](docs/NORTHSTAR_ARCHITECTURE.md).**

All 4 phases of the Northstar architecture are implemented. Preserve these design habits in every change:
- Keep UI screens, components, and shell modules **modular and under 500 lines**, adding focused helpers/sub-packages rather than growing existing screens or ViewModels.
- Keep on-device retrieval, ranking, and insight logic in **pure JVM Kotlin engines** (no Android or Firebase imports) so they remain fast and unit-testable.
- Prefer **on-device intelligence first** (local embeddings, cosine neighborhoods, `memory_edges`, entity co-occurrence, Daily Dots, recurring themes, cross-cluster bridges) and invoke Firebase AI Logic only where generative synthesis or multimodal reasoning adds clear value.
- Inject shared dependencies via constructors (e.g. `ThumbnailDiskCache`, repositories, coordinators) rather than calling `appContainer` directly inside ViewModels or coordinators.

---

## Non-Negotiable Technical Invariants

1. **App Check Cold-Start Ordering:** Never initialize Firebase or `configureAppCheck()` inside `Application.onCreate()`. Debug App Check tokens arrive via the launch `Intent` in `MainActivity.onCreate()` and `ShareReceiverActivity.onCreate()`; background workers call `ensureAppCheckInitializedForWorker(applicationContext)` at the start of `doWork()`.
2. **Android API 24–37 Compatibility:**
   - Never use `java.time.*` APIs in `app/src/main` (use `java.util.Calendar` + `TimeZone` / epoch millis).
   - Use Room **`@Fts4`** (never FTS5) for local full-text search, and preserve embeddings/cache across schema bumps via targeted `Migration`s.
   - Guard API 31+ (`MediaRecorder(context)`) and API 33+ (`getParcelableExtra(..., clazz)`) calls cleanly.
3. **Firestore Rules, Bandwidth & Data Hygiene:**
   - Every cloud path is strictly owner-scoped under `users/{userId}` (`items`, `item_media`, `projects`, `collisions`, `chat_messages`, `chat_threads`, `smart_categories`) and validated by `firestore.rules` (field allowlists, size limits, immutable `userId`/`createdAt`, server timestamps).
   - Never treat `REMOVED` events from a `.limit(500)` Firestore listener as automatic deletions without checking window eviction (`CorpusDeltaPlanner`).
   - Keep `chat_threads` summary updates transactional and never re-introduce a permanent global `chat_messages` listener.
   - Keep thumbnail fetches routed through `ThumbnailDiskCache` (negative-miss cache + in-flight coalescing + atomic disk writes) so thumbnail-less items do not trigger repeated Firestore reads on scroll.
   - Never hardcode API keys, tokens, or secrets; keep local caches, models, and photos excluded in `backup_rules.xml` and `data_extraction_rules.xml`.
   - Clear all per-account local caches (Room, high-res images, `ThumbnailDiskCache`, WorkManager jobs, and user insight preferences) on sign-out and account deletion.
4. **UI, Accessibility & Navigation:**
   - Material 3 only via `MaterialTheme.colorScheme` and `LocalMemoryFlowColors` (no hardcoded hex colors in composables).
   - Minimum `48.dp` touch targets on all interactive controls, non-null `contentDescription` for meaningful icons/images, and `Modifier.testTag("snake_case")` on primary interactive elements.
   - Type-safe `@Serializable` routes in Navigation Compose; adaptive `NavigationBar` (compact) and `NavigationRail` + List-Detail (expanded).
5. **Testing & Verification:**
   - Run JVM unit and Robolectric Compose UI tests via `./gradlew :app:testDebugUnitTest`.
   - Never write or run emulator/ADB instrumented tests (`androidTest/`).
   - Keep Robolectric test classes pinned to `@Config(sdk = [36])` and use `androidx.compose.ui.test.junit4.v2.createComposeRule()`.
