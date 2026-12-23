# MemoryFlow — Agent & Engineering Guide

MemoryFlow is an Android (Kotlin + Jetpack Compose Material 3) personal knowledge and insight-joining application backed by Firebase Auth (Google Sign-In via Credential Manager), Cloud Firestore, Firebase AI Logic (Gemini), on-device MediaPipe embeddings, Room local caching, and WorkManager.

---

## Architectural Northstar

**Before designing new features or refactoring existing subsystems, read [`docs/NORTHSTAR_ARCHITECTURE.md`](docs/NORTHSTAR_ARCHITECTURE.md).**

All new code and incremental refactors should move the codebase toward the Northstar architecture rather than adding to legacy god files:
- Prefer **small, single-purpose files (< 400–500 lines)** over expanding `MainActivity`, `MemoryFlowViewModel`, `MemoryRepository`, `WorldChatAgent`, or 1,000+ line screens.
- Keep on-device retrieval, ranking, and insight logic in **pure JVM Kotlin engines** (no Android or Firebase imports) so they stay fast and trivially unit-testable.
- Prefer **on-device intelligence first** (local embeddings, cosine neighborhoods, entity co-occurrence, Daily Dots) and invoke Firebase AI Logic only where generative synthesis or multimodal reasoning adds clear value.
- Follow the **4-phase migration roadmap** in `docs/NORTHSTAR_ARCHITECTURE.md` incrementally—keep every change small, compiling, and test-green.

---

## Non-Negotiable Technical Invariants

1. **App Check Cold-Start Ordering:** Never initialize Firebase or `configureAppCheck()` inside `Application.onCreate()`. Debug App Check tokens arrive via the launch `Intent` in `MainActivity.onCreate()` and `ShareReceiverActivity.onCreate()`; background workers call `ensureAppCheckInitializedForWorker(applicationContext)` at the start of `doWork()`.
2. **Android API 24–37 Compatibility:**
   - Never use `java.time.*` APIs in `app/src/main` (use `java.util.Calendar` + `TimeZone` / epoch millis).
   - Use Room **`@Fts4`** (never FTS5) for local full-text search.
   - Guard API 31+ (`MediaRecorder(context)`) and API 33+ (`getParcelableExtra(..., clazz)`) calls cleanly.
3. **Firestore Rules & Data Hygiene:**
   - Every cloud path is strictly owner-scoped under `users/{userId}` and validated by `firestore.rules` (field allowlists, size limits, immutable `userId`/`createdAt`, server timestamps).
   - Never treat `REMOVED` events from a `.limit(500)` Firestore listener as automatic deletions without checking window eviction (`snapshot.size() < 500` or timestamp bounds).
   - Never hardcode API keys, tokens, or secrets; keep local caches, models, and photos excluded in `backup_rules.xml` and `data_extraction_rules.xml`.
   - Clear all per-account local caches, high-res images, WorkManager jobs, and user insight preferences on sign-out.
4. **UI, Accessibility & Navigation:**
   - Material 3 only via `MaterialTheme.colorScheme` and `LocalMemoryFlowColors` (no hardcoded hex colors in composables).
   - Minimum `48.dp` touch targets on all interactive controls, non-null `contentDescription` for meaningful icons/images, and `Modifier.testTag("snake_case")` on primary interactive elements.
   - Type-safe `@Serializable` routes in Navigation Compose; adaptive `NavigationBar` (compact) and `NavigationRail` + List-Detail (expanded).
5. **Testing & Verification:**
   - Run JVM unit and Robolectric Compose UI tests via `./gradlew :app:testDebugUnitTest`.
   - Never write or run emulator/ADB instrumented tests (`androidTest/`).
   - Keep Robolectric test classes pinned to `@Config(sdk = [36])` and use `androidx.compose.ui.test.junit4.v2.createComposeRule()`.
