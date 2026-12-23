package com.example.data.remote

import com.example.core.FirestoreErrorHandler
import com.example.data.ClassificationState
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.SmartCategory
import com.example.data.UiState
import com.example.data.remote.FirestoreSupport.itemsCol
import com.example.data.remote.FirestoreSupport.requireUid
import com.example.data.remote.FirestoreSupport.safeRepoCall
import com.example.data.remote.FirestoreSupport.smartCategoriesCol
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * Domain repository responsible for dynamic Smart Categories (`users/{uid}/smart_categories`).
 */
class TaxonomyRepository(private val db: FirebaseFirestore) {

    fun observeSmartCategories(userId: String): Flow<UiState<List<SmartCategory>>> = callbackFlow {
        val reg = smartCategoriesCol(db, userId)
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
            smartCategoriesCol(db, userId)
                .orderBy("name", Query.Direction.ASCENDING)
                .limit(40)
                .get()
                .await()
                .documents
                .mapNotNull { doc ->
                    doc.toObject(SmartCategory::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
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
        val ref = smartCategoriesCol(db, uid).document()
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
        smartCategoriesCol(db, uid).document(categoryId).update(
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
            smartCategoriesCol(db, uid).document(categoryId).update(
                mapOf(
                    "name" to cleaned,
                    "userEdited" to true,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            val affected = itemsCol(db, uid).whereEqualTo("categoryId", categoryId).get().await().documents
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
            val affected = itemsCol(db, uid).whereEqualTo("categoryId", categoryId).get().await().documents
            if (preserveLockedItems && affected.any { it.getBoolean("classificationLocked") == true }) {
                return@safeRepoCall Unit
            }
            smartCategoriesCol(db, uid).document(categoryId).delete().await()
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
}
