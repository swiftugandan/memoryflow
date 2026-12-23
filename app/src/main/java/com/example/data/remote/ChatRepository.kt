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
 * Domain repository responsible for World Chat messages and per-thread summary metadata.
 * Uses active-thread-scoped listeners plus transactionally-maintained `chat_threads` summary
 * documents instead of a permanent global `chat_messages` listener.
 */
class ChatRepository(private val db: FirebaseFirestore) {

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
        ideaTags: List<String> = emptyList(),
        initialCustomTitle: String? = null
    ): Result<String> = safeRepoCall("addChatMessage", "chat_messages") {
        val uid = requireUid()
        val ref = chatCol(db, uid).document()
        val normalizedThread = threadId.trim().ifBlank { DEFAULT_CHAT_THREAD_ID }.take(64)
        val cleanedText = text.trim().ifBlank { "..." }.take(6000)
        val data = mapOf(
            "userId" to uid,
            "threadId" to normalizedThread,
            "role" to role,
            "text" to cleanedText,
            "citedItemIds" to citedItemIds.distinct().take(8),
            "ideaTitle" to ideaTitle?.trim()?.takeIf { it.isNotEmpty() }?.take(160),
            "ideaBody" to ideaBody?.trim()?.takeIf { it.isNotEmpty() }?.take(2000),
            "ideaTags" to ideaTags.distinct().take(8),
            "createdAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null }
        ref.set(data).await()
        runCatching {
            updateThreadSummaryAfterMessage(
                uid = uid,
                threadId = normalizedThread,
                role = role,
                messageText = cleanedText,
                initialCustomTitle = initialCustomTitle
            )
        }
        ref.id
    }

    private suspend fun updateThreadSummaryAfterMessage(
        uid: String,
        threadId: String,
        role: String,
        messageText: String,
        initialCustomTitle: String?
    ) {
        val threadRef = chatThreadsCol(db, uid).document(threadId)
        val cleanedInitialTitle = initialCustomTitle?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
        val cleanedPreview = messageText.replace('\n', ' ').trim().take(160)

        db.runTransaction { tx ->
            val existingSnap = tx.get(threadRef)
            val existing = if (existingSnap.exists()) {
                existingSnap.toObject(ChatThreadMeta::class.java)
            } else null

            val existingCount = existing?.messageCount ?: 0
            val resolvedCustomTitle = existing?.customTitle?.trim()?.takeIf { it.isNotEmpty() }
                ?: cleanedInitialTitle
            val resolvedAutoTitle = existing?.autoTitle?.takeIf { it.isNotBlank() }
                ?: if (role == "user") messageText.replace('\n', ' ').trim().take(64) else null

            val payload = mutableMapOf<String, Any>(
                "userId" to uid,
                "threadId" to threadId,
                "pinned" to (existing?.pinned == true),
                "lastMessagePreview" to cleanedPreview,
                "messageCount" to (existingCount + 1).coerceAtMost(100_000),
                "lastMessageAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            resolvedCustomTitle?.let { payload["customTitle"] = it.take(120) }
            resolvedAutoTitle?.takeIf { it.isNotBlank() }?.let { payload["autoTitle"] = it.take(120) }
            tx.set(threadRef, payload)
        }.await()
    }

    suspend fun deleteChatMessage(
        messageId: String,
        threadId: String? = null,
        updatedLastPreview: String? = null
    ): Result<Unit> =
        safeRepoCall("deleteChatMessage", "chat_messages/$messageId") {
            val uid = requireUid()
            val msgRef = chatCol(db, uid).document(messageId)
            val resolvedThreadId = threadId?.trim()?.takeIf { it.isNotEmpty() }
                ?: runCatching { msgRef.get().await().getString("threadId") }.getOrNull()
            msgRef.delete().await()
            if (!resolvedThreadId.isNullOrBlank()) {
                runCatching {
                    decrementThreadSummaryAfterDelete(
                        uid = uid,
                        threadId = resolvedThreadId.take(64),
                        updatedLastPreview = updatedLastPreview
                    )
                }
            }
            Unit
        }

    private suspend fun decrementThreadSummaryAfterDelete(
        uid: String,
        threadId: String,
        updatedLastPreview: String?
    ) {
        val threadRef = chatThreadsCol(db, uid).document(threadId)
        val cleanedPreview = updatedLastPreview?.replace('\n', ' ')?.trim()?.take(160)
        db.runTransaction { tx ->
            val existingSnap = tx.get(threadRef)
            if (!existingSnap.exists()) return@runTransaction
            val existing = existingSnap.toObject(ChatThreadMeta::class.java) ?: return@runTransaction
            val nextCount = ((existing.messageCount ?: 1) - 1).coerceAtLeast(0)
            val payload = mutableMapOf<String, Any>(
                "userId" to uid,
                "threadId" to threadId,
                "pinned" to existing.pinned,
                "messageCount" to nextCount,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            existing.customTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { payload["customTitle"] = it.take(120) }
            existing.autoTitle?.takeIf { it.isNotBlank() }?.let { payload["autoTitle"] = it.take(120) }
            val resolvedPreview = cleanedPreview?.takeIf { it.isNotBlank() }
                ?: existing.lastMessagePreview?.takeIf { it.isNotBlank() }
            resolvedPreview?.let { payload["lastMessagePreview"] = it.take(240) }
            existing.lastMessageAt?.let { payload["lastMessageAt"] = it }
            tx.set(threadRef, payload)
        }.await()
    }

    suspend fun clearChatThread(threadId: String): Result<Unit> =
        safeRepoCall("clearChatThread", "chat_messages/$threadId") {
            val uid = requireUid()
            val normalized = threadId.trim().ifBlank { DEFAULT_CHAT_THREAD_ID }
            while (true) {
                val snap = chatCol(db, uid)
                    .whereEqualTo("threadId", normalized)
                    .limit(400)
                    .get()
                    .await()
                if (snap.isEmpty) break
                val batch = db.batch()
                snap.documents.forEach { batch.delete(it.reference) }
                batch.commit().await()
                if (snap.size() < 400) break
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
        val threadRef = chatThreadsCol(db, uid).document(normalized)

        db.runTransaction { tx ->
            val existingSnap = tx.get(threadRef)
            val existing = if (existingSnap.exists()) {
                existingSnap.toObject(ChatThreadMeta::class.java)
            } else null

            val payload = mutableMapOf<String, Any>(
                "userId" to uid,
                "threadId" to normalized,
                "pinned" to pinned,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (cleanedTitle != null) {
                payload["customTitle"] = cleanedTitle
            }
            existing?.autoTitle?.takeIf { it.isNotBlank() }?.let { payload["autoTitle"] = it.take(120) }
            existing?.lastMessagePreview?.takeIf { it.isNotBlank() }?.let {
                payload["lastMessagePreview"] = it.take(240)
            }
            existing?.messageCount?.let { payload["messageCount"] = it.coerceIn(0, 100_000) }
            existing?.lastMessageAt?.let { payload["lastMessageAt"] = it }
            tx.set(threadRef, payload)
        }.await()
        Unit
    }

    /**
     * One-time paginated migration for legacy conversations that existed before `chat_threads`
     * stored message previews and counts. Scans up to 4 pages (2,000 messages) once per user.
     */
    suspend fun backfillChatThreadSummaries(userId: String): Result<Int> =
        safeRepoCall("backfillChatThreadSummaries", "users/$userId/chat_threads") {
            val uid = requireUid()
            require(uid == userId) { "Unauthorized chat thread backfill target" }

            val collected = mutableListOf<WorldChatMessage>()
            var lastCursor: DocumentSnapshot? = null
            var pages = 0
            while (pages < BACKFILL_MAX_PAGES) {
                var query = chatCol(db, uid)
                    .orderBy("createdAt", Query.Direction.DESCENDING)
                    .limit(BACKFILL_PAGE_SIZE)
                if (lastCursor != null) {
                    query = query.startAfter(lastCursor)
                }
                val pageSnap = query.get().await()
                if (pageSnap.isEmpty) break
                pageSnap.documents.mapNotNullTo(collected) { doc ->
                    doc.toObject(WorldChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                lastCursor = pageSnap.documents.lastOrNull()
                pages++
                if (pageSnap.size() < BACKFILL_PAGE_SIZE) break
            }
            if (collected.isEmpty()) return@safeRepoCall 0

            val messages = collected.asReversed()
            val existingMetas = chatThreadsCol(db, uid).limit(200).get().await()
                .documents.mapNotNull { doc ->
                    doc.toObject(ChatThreadMeta::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }.associateBy { it.threadId }

            val grouped = messages.groupBy { it.normalizedThreadId() }
            var written = 0
            grouped.entries.chunked(200).forEach { chunk ->
                val batch = db.batch()
                var batchOps = 0
                chunk.forEach { (tid, msgs) ->
                    val existing = existingMetas[tid]
                    val alreadySummarized = existing != null &&
                        existing.messageCount != null &&
                        existing.messageCount >= msgs.size &&
                        !existing.lastMessagePreview.isNullOrBlank()
                    if (alreadySummarized) return@forEach

                    val firstUser = msgs.firstOrNull { it.role == "user" }?.text?.replace('\n', ' ')?.trim()?.take(64)
                    val lastMsg = msgs.lastOrNull()
                    val payload = mutableMapOf<String, Any>(
                        "userId" to uid,
                        "threadId" to tid.take(64),
                        "pinned" to (existing?.pinned == true),
                        "lastMessagePreview" to lastMsg?.text.orEmpty().replace('\n', ' ').trim().take(160),
                        "messageCount" to msgs.size.coerceAtMost(100_000),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    existing?.customTitle?.trim()?.takeIf { it.isNotEmpty() }?.let {
                        payload["customTitle"] = it.take(120)
                    }
                    (existing?.autoTitle?.takeIf { it.isNotBlank() } ?: firstUser)?.let {
                        payload["autoTitle"] = it.take(120)
                    }
                    lastMsg?.createdAt?.let { payload["lastMessageAt"] = it }
                    batch.set(chatThreadsCol(db, uid).document(tid.take(64)), payload)
                    batchOps++
                    written++
                }
                if (batchOps > 0) {
                    batch.commit().await()
                }
            }
            written
        }

    suspend fun deleteChatThreadMeta(threadId: String): Result<Unit> =
        safeRepoCall("deleteChatThreadMeta", "chat_threads/$threadId") {
            val uid = requireUid()
            val normalized = threadId.trim().ifBlank { DEFAULT_CHAT_THREAD_ID }.take(64)
            chatThreadsCol(db, uid).document(normalized).delete().await()
            Unit
        }

    companion object {
        private const val BACKFILL_PAGE_SIZE = 500L
        private const val BACKFILL_MAX_PAGES = 4
    }
}
