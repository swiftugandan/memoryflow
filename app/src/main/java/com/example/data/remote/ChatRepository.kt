package com.example.data.remote

import com.example.core.FirestoreErrorHandler
import com.example.data.ChatThreadMeta
import com.example.data.DEFAULT_CHAT_THREAD_ID
import com.example.data.UiState
import com.example.data.WorldChatMessage
import com.example.data.remote.FirestoreSupport.chatCol
import com.example.data.remote.FirestoreSupport.chatThreadsCol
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
 * Domain repository responsible for World Chat messages and thread metadata.
 */
class ChatRepository(private val db: FirebaseFirestore) {

    fun observeChatMessages(userId: String): Flow<UiState<List<WorldChatMessage>>> = callbackFlow {
        trySend(UiState.Loading)
        val reg = chatCol(db, userId)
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
        val reg = chatCol(db, userId)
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
        val ref = chatCol(db, uid).document()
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
            chatCol(db, uid).document(messageId).delete().await()
            Unit
        }

    suspend fun clearChatThread(threadId: String): Result<Unit> =
        safeRepoCall("clearChatThread", "chat_messages/$threadId") {
            val uid = requireUid()
            val normalized = threadId.trim().ifBlank { DEFAULT_CHAT_THREAD_ID }
            val matching = if (normalized == DEFAULT_CHAT_THREAD_ID) {
                chatCol(db, uid).get().await().documents.filter { doc ->
                    doc.getString("threadId").orEmpty().ifBlank { DEFAULT_CHAT_THREAD_ID } == DEFAULT_CHAT_THREAD_ID
                }
            } else {
                chatCol(db, uid).whereEqualTo("threadId", normalized).get().await().documents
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
            val snapshot = chatCol(db, uid).get().await()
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
        val registration = chatThreadsCol(db, userId)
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
        chatThreadsCol(db, uid).document(normalized).set(payload).await()
        Unit
    }

    suspend fun deleteChatThreadMeta(threadId: String): Result<Unit> =
        safeRepoCall("deleteChatThreadMeta", "chat_threads/$threadId") {
            val uid = requireUid()
            val normalized = threadId.trim().ifBlank { DEFAULT_CHAT_THREAD_ID }.take(64)
            chatThreadsCol(db, uid).document(normalized).delete().await()
            Unit
        }
}
