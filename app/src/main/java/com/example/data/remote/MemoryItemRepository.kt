package com.example.data.remote

import com.example.ai.LocalBridgePatch
import com.example.core.FirestoreErrorHandler
import com.example.data.CaptureType
import com.example.data.ClassificationState
import com.example.data.EnrichmentStatus
import com.example.data.ImportedKeepNote
import com.example.data.ItemClassificationPatch
import com.example.data.MemoryIntent
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.UiState
import com.example.data.pruneDeletedItemFromProject
import com.example.data.remote.FirestoreSupport.collisionsCol
import com.example.data.remote.FirestoreSupport.itemMediaCol
import com.example.data.remote.FirestoreSupport.itemsCol
import com.example.data.remote.FirestoreSupport.projectsCol
import com.example.data.remote.FirestoreSupport.requireUid
import com.example.data.remote.FirestoreSupport.safeRepoCall
import com.example.domain.FirestoreItemSnapshot
import com.example.domain.RemovedItemRef
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.util.Date

/**
 * Domain repository responsible for captured memories (`users/{uid}/items`).
 */
class MemoryItemRepository(private val db: FirebaseFirestore) {

    suspend fun fetchItemById(itemId: String): MemoryItem? =
        safeRepoCall("fetchItemById", "users/items/$itemId") {
            val uid = requireUid()
            val doc = itemsCol(db, uid).document(itemId).get().await()
            if (!doc.exists()) return@safeRepoCall null
            doc.toObject(MemoryItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }.getOrNull()

    suspend fun fetchPendingKeepItems(limit: Long = 100L): List<MemoryItem> =
        safeRepoCall("fetchPendingKeepItems", "users/items") {
            val uid = requireUid()
            val snap = itemsCol(db, uid)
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
            val snap = itemsCol(db, uid)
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
            var query = itemsCol(db, userId)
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

    fun observeItemsWithDeltas(userId: String): Flow<UiState<FirestoreItemSnapshot>> = callbackFlow {
        trySend(UiState.Loading)
        val reg = itemsCol(db, userId)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(FirestoreItemSnapshot.DEFAULT_LIVE_WINDOW_LIMIT.toLong())
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    FirestoreErrorHandler.logError("observeItems", "users/$userId/items", err)
                    trySend(UiState.Error(FirestoreErrorHandler.userMessage(err)))
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    doc.toObject(MemoryItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }.orEmpty()
                val addedOrModified = mutableListOf<MemoryItem>()
                val removedDocs = mutableListOf<RemovedItemRef>()
                snap?.documentChanges?.forEach { change ->
                    when (change.type) {
                        DocumentChange.Type.ADDED,
                        DocumentChange.Type.MODIFIED -> {
                            change.document.toObject(
                                MemoryItem::class.java,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                            )?.let { addedOrModified.add(it) }
                        }
                        DocumentChange.Type.REMOVED -> {
                            val removedItem = runCatching {
                                change.document.toObject(
                                    MemoryItem::class.java,
                                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                                )
                            }.getOrNull()
                            removedDocs.add(
                                RemovedItemRef(
                                    id = change.document.id,
                                    createdAtEpochMs = removedItem?.createdAt?.toDate()?.time
                                )
                            )
                        }
                    }
                }
                trySend(
                    UiState.Success(
                        FirestoreItemSnapshot(
                            items = list,
                            addedOrModified = addedOrModified,
                            removedDocs = removedDocs
                        )
                    )
                )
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
        val ref = itemsCol(db, uid).document()
        val cleanedThumb = imageBase64Thumbnail?.takeIf { it.isNotBlank() }?.take(300_000)
        val data = mapOf(
            "userId" to uid,
            "type" to type.value,
            "title" to title.trim().ifBlank { "Untitled Capture" }.take(200),
            "rawUrl" to rawUrl?.take(2000),
            "sourceDomain" to sourceDomain?.take(120),
            "rawText" to rawText?.take(12_000),
            "imageUrl" to imageUrl?.take(2000),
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
        if (cleanedThumb != null) {
            val batch = db.batch()
            batch.set(ref, data)
            batch.set(
                itemMediaCol(db, uid).document(ref.id),
                mapOf(
                    "userId" to uid,
                    "itemId" to ref.id,
                    "thumbnailBase64" to cleanedThumb,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
        } else {
            ref.set(data).await()
        }
        ref.id
    }

    suspend fun fetchItemMediaThumbnail(itemId: String): String? =
        safeRepoCall("fetchItemMediaThumbnail", "item_media/$itemId") {
            val uid = requireUid()
            val doc = itemMediaCol(db, uid).document(itemId).get().await()
            if (!doc.exists()) return@safeRepoCall null
            doc.getString("thumbnailBase64")?.takeIf { it.isNotBlank() }
        }.getOrNull()

    suspend fun batchImportKeepNotes(
        notes: List<ImportedKeepNote>,
        pendingIds: Set<String>,
        thumbnailsByNoteId: Map<String, String> = emptyMap()
    ): Result<Int> = safeRepoCall("batchImportKeepNotes", "users/items") {
        val uid = requireUid()
        if (notes.isEmpty()) return@safeRepoCall 0
        var written = 0
        notes.chunked(200).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { note ->
                val ref = itemsCol(db, uid).document(note.stableId)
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
                val thumb = thumbnailsByNoteId[note.stableId]?.takeIf { it.isNotBlank() }?.take(290_000)
                if (thumb != null) {
                    batch.set(
                        itemMediaCol(db, uid).document(note.stableId),
                        mapOf(
                            "userId" to uid,
                            "itemId" to note.stableId,
                            "thumbnailBase64" to thumb,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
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
        itemsCol(db, uid).document(itemId).update(updates).await()
        Unit
    }

    /**
     * Batch-writes locally discovered vector bridges onto previously unlinked memories (e.g. Keep imports).
     * Strictly obeys `firestore.rules` (`relatedItemIds.size() <= 6`, `relatedBridges.size() <= 6`).
     */
    suspend fun batchUpdateLocalBridges(
        patches: List<LocalBridgePatch>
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
                batch.update(itemsCol(db, uid).document(itemId), payload)
            }
            try {
                batch.commit().await()
                updated += prepared.size
            } catch (err: FirebaseFirestoreException) {
                if (err.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                    prepared.forEach { (itemId, payload) ->
                        val ok = runCatching {
                            itemsCol(db, uid).document(itemId).update(payload).await()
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
            itemsCol(db, uid).document(itemId).update(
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

        itemsCol(db, uid).document(itemId).update(updates).await()
        Unit
    }

    suspend fun setItemBookmarked(itemId: String, bookmarked: Boolean): Result<Unit> =
        safeRepoCall("setItemBookmarked", "items/$itemId") {
            val uid = requireUid()
            itemsCol(db, uid).document(itemId).update(
                mapOf(
                    "bookmarked" to bookmarked,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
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
                        itemsCol(db, uid).document(id),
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

    suspend fun deleteItem(itemId: String): Result<Unit> =
        safeRepoCall("deleteItem", "items/$itemId") {
            val uid = requireUid()
            itemsCol(db, uid).document(itemId).delete().await()
            runCatching { itemMediaCol(db, uid).document(itemId).delete().await() }
            runCatching { cleanupDeletedItemReferences(uid, itemId) }
            Unit
        }

    private suspend fun cleanupDeletedItemReferences(uid: String, deletedItemId: String) {
        val affectedProjects = linkedMapOf<String, ProjectLens>()
        runCatching {
            projectsCol(db, uid).whereArrayContains("pinnedItemIds", deletedItemId).get().await()
                .documents.forEach { doc ->
                    doc.toObject(ProjectLens::class.java)?.let { affectedProjects[doc.id] = it }
                }
        }
        runCatching {
            projectsCol(db, uid).whereArrayContains("matchedItemIds", deletedItemId).get().await()
                .documents.forEach { doc ->
                    doc.toObject(ProjectLens::class.java)?.let { affectedProjects[doc.id] = it }
                }
        }

        val affectedCollisionRefs = linkedMapOf<String, DocumentReference>()
        runCatching {
            collisionsCol(db, uid).whereEqualTo("itemAId", deletedItemId).get().await()
                .documents.forEach { doc ->
                    if (doc.getBoolean("dismissed") != true) {
                        affectedCollisionRefs[doc.id] = doc.reference
                    }
                }
        }
        runCatching {
            collisionsCol(db, uid).whereEqualTo("itemBId", deletedItemId).get().await()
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
                projectsCol(db, uid).document(projectId),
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
        itemsCol(db, uid).document(itemId).update(updates).await()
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
                    batch.update(itemsCol(db, uid).document(patch.itemId), updates)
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
                    itemsCol(db, uid).document(id),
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
}
