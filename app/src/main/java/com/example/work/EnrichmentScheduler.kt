package com.example.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit

data class KeepWorkProgress(
    val isRunning: Boolean = false,
    val processedCount: Int = 0,
    val pendingCount: Int = 0
)

data class AutoClassifyWorkProgress(
    val isRunning: Boolean = false,
    val stage: String? = null,
    val processedCount: Int = 0,
    val totalCount: Int = 0
) {
    /**
     * Converts raw internal WorkManager stage keys (`"clustering"`, `"classifying"`)
     * into friendly, localized user-facing progress copy.
     */
    fun toUserFacingLabel(context: Context): String? {
        if (!isRunning) return null
        return when (stage) {
            AutoClassifyWorker.STAGE_CLUSTERING ->
                context.getString(R.string.classification_stage_clustering)
            AutoClassifyWorker.STAGE_CLASSIFYING -> if (totalCount > 0 && processedCount > 0) {
                context.getString(R.string.classification_stage_classifying_progress, processedCount, totalCount)
            } else {
                context.getString(R.string.classification_stage_classifying_generic)
            }
            else -> null
        }
    }
}

object EnrichmentScheduler {

    private const val KEEP_BATCH_WORK_NAME = "memoryflow_enrich_keep_batch"
    private const val LOCAL_BRIDGE_BACKFILL_WORK_NAME = "memoryflow_local_bridge_backfill"
    private const val AUTO_CLASSIFY_WORK_NAME = "memoryflow_auto_classify_archive"
    private const val WEEKLY_COLLISION_WORK_NAME = "memoryflow_weekly_collision_digest"
    private const val PENDING_DELETE_WORK_NAME = "memoryflow_flush_pending_deletes"

    private fun networkConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun enqueuePendingDeleteFlush(context: Context, delaySeconds: Long = 6L) {
        val builder = OneTimeWorkRequestBuilder<PendingDeleteWorker>()
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag("pending_delete_flush")
        if (delaySeconds > 0L) {
            builder.setInitialDelay(delaySeconds, TimeUnit.SECONDS)
        }
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                PENDING_DELETE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                builder.build()
            )
    }

    fun cancelPendingDeleteFlush(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(PENDING_DELETE_WORK_NAME)
    }

    fun enqueueItemEnrichment(
        context: Context,
        itemId: String,
        tempImagePath: String? = null,
        tempAudioPath: String? = null,
        tempAudioMime: String? = null
    ) {
        val data = workDataOf(
            EnrichmentWorker.KEY_MODE to EnrichmentWorker.MODE_SINGLE_ITEM,
            EnrichmentWorker.KEY_ITEM_ID to itemId,
            EnrichmentWorker.KEY_TEMP_IMAGE_PATH to tempImagePath,
            EnrichmentWorker.KEY_TEMP_AUDIO_PATH to tempAudioPath,
            EnrichmentWorker.KEY_TEMP_AUDIO_MIME to tempAudioMime
        )
        val request = OneTimeWorkRequestBuilder<EnrichmentWorker>()
            .setConstraints(networkConstraints())
            .setInputData(data)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag("enrich_item")
            .build()

        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                "enrich_item_$itemId",
                ExistingWorkPolicy.REPLACE,
                request
            )
    }

    fun enqueueKeepBatchEnrichment(context: Context) {
        val request = buildKeepBatchRequest()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                KEEP_BATCH_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
    }

    fun enqueueKeepBatchContinuation(context: Context) {
        val request = buildKeepBatchRequest()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                KEEP_BATCH_WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request
            )
    }

    fun enqueueLocalBridgeBackfill(context: Context) {
        val request = buildLocalBridgeBackfillRequest()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                LOCAL_BRIDGE_BACKFILL_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
    }

    fun enqueueLocalBridgeBackfillContinuation(context: Context) {
        val request = buildLocalBridgeBackfillRequest()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                LOCAL_BRIDGE_BACKFILL_WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request
            )
    }

    fun observeLocalBridgeBackfillSucceededCount(context: Context): Flow<Int> =
        WorkManager.getInstance(context.applicationContext)
            .getWorkInfosForUniqueWorkFlow(LOCAL_BRIDGE_BACKFILL_WORK_NAME)
            .map { infos -> infos.count { it.state == WorkInfo.State.SUCCEEDED } }

    fun observeKeepBatchProgress(context: Context): Flow<KeepWorkProgress> =
        WorkManager.getInstance(context.applicationContext)
            .getWorkInfosForUniqueWorkFlow(KEEP_BATCH_WORK_NAME)
            .map { infos ->
                val active = infos.firstOrNull {
                    it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
                }
                if (active == null) {
                    KeepWorkProgress(isRunning = false)
                } else {
                    KeepWorkProgress(
                        isRunning = true,
                        processedCount = active.progress.getInt(EnrichmentWorker.KEY_PROGRESS_PROCESSED, 0),
                        pendingCount = active.progress.getInt(EnrichmentWorker.KEY_PROGRESS_PENDING, 0)
                    )
                }
            }

    fun scheduleWeeklyCollisionDigest(context: Context) {
        WeeklyCollisionWorker.ensureNotificationChannel(context)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<WeeklyCollisionWorker>(7, TimeUnit.DAYS)
            .setConstraints(constraints)
            .setInitialDelay(7, TimeUnit.DAYS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.HOURS)
            .addTag("weekly_collision_digest")
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(
                WEEKLY_COLLISION_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
    }

    fun cancelWeeklyCollisionDigest(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(WEEKLY_COLLISION_WORK_NAME)
    }

    fun enqueueAutoClassification(
        context: Context,
        forceRecluster: Boolean = false,
        appendContinuation: Boolean = false,
        reclusterWatermarkMs: Long = 0L
    ) {
        val request = OneTimeWorkRequestBuilder<AutoClassifyWorker>()
            .setConstraints(networkConstraints())
            .setInputData(
                workDataOf(
                    AutoClassifyWorker.KEY_FORCE_RECLUSTER to forceRecluster,
                    AutoClassifyWorker.KEY_RECLUSTER_WATERMARK_MS to reclusterWatermarkMs
                )
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .addTag("auto_classify")
            .build()
        val policy = when {
            forceRecluster -> ExistingWorkPolicy.REPLACE
            appendContinuation -> ExistingWorkPolicy.APPEND_OR_REPLACE
            else -> ExistingWorkPolicy.KEEP
        }
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(AUTO_CLASSIFY_WORK_NAME, policy, request)
    }

    fun observeAutoClassifyProgress(context: Context): Flow<AutoClassifyWorkProgress> =
        WorkManager.getInstance(context.applicationContext)
            .getWorkInfosForUniqueWorkFlow(AUTO_CLASSIFY_WORK_NAME)
            .map { infos ->
                val active = infos.firstOrNull {
                    it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
                }
                if (active == null) {
                    AutoClassifyWorkProgress(isRunning = false)
                } else {
                    AutoClassifyWorkProgress(
                        isRunning = true,
                        stage = active.progress.getString(AutoClassifyWorker.KEY_STAGE),
                        processedCount = active.progress.getInt(AutoClassifyWorker.KEY_PROCESSED, 0),
                        totalCount = active.progress.getInt(AutoClassifyWorker.KEY_TOTAL, 0)
                    )
                }
            }

    fun cancelAllUserWork(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelAllWork()
    }

    private fun buildKeepBatchRequest() = OneTimeWorkRequestBuilder<EnrichmentWorker>()
        .setConstraints(networkConstraints())
        .setInputData(workDataOf(EnrichmentWorker.KEY_MODE to EnrichmentWorker.MODE_KEEP_BATCH))
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
        .addTag("enrich_keep_batch")
        .build()

    private fun buildLocalBridgeBackfillRequest() = OneTimeWorkRequestBuilder<EnrichmentWorker>()
        .setConstraints(networkConstraints())
        .setInputData(workDataOf(EnrichmentWorker.KEY_MODE to EnrichmentWorker.MODE_LOCAL_BRIDGE_BACKFILL))
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        .addTag("local_bridge_backfill")
        .build()
}
