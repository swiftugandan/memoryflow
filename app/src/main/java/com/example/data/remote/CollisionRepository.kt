package com.example.data.remote

import com.example.core.FirestoreErrorHandler
import com.example.data.MemoryCollision
import com.example.data.UiState
import com.example.data.remote.FirestoreSupport.collisionsCol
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
 * Domain repository responsible for Weekly Idea Collisions (`users/{uid}/collisions`).
 */
class CollisionRepository(private val db: FirebaseFirestore) {

    fun observeCollisions(userId: String): Flow<UiState<List<MemoryCollision>>> = callbackFlow {
        trySend(UiState.Loading)
        val reg = collisionsCol(db, userId)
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

    suspend fun fetchCollisionsOnce(userId: String, limit: Long = 60L): List<MemoryCollision> =
        safeRepoCall("fetchCollisionsOnce", "users/$userId/collisions") {
            collisionsCol(db, userId)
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
        val ref = collisionsCol(db, uid).document()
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
            collisionsCol(db, uid).document(collisionId).update("dismissed", true).await()
            Unit
        }
}
