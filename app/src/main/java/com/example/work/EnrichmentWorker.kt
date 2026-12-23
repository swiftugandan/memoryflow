package com.example.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.app.appContainer
import com.example.core.ensureAppCheckInitializedForWorker
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

private const val WORKER_TAG = "EnrichmentWorker"

/**
 * Stable WorkManager entrypoint dispatching single-item enrichment, Keep batch enrichment,
 * and local vector bridge backfill to dedicated handlers.
 */
class EnrichmentWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        // Ensure App Check is configured when WorkManager cold-starts this process without an Activity
        ensureAppCheckInitializedForWorker(applicationContext)

        val currentUser = Firebase.auth.currentUser
        if (currentUser == null) {
            Log.d(WORKER_TAG, "Skipping enrichment work: user is not signed in.")
            return Result.failure()
        }

        val container = applicationContext.appContainer
        return when (inputData.getString(KEY_MODE)) {
            MODE_KEEP_BATCH -> KeepBatchEnrichmentHandler(applicationContext, container).execute(
                userId = currentUser.uid,
                runAttemptCount = runAttemptCount,
                maxRetryAttempts = MAX_RETRY_ATTEMPTS,
                reportProgress = { data -> setProgress(data) }
            )
            MODE_LOCAL_BRIDGE_BACKFILL -> LocalBridgeBackfillHandler(applicationContext, container).execute(
                userId = currentUser.uid,
                runAttemptCount = runAttemptCount,
                maxRetryAttempts = MAX_RETRY_ATTEMPTS
            )
            else -> SingleItemEnrichmentHandler(applicationContext, container).execute(
                userId = currentUser.uid,
                itemId = inputData.getString(KEY_ITEM_ID).orEmpty(),
                tempImagePath = inputData.getString(KEY_TEMP_IMAGE_PATH),
                tempAudioPath = inputData.getString(KEY_TEMP_AUDIO_PATH),
                tempAudioMime = inputData.getString(KEY_TEMP_AUDIO_MIME) ?: "audio/mp4",
                runAttemptCount = runAttemptCount,
                maxRetryAttempts = MAX_RETRY_ATTEMPTS
            )
        }
    }

    companion object {
        const val KEY_MODE = "mode"
        const val KEY_ITEM_ID = "item_id"
        const val KEY_TEMP_IMAGE_PATH = "temp_image_path"
        const val KEY_TEMP_AUDIO_PATH = "temp_audio_path"
        const val KEY_TEMP_AUDIO_MIME = "temp_audio_mime"
        const val KEY_PROGRESS_PROCESSED = "progress_processed"
        const val KEY_PROGRESS_PENDING = "progress_pending"

        const val MODE_SINGLE_ITEM = "single_item"
        const val MODE_KEEP_BATCH = "keep_batch"
        const val MODE_LOCAL_BRIDGE_BACKFILL = "local_bridge_backfill"

        private const val MAX_RETRY_ATTEMPTS = 2
    }
}
