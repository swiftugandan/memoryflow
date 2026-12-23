package com.example.app

import android.content.Context
import com.example.R
import com.example.ai.AutoClassificationAiService
import com.example.ai.MemoryAiService
import com.example.ai.OnDeviceTextEmbedder
import com.example.ai.WorldChatAgent
import com.example.core.ThemePreferences
import com.example.data.MemoryRepository
import com.example.data.ThumbnailDiskCache
import com.example.data.UrlMetadataExtractor
import com.example.data.local.SemanticCacheDao
import com.example.data.local.SemanticCacheDatabase
import com.example.domain.SingleItemEnrichmentOrchestrator
import com.google.firebase.firestore.FirebaseFirestore
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Process-wide lazy dependency container shared across Activities and WorkManager Workers.
 *
 * CRITICAL INVARIANT:
 * All Firebase / Firestore / AI Logic instances are strictly `by lazy` so [MemoryFlowApplication.onCreate]
 * NEVER initializes Firebase or App Check before [com.example.MainActivity.onCreate] or
 * [com.example.ShareReceiverActivity.onCreate] reads `FIREBASE_APPCHECK_DEBUG_TOKEN` from the launch Intent.
 */
class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext

    val safeHttpClient: OkHttpClient by lazy {
        UrlMetadataExtractor.buildSafeHttpClient()
    }

    val modelDownloadHttpClient: OkHttpClient by lazy {
        safeHttpClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    val themePreferences: ThemePreferences by lazy {
        ThemePreferences(appContext)
    }

    val semanticDatabase: SemanticCacheDatabase by lazy {
        SemanticCacheDatabase.getInstance(appContext)
    }

    val semanticCacheDao: SemanticCacheDao by lazy {
        semanticDatabase.semanticCacheDao()
    }

    val urlMetadataExtractor: UrlMetadataExtractor by lazy {
        UrlMetadataExtractor(client = safeHttpClient)
    }

    val thumbnailDiskCache: ThumbnailDiskCache by lazy {
        ThumbnailDiskCache()
    }

    val textEmbedder: OnDeviceTextEmbedder by lazy {
        OnDeviceTextEmbedder(
            appContext = appContext,
            httpClient = modelDownloadHttpClient
        )
    }

    // --- Strictly lazy Firebase & AI Logic singletons (only resolved after App Check init) ---

    val firestore: FirebaseFirestore by lazy {
        val databaseId = appContext.getString(R.string.firestore_database_id)
        FirebaseFirestore.getInstance(databaseId)
    }

    val memoryRepository: MemoryRepository by lazy {
        MemoryRepository(firestore)
    }

    val memoryAiService: MemoryAiService by lazy {
        MemoryAiService()
    }

    val autoClassificationAiService: AutoClassificationAiService by lazy {
        AutoClassificationAiService()
    }

    val worldChatAgent: WorldChatAgent by lazy {
        WorldChatAgent()
    }

    val singleItemEnrichmentOrchestrator: SingleItemEnrichmentOrchestrator by lazy {
        SingleItemEnrichmentOrchestrator(
            repository = memoryRepository,
            aiService = memoryAiService,
            urlExtractor = urlMetadataExtractor,
            dao = semanticCacheDao
        )
    }

    companion object {
        @Volatile
        private var fallbackInstance: AppContainer? = null

        fun from(context: Context): AppContainer {
            val app = context.applicationContext
            if (app is MemoryFlowApplication) {
                return app.appContainer
            }
            return fallbackInstance ?: synchronized(this) {
                fallbackInstance ?: AppContainer(app).also { fallbackInstance = it }
            }
        }
    }
}

val Context.appContainer: AppContainer
    get() = AppContainer.from(this)
