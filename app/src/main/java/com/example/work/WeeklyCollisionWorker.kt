package com.example.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.ai.EMBEDDER_MODEL_VERSION
import com.example.ai.HybridMemoryRetriever
import com.example.ai.MemoryAiService
import com.example.core.ThemePreferences
import com.example.core.ensureAppCheckInitializedForWorker
import com.example.data.MemoryCollision
import com.example.data.MemoryRepository
import com.example.data.local.SemanticCacheDatabase
import com.example.data.local.VectorBlobCodec
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first

private const val WEEKLY_TAG = "WeeklyCollisionWorker"

/**
 * Periodic background worker that synthesizes a fresh cross-era Weekly Collision
 * from the user's semantic archive and posts an opt-in notification deep-linking to Discover.
 */
class WeeklyCollisionWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        // Ensure App Check is configured when WorkManager cold-starts this process without an Activity
        ensureAppCheckInitializedForWorker(applicationContext)

        val currentUser = Firebase.auth.currentUser ?: return Result.success()
        val digestEnabled = runCatching {
            ThemePreferences(applicationContext).weeklyDigestEnabledFlow.first()
        }.getOrDefault(false)
        if (!digestEnabled) {
            Log.d(WEEKLY_TAG, "Skipping weekly collision digest: disabled in user preferences.")
            return Result.success()
        }

        val databaseId = applicationContext.getString(R.string.firestore_database_id)
        val repository = MemoryRepository(FirebaseFirestore.getInstance(databaseId))
        val aiService = MemoryAiService()
        val dao = SemanticCacheDatabase.getInstance(applicationContext).semanticCacheDao()

        return try {
            val cachedItems = runCatching {
                dao.getCachedMemories(currentUser.uid).map { it.toMemoryItem() }
            }.getOrDefault(emptyList())
            val archive = if (cachedItems.size >= 2) {
                cachedItems
            } else {
                repository.fetchRecentItemsOnce(limit = 60L)
            }
            if (archive.size < 2) {
                return Result.success()
            }

            val existingCollisions = repository.fetchCollisionsOnce(currentUser.uid, limit = 60L)
            val existingPairKeys = buildExistingPairKeys(existingCollisions)
            val itemUsageCounts = HybridMemoryRetriever.buildItemUsageCounts(existingCollisions)

            val vectors = runCatching {
                dao.getEmbeddingsForUser(currentUser.uid)
                    .filter { it.modelVersion == EMBEDDER_MODEL_VERSION }
                    .mapNotNull { emb ->
                        val vec = VectorBlobCodec.decode(emb.vectorBlob)
                        if (vec.isNotEmpty()) emb.itemId to vec else null
                    }
                    .toMap()
            }.getOrDefault(emptyMap())

            val result = aiService.generateCollision(
                archive = archive,
                existingPairKeys = existingPairKeys,
                itemVectors = vectors,
                itemUsageCounts = itemUsageCounts
            ) ?: return Result.success()

            val byId = archive.associateBy { it.id }
            val itemA = byId[result.itemAId] ?: archive.first()
            val itemB = byId[result.itemBId] ?: archive.last()
            if (itemA.id == itemB.id) return Result.success()

            val pairKey = canonicalPairKey(itemA.id, itemB.id)
            if (pairKey in existingPairKeys) {
                Log.d(WEEKLY_TAG, "Skipping duplicate weekly collision pair: $pairKey")
                return Result.success()
            }

            val created = repository.createCollision(
                itemAId = itemA.id,
                itemATitle = itemA.title,
                itemBId = itemB.id,
                itemBTitle = itemB.title,
                headline = result.headline,
                synthesis = result.synthesis,
                conceptTags = result.conceptTags
            )

            if (created.isSuccess) {
                postWeeklyNotification(
                    headline = result.headline,
                    subtitle = "${itemA.title} × ${itemB.title} — ${result.synthesis}"
                )
            }
            Result.success()
        } catch (ce: CancellationException) {
            if (ce !is TimeoutCancellationException) throw ce
            Log.w(WEEKLY_TAG, "Weekly collision worker timed out (attempt $runAttemptCount)")
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        } catch (err: Exception) {
            Log.w(WEEKLY_TAG, "Weekly collision worker failed: ${err.message}")
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    private fun postWeeklyNotification(headline: String, subtitle: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureNotificationChannel(applicationContext)

        val launchIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TAB, TAB_DISCOVER)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_memoryflow_spark)
            .setContentTitle(headline.ifBlank { applicationContext.getString(R.string.weekly_collision_notification_title) }.take(90))
            .setContentText(subtitle.take(180))
            .setStyle(NotificationCompat.BigTextStyle().bigText(subtitle.take(400)))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(applicationContext).notify(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val CHANNEL_ID = "weekly_collisions"
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        const val TAB_DISCOVER = "discover"
        private const val NOTIFICATION_ID = 4107

        internal fun canonicalPairKey(idA: String, idB: String): String =
            if (idA <= idB) "$idA:$idB" else "$idB:$idA"

        internal fun buildExistingPairKeys(collisions: List<MemoryCollision>): Set<String> =
            collisions
                .filter { it.itemAId.isNotBlank() && it.itemBId.isNotBlank() }
                .map { canonicalPairKey(it.itemAId, it.itemBId) }
                .toSet()

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return
                val existing = manager.getNotificationChannel(CHANNEL_ID)
                if (existing == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.weekly_collision_channel_name),
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply {
                        description = context.getString(R.string.weekly_collision_channel_desc)
                    }
                    manager.createNotificationChannel(channel)
                }
            }
        }
    }
}
