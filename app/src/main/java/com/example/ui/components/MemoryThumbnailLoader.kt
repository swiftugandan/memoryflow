package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.data.ThumbnailDiskCache

/**
 * Decouples Compose media surfaces (`MemoryItemThumb`, `ItemDetailScreen`,
 * `FullImageLightboxDialog`) from direct `context.appContainer` lookups, enabling clean
 * root injection in `MainActivity` and safe zero-I/O isolation in previews and UI tests.
 */
@Immutable
interface MemoryThumbnailLoader {
    fun getCachedInMemory(userId: String, itemId: String): Bitmap?

    suspend fun loadThumbnail(
        context: Context,
        userId: String,
        itemId: String,
        inlineBase64: String?,
        allowRemoteFetch: Boolean
    ): Bitmap?
}

object NoOpMemoryThumbnailLoader : MemoryThumbnailLoader {
    override fun getCachedInMemory(userId: String, itemId: String): Bitmap? = null

    override suspend fun loadThumbnail(
        context: Context,
        userId: String,
        itemId: String,
        inlineBase64: String?,
        allowRemoteFetch: Boolean
    ): Bitmap? = null
}

/**
 * Lazy-backed production loader that defers accessing [ThumbnailDiskCache] and remote
 * Firestore media fetches until an actual thumbnail lookup occurs.
 */
class LazyMemoryThumbnailLoader(
    private val thumbnailDiskCacheProvider: () -> ThumbnailDiskCache,
    private val fetchRemoteMedia: suspend (itemId: String) -> String?
) : MemoryThumbnailLoader {

    override fun getCachedInMemory(userId: String, itemId: String): Bitmap? =
        thumbnailDiskCacheProvider().getCachedInMemory(userId, itemId)

    override suspend fun loadThumbnail(
        context: Context,
        userId: String,
        itemId: String,
        inlineBase64: String?,
        allowRemoteFetch: Boolean
    ): Bitmap? = thumbnailDiskCacheProvider().loadThumbnail(
        context = context,
        userId = userId,
        itemId = itemId,
        inlineBase64 = inlineBase64,
        fetchRemoteMedia = {
            if (allowRemoteFetch && itemId.isNotBlank()) {
                fetchRemoteMedia(itemId)
            } else {
                null
            }
        }
    )
}

val LocalMemoryThumbnailLoader = staticCompositionLocalOf<MemoryThumbnailLoader> {
    NoOpMemoryThumbnailLoader
}
