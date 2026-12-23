package com.example.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.app.appContainer
import com.example.core.ensureAppCheckInitializedForWorker
import com.example.data.HighResImageStore
import com.example.data.local.PendingDeleteEntity
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

private const val PENDING_DELETE_TAG = "PendingDeleteWorker"

/**
 * Durably flushes queued undo-window deletions stored in Room's `pending_deletes` outbox
 * so deletions survive ViewModel disposal and process death while remaining cancellable
 * whenever the user taps Undo.
 */
class PendingDeleteWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        ensureAppCheckInitializedForWorker(applicationContext)
        val currentUser = Firebase.auth.currentUser ?: return Result.success()
        val uid = currentUser.uid
        val container = applicationContext.appContainer
        val dao = container.semanticCacheDao
        val repository = container.memoryRepository

        val pending = runCatching { dao.getPendingDeletesForUser(uid) }.getOrDefault(emptyList())
        if (pending.isEmpty()) return Result.success()

        val nowMs = System.currentTimeMillis()
        val (due, stillInUndoWindow) = partitionDueDeletes(pending, nowMs, UNDO_GRACE_WINDOW_MS)

        var anyFailure = false
        due.forEach { entry ->
            when (entry.targetType) {
                PendingDeleteEntity.TYPE_ITEM -> {
                    val res = repository.deleteItem(entry.targetId)
                    if (res.isSuccess) {
                        runCatching { dao.deleteCachedMemory(uid, entry.targetId) }
                        runCatching { dao.deleteEmbedding(uid, entry.targetId) }
                        runCatching { dao.deleteEdgesForItem(uid, entry.targetId) }
                        HighResImageStore.deleteImage(applicationContext, uid, entry.targetId)
                        container.thumbnailDiskCache.deleteThumbnail(applicationContext, uid, entry.targetId)
                        runCatching { dao.deletePendingDelete(entry.key) }
                    } else {
                        anyFailure = true
                        Log.w(PENDING_DELETE_TAG, "Deferred item delete failed for ${entry.targetId}")
                    }
                }
                PendingDeleteEntity.TYPE_PROJECT -> {
                    val res = repository.deleteProject(entry.targetId)
                    if (res.isSuccess) {
                        runCatching { dao.deletePendingDelete(entry.key) }
                    } else {
                        anyFailure = true
                        Log.w(PENDING_DELETE_TAG, "Deferred project delete failed for ${entry.targetId}")
                    }
                }
                else -> {
                    runCatching { dao.deletePendingDelete(entry.key) }
                }
            }
        }

        if (stillInUndoWindow.isNotEmpty() && !anyFailure) {
            val minRemainingMs = stillInUndoWindow.minOf { entry ->
                (UNDO_GRACE_WINDOW_MS - (nowMs - entry.queuedAtEpochMs)).coerceAtLeast(1_000L)
            }
            val delaySeconds = ((minRemainingMs + 999L) / 1_000L).coerceAtLeast(1L)
            EnrichmentScheduler.enqueuePendingDeleteFlush(applicationContext, delaySeconds = delaySeconds)
        }

        return if (anyFailure && runAttemptCount < 4) Result.retry() else Result.success()
    }

    companion object {
        const val UNDO_GRACE_WINDOW_MS = 5_000L

        /**
         * Splits pending delete outbox entries into those whose undo grace window has elapsed
         * (`first` = due for durable deletion) and those still inside the active undo window
         * (`second` = must wait so an early retry or foreground flush never breaks Undo).
         */
        fun partitionDueDeletes(
            entries: List<PendingDeleteEntity>,
            nowMs: Long,
            graceWindowMs: Long = UNDO_GRACE_WINDOW_MS
        ): Pair<List<PendingDeleteEntity>, List<PendingDeleteEntity>> {
            return entries.partition { entry ->
                val ageMs = nowMs - entry.queuedAtEpochMs
                ageMs >= graceWindowMs || entry.queuedAtEpochMs <= 0L
            }
        }
    }
}
