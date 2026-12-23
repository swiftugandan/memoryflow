package com.example.data.remote

import com.example.core.FirestoreErrorHandler
import com.example.data.ClassificationState
import com.example.data.CoverStyle
import com.example.data.MemoryItem
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.UiState
import com.example.data.remote.FirestoreSupport.itemsCol
import com.example.data.remote.FirestoreSupport.projectsCol
import com.example.data.remote.FirestoreSupport.requireUid
import com.example.data.remote.FirestoreSupport.safeRepoCall
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * Domain repository responsible for Project Lenses (`users/{uid}/projects`).
 */
class ProjectRepository(private val db: FirebaseFirestore) {

    fun observeProjects(userId: String): Flow<UiState<List<ProjectLens>>> = callbackFlow {
        trySend(UiState.Loading)
        val reg = projectsCol(db, userId)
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

    suspend fun fetchActiveProjectsOnce(userId: String): List<ProjectLens> =
        safeRepoCall("fetchActiveProjectsOnce", "users/$userId/projects") {
            projectsCol(db, userId)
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

    suspend fun createProject(
        title: String,
        subtitle: String,
        brainDump: String,
        status: ProjectStatus,
        coverStyle: CoverStyle
    ): Result<String> = safeRepoCall("createProject", "projects") {
        val uid = requireUid()
        val ref = projectsCol(db, uid).document()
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
        projectsCol(db, uid).document(projectId).update(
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
        projectsCol(db, uid).document(projectId).update(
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
        projectsCol(db, uid).document(projectId).update(
            mapOf(
                "pinnedItemIds" to pinnedItemIds.distinct().take(40),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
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
        projectsCol(db, uid).document(project.id).update(
            mapOf(
                "matchedItemIds" to nextIds,
                "matchedBridges" to nextBridges,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        Unit
    }

    suspend fun deleteProject(projectId: String): Result<Unit> =
        safeRepoCall("deleteProject", "projects/$projectId") {
            val uid = requireUid()
            projectsCol(db, uid).document(projectId).delete().await()
            val orphanedSuggestions = itemsCol(db, uid)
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
}
