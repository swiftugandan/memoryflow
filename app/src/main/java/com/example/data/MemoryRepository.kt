package com.example.data

import com.example.ai.LocalBridgePatch
import com.example.data.remote.ChatRepository
import com.example.data.remote.CollisionRepository
import com.example.data.remote.MemoryItemRepository
import com.example.data.remote.ProjectRepository
import com.example.data.remote.TaxonomyRepository
import com.example.data.remote.UserAccountRepository
import com.example.domain.FirestoreItemSnapshot
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.Flow

/**
 * Facade over focused domain repositories (`items`, `projects`, `chat`, `taxonomy`,
 * `collisions`, `account`). Preserves stable entrypoints across ViewModels, workers,
 * and coordinators while keeping Firestore logic cohesive per domain.
 */
class MemoryRepository(
    db: FirebaseFirestore,
    val items: MemoryItemRepository = MemoryItemRepository(db),
    val projects: ProjectRepository = ProjectRepository(db),
    val chat: ChatRepository = ChatRepository(db),
    val taxonomy: TaxonomyRepository = TaxonomyRepository(db),
    val collisions: CollisionRepository = CollisionRepository(db),
    val account: UserAccountRepository = UserAccountRepository(db)
) {

    // --- Account & Profile ---

    suspend fun syncUserProfile(user: FirebaseUser): Result<Unit> =
        account.syncUserProfile(user)

    suspend fun deleteAllUserData(userId: String): Result<Unit> =
        account.deleteAllUserData(userId)

    // --- Captured Memory Items ---

    suspend fun fetchItemById(itemId: String): MemoryItem? =
        items.fetchItemById(itemId)

    suspend fun fetchPendingKeepItems(limit: Long = 100L): List<MemoryItem> =
        items.fetchPendingKeepItems(limit)

    suspend fun fetchRecentItemsOnce(limit: Long = 60L): List<MemoryItem> =
        items.fetchRecentItemsOnce(limit)

    suspend fun fetchAllItemsPaginated(
        userId: String,
        pageSize: Long = 400L,
        maxPages: Int = 25
    ): Result<List<MemoryItem>> = items.fetchAllItemsPaginated(userId, pageSize, maxPages)

    fun observeItemsWithDeltas(userId: String): Flow<UiState<FirestoreItemSnapshot>> =
        items.observeItemsWithDeltas(userId)

    suspend fun createItem(
        type: CaptureType,
        title: String,
        rawUrl: String? = null,
        sourceDomain: String? = null,
        rawText: String? = null,
        imageUrl: String? = null,
        imageBase64Thumbnail: String? = null,
        userWhisper: String? = null,
        initialSummary: String = "",
        concepts: List<String> = emptyList(),
        status: EnrichmentStatus = EnrichmentStatus.PENDING
    ): Result<String> = items.createItem(
        type = type,
        title = title,
        rawUrl = rawUrl,
        sourceDomain = sourceDomain,
        rawText = rawText,
        imageUrl = imageUrl,
        imageBase64Thumbnail = imageBase64Thumbnail,
        userWhisper = userWhisper,
        initialSummary = initialSummary,
        concepts = concepts,
        status = status
    )

    suspend fun batchImportKeepNotes(
        notes: List<ImportedKeepNote>,
        pendingIds: Set<String>,
        thumbnailsByNoteId: Map<String, String> = emptyMap()
    ): Result<Int> = items.batchImportKeepNotes(notes, pendingIds, thumbnailsByNoteId)

    suspend fun fetchItemMediaThumbnail(itemId: String): String? =
        items.fetchItemMediaThumbnail(itemId)

    suspend fun updateItemEnrichment(
        itemId: String,
        title: String,
        aiSummary: String,
        aestheticOrTone: String?,
        concepts: List<String>,
        entities: List<String>,
        nuggets: List<String>,
        relatedItemIds: List<String>,
        relatedBridges: List<String>,
        rawText: String? = null,
        sourceDomain: String? = null,
        imageUrl: String? = null,
        status: EnrichmentStatus = EnrichmentStatus.ENRICHED
    ): Result<Unit> = items.updateItemEnrichment(
        itemId = itemId,
        title = title,
        aiSummary = aiSummary,
        aestheticOrTone = aestheticOrTone,
        concepts = concepts,
        entities = entities,
        nuggets = nuggets,
        relatedItemIds = relatedItemIds,
        relatedBridges = relatedBridges,
        rawText = rawText,
        sourceDomain = sourceDomain,
        imageUrl = imageUrl,
        status = status
    )

    suspend fun batchUpdateLocalBridges(patches: List<LocalBridgePatch>): Result<Int> =
        items.batchUpdateLocalBridges(patches)

    suspend fun updateItemWhisper(itemId: String, whisper: String): Result<Unit> =
        items.updateItemWhisper(itemId, whisper)

    suspend fun updateItemDetails(
        itemId: String,
        title: String,
        rawText: String?,
        rawUrl: String?,
        sourceDomain: String?,
        userWhisper: String?,
        concepts: List<String>
    ): Result<Unit> = items.updateItemDetails(
        itemId = itemId,
        title = title,
        rawText = rawText,
        rawUrl = rawUrl,
        sourceDomain = sourceDomain,
        userWhisper = userWhisper,
        concepts = concepts
    )

    suspend fun setItemBookmarked(itemId: String, bookmarked: Boolean): Result<Unit> =
        items.setItemBookmarked(itemId, bookmarked)

    suspend fun bulkSetBookmark(itemIds: List<String>, bookmarked: Boolean): Result<Unit> =
        items.bulkSetBookmark(itemIds, bookmarked)

    suspend fun deleteItem(itemId: String): Result<Unit> =
        items.deleteItem(itemId)

    suspend fun updateItemClassification(
        itemId: String,
        categoryId: String?,
        categoryName: String?,
        intent: MemoryIntent?,
        confidence: Double?,
        state: ClassificationState,
        locked: Boolean,
        suggestedProjectId: String?,
        suggestedProjectReason: String?
    ): Result<Unit> = items.updateItemClassification(
        itemId = itemId,
        categoryId = categoryId,
        categoryName = categoryName,
        intent = intent,
        confidence = confidence,
        state = state,
        locked = locked,
        suggestedProjectId = suggestedProjectId,
        suggestedProjectReason = suggestedProjectReason
    )

    suspend fun batchUpdateItemClassifications(patches: List<ItemClassificationPatch>): Result<Int> =
        items.batchUpdateItemClassifications(patches)

    suspend fun bulkAssignCategory(
        itemIds: List<String>,
        categoryId: String,
        categoryName: String
    ): Result<Unit> = items.bulkAssignCategory(itemIds, categoryId, categoryName)

    // --- Project Lenses ---

    fun observeProjects(userId: String): Flow<UiState<List<ProjectLens>>> =
        projects.observeProjects(userId)

    suspend fun fetchActiveProjectsOnce(userId: String): List<ProjectLens> =
        projects.fetchActiveProjectsOnce(userId)

    suspend fun createProject(
        title: String,
        subtitle: String,
        brainDump: String,
        status: ProjectStatus,
        coverStyle: CoverStyle
    ): Result<String> = projects.createProject(title, subtitle, brainDump, status, coverStyle)

    suspend fun updateProjectDetails(
        projectId: String,
        title: String,
        subtitle: String,
        brainDump: String,
        status: ProjectStatus,
        coverStyle: CoverStyle,
        notes: List<String>
    ): Result<Unit> = projects.updateProjectDetails(
        projectId = projectId,
        title = title,
        subtitle = subtitle,
        brainDump = brainDump,
        status = status,
        coverStyle = coverStyle,
        notes = notes
    )

    suspend fun updateProjectLensSynthesis(
        projectId: String,
        aiSynthesis: String,
        matchedItemIds: List<String>,
        matchedBridges: List<String>
    ): Result<Unit> = projects.updateProjectLensSynthesis(
        projectId = projectId,
        aiSynthesis = aiSynthesis,
        matchedItemIds = matchedItemIds,
        matchedBridges = matchedBridges
    )

    suspend fun updateProjectPinnedItems(
        projectId: String,
        pinnedItemIds: List<String>
    ): Result<Unit> = projects.updateProjectPinnedItems(projectId, pinnedItemIds)

    suspend fun appendAutoMatchedItemToProject(
        project: ProjectLens,
        itemId: String,
        bridgeReason: String
    ): Result<Unit> = projects.appendAutoMatchedItemToProject(project, itemId, bridgeReason)

    suspend fun deleteProject(projectId: String): Result<Unit> =
        projects.deleteProject(projectId)

    // --- Weekly Collisions ---

    fun observeCollisions(userId: String): Flow<UiState<List<MemoryCollision>>> =
        collisions.observeCollisions(userId)

    suspend fun fetchCollisionsOnce(userId: String, limit: Long = 60L): List<MemoryCollision> =
        collisions.fetchCollisionsOnce(userId, limit)

    suspend fun createCollision(
        itemAId: String,
        itemATitle: String,
        itemBId: String,
        itemBTitle: String,
        headline: String,
        synthesis: String,
        conceptTags: List<String>
    ): Result<String> = collisions.createCollision(
        itemAId = itemAId,
        itemATitle = itemATitle,
        itemBId = itemBId,
        itemBTitle = itemBTitle,
        headline = headline,
        synthesis = synthesis,
        conceptTags = conceptTags
    )

    suspend fun dismissCollision(collisionId: String): Result<Unit> =
        collisions.dismissCollision(collisionId)

    // --- World Chat & Threads ---

    fun observeChatMessagesForThread(
        userId: String,
        threadId: String
    ): Flow<UiState<List<WorldChatMessage>>> = chat.observeChatMessagesForThread(userId, threadId)

    suspend fun backfillChatThreadSummaries(userId: String): Result<Int> =
        chat.backfillChatThreadSummaries(userId)

    suspend fun addChatMessage(
        role: String,
        text: String,
        threadId: String = DEFAULT_CHAT_THREAD_ID,
        citedItemIds: List<String> = emptyList(),
        ideaTitle: String? = null,
        ideaBody: String? = null,
        ideaTags: List<String> = emptyList(),
        initialCustomTitle: String? = null
    ): Result<String> = chat.addChatMessage(
        role = role,
        text = text,
        threadId = threadId,
        citedItemIds = citedItemIds,
        ideaTitle = ideaTitle,
        ideaBody = ideaBody,
        ideaTags = ideaTags,
        initialCustomTitle = initialCustomTitle
    )

    suspend fun deleteChatMessage(
        messageId: String,
        threadId: String? = null,
        updatedLastPreview: String? = null
    ): Result<Unit> =
        chat.deleteChatMessage(
            messageId = messageId,
            threadId = threadId,
            updatedLastPreview = updatedLastPreview
        )

    suspend fun clearChatThread(threadId: String): Result<Unit> =
        chat.clearChatThread(threadId)

    fun observeChatThreadMetas(userId: String): Flow<UiState<List<ChatThreadMeta>>> =
        chat.observeChatThreadMetas(userId)

    suspend fun upsertChatThreadMeta(
        threadId: String,
        customTitle: String?,
        pinned: Boolean
    ): Result<Unit> = chat.upsertChatThreadMeta(threadId, customTitle, pinned)

    suspend fun deleteChatThreadMeta(threadId: String): Result<Unit> =
        chat.deleteChatThreadMeta(threadId)

    // --- Smart Categories Taxonomy ---

    fun observeSmartCategories(userId: String): Flow<UiState<List<SmartCategory>>> =
        taxonomy.observeSmartCategories(userId)

    suspend fun fetchSmartCategoriesOnce(userId: String): List<SmartCategory> =
        taxonomy.fetchSmartCategoriesOnce(userId)

    suspend fun createSmartCategory(
        name: String,
        description: String,
        iconKey: ClusterIconKey,
        colorToken: ClusterColorToken,
        keywords: List<String>,
        userEdited: Boolean = false
    ): Result<String> = taxonomy.createSmartCategory(
        name = name,
        description = description,
        iconKey = iconKey,
        colorToken = colorToken,
        keywords = keywords,
        userEdited = userEdited
    )

    suspend fun updateSmartCategory(
        categoryId: String,
        name: String,
        description: String,
        iconKey: ClusterIconKey,
        colorToken: ClusterColorToken,
        keywords: List<String>,
        userEdited: Boolean
    ): Result<Unit> = taxonomy.updateSmartCategory(
        categoryId = categoryId,
        name = name,
        description = description,
        iconKey = iconKey,
        colorToken = colorToken,
        keywords = keywords,
        userEdited = userEdited
    )

    suspend fun renameSmartCategory(categoryId: String, newName: String): Result<Unit> =
        taxonomy.renameSmartCategory(categoryId, newName)

    suspend fun deleteSmartCategory(
        categoryId: String,
        preserveLockedItems: Boolean = false
    ): Result<Unit> = taxonomy.deleteSmartCategory(categoryId, preserveLockedItems)
}

data class ItemClassificationPatch(
    val itemId: String,
    val categoryId: String?,
    val categoryName: String?,
    val intent: MemoryIntent?,
    val confidence: Double?,
    val state: ClassificationState,
    val locked: Boolean,
    val suggestedProjectId: String?,
    val suggestedProjectReason: String?
)

data class PrunedProjectReferences(
    val pinnedItemIds: List<String>,
    val matchedItemIds: List<String>,
    val matchedBridges: List<String>
)

internal fun pruneDeletedItemFromProject(
    pinnedItemIds: List<String>,
    matchedItemIds: List<String>,
    matchedBridges: List<String>,
    deletedItemId: String
): PrunedProjectReferences {
    val keptPinned = pinnedItemIds.filter { it != deletedItemId }
    val keptMatchedIds = mutableListOf<String>()
    val keptBridges = mutableListOf<String>()
    matchedItemIds.forEachIndexed { idx, id ->
        if (id != deletedItemId) {
            keptMatchedIds.add(id)
            matchedBridges.getOrNull(idx)?.let { keptBridges.add(it) }
        }
    }
    return PrunedProjectReferences(
        pinnedItemIds = keptPinned,
        matchedItemIds = keptMatchedIds,
        matchedBridges = keptBridges
    )
}
