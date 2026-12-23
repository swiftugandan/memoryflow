package com.example.ui.navigation

import kotlinx.serialization.Serializable

/**
 * Type-safe Navigation Compose route keys for MemoryFlow.
 * Kept explicitly in `proguard-rules.pro` for release R8 builds.
 */
@Serializable
data object HomeRoute

@Serializable
data object ProjectsRoute

@Serializable
data object DiscoverRoute

@Serializable
data object MoreRoute

@Serializable
data class ArchiveRoute(
    val initialQuery: String = "",
    val initialCategoryId: String? = null,
    val initialEntity: String? = null,
    val openReviewQueue: Boolean = false
)

@Serializable
data object ChatRoute

@Serializable
data class ProjectDetailRoute(val projectId: String)

@Serializable
data class ItemDetailRoute(val itemId: String)
