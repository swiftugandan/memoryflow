package com.example.data

import com.example.core.FirestoreErrorHandler
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.util.Date

class MemoryRepository(private val db: FirebaseFirestore) {

    private fun requireUid(): String =
        Firebase.auth.currentUser?.uid ?: throw IllegalStateException("Not authenticated")

    private fun userDoc(uid: String) = db.collection("users").document(uid)
    private fun itemsCol(uid: String) = userDoc(uid).collection("items")
    private fun projectsCol(uid: String) = userDoc(uid).collection("projects")
    private fun collisionsCol(uid: String) = userDoc(uid).collection("collisions")
    private fun chatCol(uid: String) = userDoc(uid).collection("chat_messages")
    private fun chatThreadsCol(uid: String) = userDoc(uid).collection("chat_threads")
    private fun smartCategoriesCol(uid: String) = userDoc(uid).collection("smart_categories")

    private suspend inline fun <T> safeRepoCall(
        operation: String,
        path: String,
        block: () -> T
    ): Result<T> = try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: Exception) {
        FirestoreErrorHandler.logError(operation, path, e)
        Result.failure(e)
    }

    suspend fun syncUserProfile(user: FirebaseUser): Result<Unit> =
        safeRepoCall("syncUserProfile", "users/${user.uid}") {
            val payload = mapOf(
                "displayName" to (user.displayName ?: "MemoryFlow User").take(160),
                "email" to (user.email ?: "").take(254),
                "photoUrl" to user.photoUrl?.toString()?.take(2000),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            userDoc(user.uid).set(payload, SetOptions.merge()).await()
            Unit
        }

    suspend fun fetchItemById(itemId: String): MemoryItem? =
        safeRepoCall("fetchItemById", "users/items/$itemId") {
            val uid = requireUid()
            val doc = itemsCol(uid).document(itemId).get().await()
            if (!doc.exists()) return@safeRepoCall null
            doc.toObject(MemoryItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }.getOrNull()

    suspend fun fetchPendingKeepItems(limit: Long = 100L): List<MemoryItem> =
        safeRepoCall("fetchPendingKeepItems", "users/items") {
            val uid = requireUid()
            val snap = itemsCol(uid)
                .whereEqualTo("enrichmentStatus", EnrichmentStatus.PENDING.value)
                .limit(limit)
                .get()
                .await()
            snap.documents.mapNotNull { doc ->
                doc.toObject(MemoryItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }.filter { it.captureTypeEnum() == CaptureType.KEEP }
        }.getOrDefault(emptyList())

    suspend fun fetchRecentItemsOnce(limit: Long = 60L): List<MemoryItem> =
        safeRepoCall("fetchRecentItemsOnce", "users/items") {
            val uid = requireUid()
            val snap = itemsCol(uid)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(limit)
                .get()
                .await()
            snap.documents.mapNotNull { doc ->
                doc.toObject(MemoryItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
        }.getOrDefault(emptyList())

    suspend fun fetchAllItemsPaginated(
        userId: String,
        pageSize: Long = 400L,
        maxPages: Int = 25
    ): Result<List<MemoryItem>> = safeRepoCall("fetchAllItemsPaginated", "users/$userId/items") {
        val collected = mutableListOf<MemoryItem>()
        var lastCursor: DocumentSnapshot? = null
        var pagesFetched = 0
        while (pagesFetched < maxPages) {
            var query = itemsCol(userId)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(pageSize)
            if (lastCursor != null) {
                query = query.startAfter(lastCursor)
            }
            val snap = query.get().await()
            if (snap.isEmpty) break
            snap.documents.forEach { doc ->
                doc.toObject(MemoryItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?.let { collected.add(it) }
            }
            lastCursor = snap.documents.lastOrNull()
            pagesFetched++
            if (snap.size() < pageSize) break
        }
        collected.toList()
    }

    fun observeItems(userId: String): Flow<UiState<List<MemoryItem>>> = callbackFlow {
        trySend(UiState.Loading)
        val reg = itemsCol(userId)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(500)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    FirestoreErrorHandler.logError("observeItems", "users/$userId/items", err)
                    trySend(UiState.Error(FirestoreErrorHandler.userMessage(err)))
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    doc.toObject(MemoryItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }.orEmpty()
                trySend(UiState.Success(list))
            }
        awaitClose { reg.remove() }
    }

    fun observeProjects(userId: String): Flow<UiState<List<ProjectLens>>> = callbackFlow {
        trySend(UiState.Loading)
        val reg = projectsCol(userId)
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .limit(80)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    FirestoreErrorHandler.logError("observeProjects", "users/$userId/projects", err)
                    trySend(UiState.Error(FirestoreErrorHandler.userMessage(err)))
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    doc.toObject(ProjectLens::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }.orEmpty()
                trySend(UiState.Success(list))
            }
        awaitClose { reg.remove() }
    }

    fun observeCollisions(userId: String): Flow<UiState<List<MemoryCollision>>> = callbackFlow {
        trySend(UiState.Loading)
        val reg = collisionsCol(userId)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(40)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    FirestoreErrorHandler.logError("observeCollisions", "users/$userId/collisions", err)
                    trySend(UiState.Error(FirestoreErrorHandler.userMessage(err)))
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    doc.toObject(MemoryCollision::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }.orEmpty()
                trySend(UiState.Success(list))
            }
        awaitClose { reg.remove() }
    }

    fun observeChatMessages(userId: String): Flow<UiState<List<WorldChatMessage>>> = callbackFlow {
        trySend(UiState.Loading)
        val reg = chatCol(userId)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(500)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    FirestoreErrorHandler.logError("observeChat", "users/$userId/chat_messages", err)
                    trySend(UiState.Error(FirestoreErrorHandler.userMessage(err)))
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    doc.toObject(WorldChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }.orEmpty().asReversed()
                trySend(UiState.Success(list))
            }
        awaitClose { reg.remove() }
    }

    fun observeChatMessagesForThread(
        userId: String,
        threadId: String
    ): Flow<UiState<List<WorldChatMessage>>> = callbackFlow {
        trySend(UiState.Loading)
        val normalized = threadId.trim().ifBlank { DEFAULT_CHAT_THREAD_ID }
        val reg = chatCol(userId)
            .whereEqualTo("threadId", normalized)
            .limit(250)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    FirestoreErrorHandler.logError("observeChatThread", "users/$userId/chat_messages/$normalized", err)
                    trySend(UiState.Error(FirestoreErrorHandler.userMessage(err)))
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    doc.toObject(WorldChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }.orEmpty().sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                trySend(UiState.Success(list))
            }
        awaitClose { reg.remove() }
    }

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
    ): Result<String> = safeRepoCall("createItem", "users/items") {
        val uid = requireUid()
        val ref = itemsCol(uid).document()
        val data = mapOf(
            "userId" to uid,
            "type" to type.value,
            "title" to title.trim().ifBlank { "Untitled Capture" }.take(200),
            "rawUrl" to rawUrl?.take(2000),
            "sourceDomain" to sourceDomain?.take(120),
            "rawText" to rawText?.take(12_000),
            "imageUrl" to imageUrl?.take(2000),
            "imageBase64Thumbnail" to imageBase64Thumbnail?.take(300_000),
            "userWhisper" to userWhisper?.trim()?.takeIf { it.isNotEmpty() }?.take(500),
            "aiSummary" to initialSummary.take(1500),
            "concepts" to concepts.take(12),
            "entities" to emptyList<String>(),
            "nuggets" to emptyList<String>(),
            "relatedItemIds" to emptyList<String>(),
            "relatedBridges" to emptyList<String>(),
            "enrichmentStatus" to status.value,
            "bookmarked" to false,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null }
        ref.set(data).await()
        ref.id
    }

    suspend fun batchImportKeepNotes(
        notes: List<ImportedKeepNote>,
        pendingIds: Set<String>,
        thumbnailsByNoteId: Map<String, String> = emptyMap()
    ): Result<Int> = safeRepoCall("batchImportKeepNotes", "users/items") {
        val uid = requireUid()
        if (notes.isEmpty()) return@safeRepoCall 0
        var written = 0
        notes.chunked(400).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { note ->
                val ref = itemsCol(uid).document(note.stableId)
                val createdValue: Any = note.createdEpochMillis?.let { Timestamp(Date(it)) }
                    ?: FieldValue.serverTimestamp()
                val status = if (note.stableId in pendingIds) {
                    EnrichmentStatus.PENDING.value
                } else {
                    EnrichmentStatus.ENRICHED.value
                }
                val data = mapOf(
                    "userId" to uid,
                    "type" to CaptureType.KEEP.value,
                    "title" to note.title.trim().ifBlank { "Keep Note" }.take(200),
                    "rawUrl" to note.url?.take(2000),
                    "sourceDomain" to "Google Keep",
                    "rawText" to note.body.take(12_000),
                    "imageBase64Thumbnail" to thumbnailsByNoteId[note.stableId]?.take(290_000),
                    "aiSummary" to note.body.take(240),
                    "concepts" to note.labels.take(12),
                    "entities" to emptyList<String>(),
                    "nuggets" to emptyList<String>(),
                    "relatedItemIds" to emptyList<String>(),
                    "relatedBridges" to emptyList<String>(),
                    "enrichmentStatus" to status,
                    "bookmarked" to false,
                    "createdAt" to createdValue,
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                batch.set(ref, data)
                written++
            }
            batch.commit().await()
        }
        written
    }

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
    ): Result<Unit> = safeRepoCall("updateItemEnrichment", "items/$itemId") {
        val uid = requireUid()
        val updates = mutableMapOf<String, Any>(
            "title" to title.trim().ifBlank { "Captured Memory" }.take(200),
            "aiSummary" to aiSummary.trim().take(2000),
            "concepts" to concepts.distinct().take(10),
            "entities" to entities.distinct().take(10),
            "nuggets" to nuggets.take(6),
            "relatedItemIds" to relatedItemIds.take(5),
            "relatedBridges" to relatedBridges.take(5),
            "enrichmentStatus" to status.value,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        aestheticOrTone?.trim()?.takeIf { it.isNotEmpty() }?.let { updates["aestheticOrTone"] = it.take(160) }
        rawText?.takeIf { it.isNotBlank() }?.let { updates["rawText"] = it.take(12_000) }
        sourceDomain?.takeIf { it.isNotBlank() }?.let { updates["sourceDomain"] = it.take(120) }
        imageUrl?.takeIf { it.isNotBlank() }?.let { updates["imageUrl"] = it.take(2000) }
        itemsCol(uid).document(itemId).update(updates).await()
        Unit
    }

    /**
     * Batch-writes locally discovered vector bridges onto previously unlinked memories (e.g. Keep imports).
     * Strictly obeys `firestore.rules` (`relatedItemIds.size() <= 6`, `relatedBridges.size() <= 6`).
     */
    suspend fun batchUpdateLocalBridges(
        patches: List<com.example.ai.LocalBridgePatch>
    ): Result<Int> = safeRepoCall("batchUpdateLocalBridges", "users/items") {
        val uid = requireUid()
        val valid = patches.filter { it.itemId.isNotBlank() && it.relatedItemIds.isNotEmpty() }
        if (valid.isEmpty()) return@safeRepoCall 0
        var updated = 0
        valid.chunked(400).forEach { chunk ->
            val batch = db.batch()
            val prepared = chunk.map { patch ->
                val safeIds = patch.relatedItemIds.distinct().take(6)
                val safeBridges = patch.relatedBridges.take(safeIds.size).map { it.take(140) }
                val payload = mapOf(
                    "relatedItemIds" to safeIds,
                    "relatedBridges" to safeBridges,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                patch.itemId to payload
            }
            prepared.forEach { (itemId, payload) ->
                batch.update(itemsCol(uid).document(itemId), payload)
            }
            try {
                batch.commit().await()
                updated += prepared.size
            } catch (err: com.google.firebase.firestore.FirebaseFirestoreException) {
                if (err.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND) {
                    // A memory in this batch was concurrently deleted; apply remaining valid patches individually
                    prepared.forEach { (itemId, payload) ->
                        val ok = runCatching {
                            itemsCol(uid).document(itemId).update(payload).await()
                        }.isSuccess
                        if (ok) updated++
                    }
                } else {
                    throw err
                }
            }
        }
        updated
    }

    suspend fun updateItemWhisper(itemId: String, whisper: String): Result<Unit> =
        safeRepoCall("updateItemWhisper", "items/$itemId") {
            val uid = requireUid()
            val cleaned = whisper.trim().take(500)
            itemsCol(uid).document(itemId).update(
                mapOf(
                    "userWhisper" to cleaned,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Unit
        }

    suspend fun updateItemDetails(
        itemId: String,
        title: String,
        rawText: String?,
        rawUrl: String?,
        sourceDomain: String?,
        userWhisper: String?,
        concepts: List<String>
    ): Result<Unit> = safeRepoCall("updateItemDetails", "items/$itemId") {
        val uid = requireUid()
        val cleanedTitle = title.trim().ifBlank { "Captured Memory" }.take(200)
        val cleanedConcepts = concepts
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(12)
        val updates = mutableMapOf<String, Any>(
            "title" to cleanedTitle,
            "concepts" to cleanedConcepts,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        val cleanedText = rawText?.trim()?.take(12_000)
        updates["rawText"] = if (!cleanedText.isNullOrEmpty()) cleanedText else FieldValue.delete()

        val cleanedUrl = rawUrl?.trim()?.take(2000)
        updates["rawUrl"] = if (!cleanedUrl.isNullOrEmpty()) cleanedUrl else FieldValue.delete()

        val cleanedDomain = sourceDomain?.trim()?.take(120)
        if (!cleanedDomain.isNullOrEmpty()) {
            updates["sourceDomain"] = cleanedDomain
        }

        val cleanedWhisper = userWhisper?.trim()?.take(500)
        updates["userWhisper"] = if (!cleanedWhisper.isNullOrEmpty()) cleanedWhisper else FieldValue.delete()

        itemsCol(uid).document(itemId).update(updates).await()
        Unit
    }

    suspend fun setItemBookmarked(itemId: String, bookmarked: Boolean): Result<Unit> =
        safeRepoCall("setItemBookmarked", "items/$itemId") {
            val uid = requireUid()
            itemsCol(uid).document(itemId).update(
                mapOf(
                    "bookmarked" to bookmarked,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Unit
        }

    suspend fun deleteItem(itemId: String): Result<Unit> =
        safeRepoCall("deleteItem", "items/$itemId") {
            val uid = requireUid()
            itemsCol(uid).document(itemId).delete().await()
            // Best-effort cascade cleanup so projects and Discover collisions never show dead item links
            runCatching { cleanupDeletedItemReferences(uid, itemId) }
            Unit
        }

    private suspend fun cleanupDeletedItemReferences(uid: String, deletedItemId: String) {
        val affectedProjects = linkedMapOf<String, ProjectLens>()
        runCatching {
            projectsCol(uid).whereArrayContains("pinnedItemIds", deletedItemId).get().await()
                .documents.forEach { doc ->
                    doc.toObject(ProjectLens::class.java)?.let { affectedProjects[doc.id] = it }
                }
        }
        runCatching {
            projectsCol(uid).whereArrayContains("matchedItemIds", deletedItemId).get().await()
                .documents.forEach { doc ->
                    doc.toObject(ProjectLens::class.java)?.let { affectedProjects[doc.id] = it }
                }
        }

        val affectedCollisionRefs = linkedMapOf<String, com.google.firebase.firestore.DocumentReference>()
        runCatching {
            collisionsCol(uid).whereEqualTo("itemAId", deletedItemId).get().await()
                .documents.forEach { doc ->
                    if (doc.getBoolean("dismissed") != true) {
                        affectedCollisionRefs[doc.id] = doc.reference
                    }
                }
        }
        runCatching {
            collisionsCol(uid).whereEqualTo("itemBId", deletedItemId).get().await()
                .documents.forEach { doc ->
                    if (doc.getBoolean("dismissed") != true) {
                        affectedCollisionRefs[doc.id] = doc.reference
                    }
                }
        }

        if (affectedProjects.isEmpty() && affectedCollisionRefs.isEmpty()) return

        val batch = db.batch()
        affectedProjects.forEach { (projectId, project) ->
            val pruned = pruneDeletedItemFromProject(
                pinnedItemIds = project.pinnedItemIds,
                matchedItemIds = project.matchedItemIds,
                matchedBridges = project.matchedBridges,
                deletedItemId = deletedItemId
            )
            batch.update(
                projectsCol(uid).document(projectId),
                mapOf(
                    "pinnedItemIds" to pruned.pinnedItemIds,
                    "matchedItemIds" to pruned.matchedItemIds,
                    "matchedBridges" to pruned.matchedBridges,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
        }
        affectedCollisionRefs.values.forEach { colRef ->
            batch.update(colRef, "dismissed", true)
        }
        batch.commit().await()
    }

    suspend fun createProject(
        title: String,
        subtitle: String,
        brainDump: String,
        status: ProjectStatus,
        coverStyle: CoverStyle
    ): Result<String> = safeRepoCall("createProject", "projects") {
        val uid = requireUid()
        val ref = projectsCol(uid).document()
        val data = mapOf(
            "userId" to uid,
            "title" to title.trim().ifBlank { "Untitled Project" }.take(140),
            "subtitle" to subtitle.trim().take(240),
            "brainDump" to brainDump.trim().take(8000),
            "notes" to emptyList<String>(),
            "status" to status.value,
            "coverStyle" to coverStyle.value,
            "aiSynthesis" to "",
            "matchedItemIds" to emptyList<String>(),
            "matchedBridges" to emptyList<String>(),
            "pinnedItemIds" to emptyList<String>(),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        ref.set(data).await()
        ref.id
    }

    suspend fun updateProjectDetails(
        projectId: String,
        title: String,
        subtitle: String,
        brainDump: String,
        status: ProjectStatus,
        coverStyle: CoverStyle,
        notes: List<String>
    ): Result<Unit> = safeRepoCall("updateProjectDetails", "projects/$projectId") {
        val uid = requireUid()
        projectsCol(uid).document(projectId).update(
            mapOf(
                "title" to title.trim().ifBlank { "Untitled Project" }.take(140),
                "subtitle" to subtitle.trim().take(240),
                "brainDump" to brainDump.trim().take(8000),
                "status" to status.value,
                "coverStyle" to coverStyle.value,
                "notes" to notes.take(50),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        Unit
    }

    suspend fun updateProjectLensSynthesis(
        projectId: String,
        aiSynthesis: String,
        matchedItemIds: List<String>,
        matchedBridges: List<String>
    ): Result<Unit> = safeRepoCall("updateProjectLensSynthesis", "projects/$projectId") {
        val uid = requireUid()
        projectsCol(uid).document(projectId).update(
            mapOf(
                "aiSynthesis" to aiSynthesis.trim().take(1500),
                "matchedItemIds" to matchedItemIds.take(8),
                "matchedBridges" to matchedBridges.take(8),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        Unit
    }

    suspend fun updateProjectPinnedItems(
        projectId: String,
        pinnedItemIds: List<String>
    ): Result<Unit> = safeRepoCall("updateProjectPinnedItems", "projects/$projectId") {
        val uid = requireUid()
        projectsCol(uid).document(projectId).update(
            mapOf(
                "pinnedItemIds" to pinnedItemIds.distinct().take(40),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        Unit
    }

    suspend fun deleteProject(projectId: String): Result<Unit> =
        safeRepoCall("deleteProject", "projects/$projectId") {
            val uid = requireUid()
            projectsCol(uid).document(projectId).delete().await()
            val orphanedSuggestions = itemsCol(uid)
                .whereEqualTo("suggestedProjectId", projectId)
                .get()
                .await()
                .documents
            orphanedSuggestions.chunked(350).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { doc ->
                    val item = doc.toObject(MemoryItem::class.java)
                    val updates = mutableMapOf<String, Any>(
                        "suggestedProjectId" to FieldValue.delete(),
                        "suggestedProjectReason" to FieldValue.delete(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (item != null &&
                        item.classificationStateEnum() == ClassificationState.NEEDS_REVIEW &&
                        !item.categoryId.isNullOrBlank() &&
                        (item.classificationConfidence ?: 0.0) >= 0.78
                    ) {
                        updates["classificationState"] = ClassificationState.AUTO_APPLIED.value
                    }
                    batch.update(doc.reference, updates)
                }
                batch.commit().await()
            }
            Unit
        }

    suspend fun fetchCollisionsOnce(userId: String, limit: Long = 60L): List<MemoryCollision> =
        safeRepoCall("fetchCollisionsOnce", "users/$userId/collisions") {
            collisionsCol(userId)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(limit)
                .get()
                .await()
                .documents
                .mapNotNull { doc ->
                    doc.toObject(MemoryCollision::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
        }.getOrDefault(emptyList())

    suspend fun createCollision(
        itemAId: String,
        itemATitle: String,
        itemBId: String,
        itemBTitle: String,
        headline: String,
        synthesis: String,
        conceptTags: List<String>
    ): Result<String> = safeRepoCall("createCollision", "collisions") {
        val uid = requireUid()
        val ref = collisionsCol(uid).document()
        val data = mapOf(
            "userId" to uid,
            "itemAId" to itemAId,
            "itemATitle" to itemATitle.take(160),
            "itemBId" to itemBId,
            "itemBTitle" to itemBTitle.take(160),
            "headline" to headline.trim().ifBlank { "Surprising Connection" }.take(200),
            "synthesis" to synthesis.trim().ifBlank { "Explore this crossover in your archive." }.take(1500),
            "conceptTags" to conceptTags.distinct().take(8),
            "dismissed" to false,
            "createdAt" to FieldValue.serverTimestamp()
        )
        ref.set(data).await()
        ref.id
    }

    suspend fun dismissCollision(collisionId: String): Result<Unit> =
        safeRepoCall("dismissCollision", "collisions/$collisionId") {
            val uid = requireUid()
            collisionsCol(uid).document(collisionId).update("dismissed", true).await()
            Unit
        }

    suspend fun addChatMessage(
        role: String,
        text: String,
        threadId: String = DEFAULT_CHAT_THREAD_ID,
        citedItemIds: List<String> = emptyList(),
        ideaTitle: String? = null,
        ideaBody: String? = null,
        ideaTags: List<String> = emptyList()
    ): Result<String> = safeRepoCall("addChatMessage", "chat_messages") {
        val uid = requireUid()
        val ref = chatCol(uid).document()
        val normalizedThread = threadId.trim().ifBlank { DEFAULT_CHAT_THREAD_ID }.take(64)
        val data = mapOf(
            "userId" to uid,
            "threadId" to normalizedThread,
            "role" to role,
            "text" to text.trim().ifBlank { "..." }.take(6000),
            "citedItemIds" to citedItemIds.distinct().take(8),
            "ideaTitle" to ideaTitle?.trim()?.takeIf { it.isNotEmpty() }?.take(160),
            "ideaBody" to ideaBody?.trim()?.takeIf { it.isNotEmpty() }?.take(2000),
            "ideaTags" to ideaTags.distinct().take(8),
            "createdAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null }
        ref.set(data).await()
        ref.id
    }

    suspend fun deleteChatMessage(messageId: String): Result<Unit> =
        safeRepoCall("deleteChatMessage", "chat_messages/$messageId") {
            val uid = requireUid()
            chatCol(uid).document(messageId).delete().await()
            Unit
        }

    suspend fun clearChatThread(threadId: String): Result<Unit> =
        safeRepoCall("clearChatThread", "chat_messages/$threadId") {
            val uid = requireUid()
            val normalized = threadId.trim().ifBlank { DEFAULT_CHAT_THREAD_ID }
            val matching = if (normalized == DEFAULT_CHAT_THREAD_ID) {
                // Default thread may contain legacy messages created before threadId was populated
                chatCol(uid).get().await().documents.filter { doc ->
                    doc.getString("threadId").orEmpty().ifBlank { DEFAULT_CHAT_THREAD_ID } == DEFAULT_CHAT_THREAD_ID
                }
            } else {
                chatCol(uid).whereEqualTo("threadId", normalized).get().await().documents
            }
            if (matching.isNotEmpty()) {
                matching.chunked(400).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
            }
            Unit
        }

    suspend fun clearChatMessages(): Result<Unit> =
        safeRepoCall("clearChatMessages", "chat_messages") {
            val uid = requireUid()
            val snapshot = chatCol(uid).get().await()
            if (!snapshot.isEmpty) {
                snapshot.documents.chunked(400).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
            }
            Unit
        }

    fun observeChatThreadMetas(userId: String): Flow<UiState<List<ChatThreadMeta>>> = callbackFlow {
        val registration = chatThreadsCol(userId)
            .limit(200)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    FirestoreErrorHandler.logError("observeChatThreadMetas", "users/$userId/chat_threads", error)
                    trySend(UiState.Success(emptyList()))
                    return@addSnapshotListener
                }
                val metas = snapshot?.documents?.mapNotNull { doc ->
                    doc.toObject(ChatThreadMeta::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }.orEmpty()
                trySend(UiState.Success(metas))
            }
        awaitClose { registration.remove() }
    }

    suspend fun upsertChatThreadMeta(
        threadId: String,
        customTitle: String?,
        pinned: Boolean
    ): Result<Unit> = safeRepoCall("upsertChatThreadMeta", "chat_threads/$threadId") {
        val uid = requireUid()
        val normalized = threadId.trim().ifBlank { DEFAULT_CHAT_THREAD_ID }.take(64)
        val cleanedTitle = customTitle?.trim()?.take(120)?.takeIf { it.isNotEmpty() }
        val payload = mutableMapOf<String, Any>(
            "userId" to uid,
            "threadId" to normalized,
            "pinned" to pinned,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (cleanedTitle != null) {
            payload["customTitle"] = cleanedTitle
        }
        chatThreadsCol(uid).document(normalized).set(payload).await()
        Unit
    }

    suspend fun deleteChatThreadMeta(threadId: String): Result<Unit> =
        safeRepoCall("deleteChatThreadMeta", "chat_threads/$threadId") {
            val uid = requireUid()
            val normalized = threadId.trim().ifBlank { DEFAULT_CHAT_THREAD_ID }.take(64)
            chatThreadsCol(uid).document(normalized).delete().await()
            Unit
        }

    suspend fun bulkSetBookmark(itemIds: List<String>, bookmarked: Boolean): Result<Unit> =
        safeRepoCall("bulkSetBookmark", "users/items") {
            val uid = requireUid()
            val unique = itemIds.distinct()
            unique.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { id ->
                    batch.update(
                        itemsCol(uid).document(id),
                        mapOf(
                            "bookmarked" to bookmarked,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.commit().await()
            }
            Unit
        }

    fun observeSmartCategories(userId: String): Flow<UiState<List<SmartCategory>>> = callbackFlow {
        val reg = smartCategoriesCol(userId)
            .orderBy("name", Query.Direction.ASCENDING)
            .limit(40)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    FirestoreErrorHandler.logError("observeSmartCategories", "users/$userId/smart_categories", err)
                    trySend(UiState.Success(emptyList()))
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    doc.toObject(SmartCategory::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }.orEmpty()
                trySend(UiState.Success(list))
            }
        awaitClose { reg.remove() }
    }

    suspend fun fetchSmartCategoriesOnce(userId: String): List<SmartCategory> =
        safeRepoCall("fetchSmartCategoriesOnce", "users/$userId/smart_categories") {
            smartCategoriesCol(userId)
                .orderBy("name", Query.Direction.ASCENDING)
                .limit(40)
                .get()
                .await()
                .documents
                .mapNotNull { doc ->
                    doc.toObject(SmartCategory::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
        }.getOrDefault(emptyList())

    suspend fun fetchActiveProjectsOnce(userId: String): List<ProjectLens> =
        safeRepoCall("fetchActiveProjectsOnce", "users/$userId/projects") {
            projectsCol(userId)
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(40)
                .get()
                .await()
                .documents
                .mapNotNull { doc ->
                    doc.toObject(ProjectLens::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .filter { it.statusEnum() != ProjectStatus.COMPLETED }
        }.getOrDefault(emptyList())

    suspend fun createSmartCategory(
        name: String,
        description: String,
        iconKey: ClusterIconKey,
        colorToken: ClusterColorToken,
        keywords: List<String>,
        userEdited: Boolean = false
    ): Result<String> = safeRepoCall("createSmartCategory", "smart_categories") {
        val uid = requireUid()
        val ref = smartCategoriesCol(uid).document()
        val data = mapOf(
            "userId" to uid,
            "name" to name.trim().ifBlank { "New Cluster" }.take(60),
            "description" to description.trim().take(240),
            "iconKey" to iconKey.value,
            "colorToken" to colorToken.value,
            "keywords" to keywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(10),
            "userEdited" to userEdited,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        ref.set(data).await()
        ref.id
    }

    suspend fun updateSmartCategory(
        categoryId: String,
        name: String,
        description: String,
        iconKey: ClusterIconKey,
        colorToken: ClusterColorToken,
        keywords: List<String>,
        userEdited: Boolean
    ): Result<Unit> = safeRepoCall("updateSmartCategory", "smart_categories/$categoryId") {
        val uid = requireUid()
        smartCategoriesCol(uid).document(categoryId).update(
            mapOf(
                "name" to name.trim().ifBlank { "Cluster" }.take(60),
                "description" to description.trim().take(240),
                "iconKey" to iconKey.value,
                "colorToken" to colorToken.value,
                "keywords" to keywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(10),
                "userEdited" to userEdited,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        Unit
    }

    suspend fun renameSmartCategory(categoryId: String, newName: String): Result<Unit> =
        safeRepoCall("renameSmartCategory", "smart_categories/$categoryId") {
            val uid = requireUid()
            val cleaned = newName.trim().ifBlank { return@safeRepoCall Unit }.take(60)
            smartCategoriesCol(uid).document(categoryId).update(
                mapOf(
                    "name" to cleaned,
                    "userEdited" to true,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            val affected = itemsCol(uid).whereEqualTo("categoryId", categoryId).get().await().documents
            affected.chunked(350).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { doc ->
                    batch.update(
                        doc.reference,
                        mapOf(
                            "categoryName" to cleaned,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.commit().await()
            }
            Unit
        }

    suspend fun deleteSmartCategory(
        categoryId: String,
        preserveLockedItems: Boolean = false
    ): Result<Unit> =
        safeRepoCall("deleteSmartCategory", "smart_categories/$categoryId") {
            val uid = requireUid()
            val affected = itemsCol(uid).whereEqualTo("categoryId", categoryId).get().await().documents
            if (preserveLockedItems && affected.any { it.getBoolean("classificationLocked") == true }) {
                // Keep category document alive if user explicitly locked items into it
                return@safeRepoCall Unit
            }
            smartCategoriesCol(uid).document(categoryId).delete().await()
            affected.chunked(350).forEach { chunk ->
                val batch = db.batch()
                var hasWrites = false
                chunk.forEach { doc ->
                    if (preserveLockedItems && doc.getBoolean("classificationLocked") == true) {
                        return@forEach
                    }
                    batch.update(
                        doc.reference,
                        mapOf(
                            "categoryId" to FieldValue.delete(),
                            "categoryName" to FieldValue.delete(),
                            "classificationState" to ClassificationState.UNCLASSIFIED.value,
                            "classificationLocked" to false,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    hasWrites = true
                }
                if (hasWrites) batch.commit().await()
            }
            Unit
        }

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
    ): Result<Unit> = safeRepoCall("updateItemClassification", "items/$itemId") {
        val uid = requireUid()
        val updates = buildClassificationUpdateMap(
            categoryId = categoryId,
            categoryName = categoryName,
            intent = intent,
            confidence = confidence,
            state = state,
            locked = locked,
            suggestedProjectId = suggestedProjectId,
            suggestedProjectReason = suggestedProjectReason
        )
        itemsCol(uid).document(itemId).update(updates).await()
        Unit
    }

    suspend fun batchUpdateItemClassifications(patches: List<ItemClassificationPatch>): Result<Int> =
        safeRepoCall("batchUpdateItemClassifications", "users/items") {
            val uid = requireUid()
            if (patches.isEmpty()) return@safeRepoCall 0
            var count = 0
            patches.chunked(350).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { patch ->
                    val updates = buildClassificationUpdateMap(
                        categoryId = patch.categoryId,
                        categoryName = patch.categoryName,
                        intent = patch.intent,
                        confidence = patch.confidence,
                        state = patch.state,
                        locked = patch.locked,
                        suggestedProjectId = patch.suggestedProjectId,
                        suggestedProjectReason = patch.suggestedProjectReason
                    )
                    batch.update(itemsCol(uid).document(patch.itemId), updates)
                    count++
                }
                batch.commit().await()
            }
            count
        }

    suspend fun bulkAssignCategory(
        itemIds: List<String>,
        categoryId: String,
        categoryName: String
    ): Result<Unit> = safeRepoCall("bulkAssignCategory", "users/items") {
        val uid = requireUid()
        val unique = itemIds.distinct()
        unique.chunked(350).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { id ->
                batch.update(
                    itemsCol(uid).document(id),
                    mapOf(
                        "categoryId" to categoryId.take(128),
                        "categoryName" to categoryName.trim().take(80),
                        "classificationState" to ClassificationState.USER_CONFIRMED.value,
                        "classificationLocked" to true,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
        }
        Unit
    }

    suspend fun appendAutoMatchedItemToProject(
        project: ProjectLens,
        itemId: String,
        bridgeReason: String
    ): Result<Unit> = safeRepoCall("appendAutoMatchedItemToProject", "projects/${project.id}") {
        val uid = requireUid()
        if (itemId in project.matchedItemIds || itemId in project.pinnedItemIds) return@safeRepoCall Unit
        val nextIds = (listOf(itemId) + project.matchedItemIds).distinct().take(10)
        val cleanedReason = bridgeReason.trim().ifBlank { "Auto-routed by MemoryFlow classification." }.take(280)
        val nextBridges = (listOf(cleanedReason) + project.matchedBridges).take(nextIds.size)
        projectsCol(uid).document(project.id).update(
            mapOf(
                "matchedItemIds" to nextIds,
                "matchedBridges" to nextBridges,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        Unit
    }

    private fun buildClassificationUpdateMap(
        categoryId: String?,
        categoryName: String?,
        intent: MemoryIntent?,
        confidence: Double?,
        state: ClassificationState,
        locked: Boolean,
        suggestedProjectId: String?,
        suggestedProjectReason: String?
    ): Map<String, Any> {
        val updates = mutableMapOf<String, Any>(
            "classificationState" to state.value,
            "classificationLocked" to locked,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        updates["categoryId"] = categoryId?.trim()?.takeIf { it.isNotEmpty() }?.take(128) ?: FieldValue.delete()
        updates["categoryName"] = categoryName?.trim()?.takeIf { it.isNotEmpty() }?.take(80) ?: FieldValue.delete()
        updates["intent"] = intent?.value ?: FieldValue.delete()
        updates["classificationConfidence"] = confidence?.coerceIn(0.0, 1.0) ?: FieldValue.delete()
        updates["suggestedProjectId"] = suggestedProjectId?.trim()?.takeIf { it.isNotEmpty() }?.take(128) ?: FieldValue.delete()
        updates["suggestedProjectReason"] = suggestedProjectReason?.trim()?.takeIf { it.isNotEmpty() }?.take(400) ?: FieldValue.delete()
        return updates
    }

    suspend fun deleteAllUserData(userId: String): Result<Unit> =
        safeRepoCall("deleteAllUserData", "users/$userId") {
            val uid = requireUid()
            require(uid == userId) { "Unauthorized account deletion target" }
            val collections = listOf(
                itemsCol(uid),
                projectsCol(uid),
                collisionsCol(uid),
                chatCol(uid),
                chatThreadsCol(uid),
                smartCategoriesCol(uid)
            )
            for (col in collections) {
                while (true) {
                    val page = col.limit(350).get().await()
                    if (page.isEmpty) break
                    val batch = db.batch()
                    page.documents.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
            }
            runCatching { userDoc(uid).delete().await() }
            Unit
        }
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
