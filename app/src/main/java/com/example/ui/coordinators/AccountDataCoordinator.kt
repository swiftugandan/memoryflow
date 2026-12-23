package com.example.ui.coordinators

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.ai.SemanticIndexManager
import com.example.core.ThemePreferences
import com.example.data.ArchiveExportFormat
import com.example.data.ArchiveExporter
import com.example.data.GoogleKeepImporter
import com.example.data.HighResImageStore
import com.example.data.ImageHelper
import com.example.data.MemoryItem
import com.example.data.MemoryRepository
import com.example.data.ProjectLens
import com.example.data.ThumbnailDiskCache
import com.example.data.VoiceMemoRecorder
import com.example.work.EnrichmentScheduler
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val TAG = "AccountDataCoordinator"

/**
 * Coordinates Google Keep Takeout import, archive export (JSON/Markdown),
 * sign-out cache hygiene, and full account data deletion.
 */
internal class AccountDataCoordinator(
    private val appContext: Context,
    private val currentUserId: String,
    private val repository: MemoryRepository,
    private val semanticIndexManager: SemanticIndexManager,
    private val themePreferences: ThemePreferences,
    private val scope: CoroutineScope,
    private val currentItems: () -> List<MemoryItem>,
    private val currentProjects: () -> List<ProjectLens>,
    private val recordAutoResumedIds: (Set<String>) -> Unit,
    private val stopActiveChat: () -> Unit,
    private val commitPendingDeletes: suspend () -> Unit,
    private val clearPendingDeleteState: () -> Unit,
    private val postFeedback: (String, Boolean) -> Unit,
    private val thumbnailDiskCache: ThumbnailDiskCache = ThumbnailDiskCache()
) {
    private val _isImportingKeep = MutableStateFlow(false)
    val isImportingKeep: StateFlow<Boolean> = _isImportingKeep.asStateFlow()

    private val _isExporting = MutableStateFlow(false)
    val isExporting: StateFlow<Boolean> = _isExporting.asStateFlow()

    private val _isDeletingAccount = MutableStateFlow(false)
    val isDeletingAccount: StateFlow<Boolean> = _isDeletingAccount.asStateFlow()

    fun prepareForSignOut(onCleared: () -> Unit) {
        stopActiveChat()
        scope.launch {
            commitPendingDeletes()
            EnrichmentScheduler.cancelAllUserWork(appContext)
            semanticIndexManager.clearLocalCacheForUser()
            themePreferences.clearUserInsightState()
            withContext(Dispatchers.IO) {
                HighResImageStore.clearForUser(appContext, currentUserId)
                thumbnailDiskCache.clearForUser(appContext, currentUserId)
            }
            onCleared()
        }
    }

    fun importGoogleKeep(context: Context, uri: Uri) {
        if (_isImportingKeep.value) return
        scope.launch {
            _isImportingKeep.value = true
            try {
                val parsedNotes = GoogleKeepImporter.parseFromUri(context, uri, maxNotes = 2500)
                if (parsedNotes.isEmpty()) {
                    postFeedback("No readable Keep notes found in that file.", true)
                    return@launch
                }

                val existingIds = currentItems().map { it.id }.toSet()
                val freshNotes = parsedNotes.filter { it.stableId !in existingIds }
                val skippedCount = parsedNotes.size - freshNotes.size

                if (freshNotes.isEmpty()) {
                    postFeedback("All ${parsedNotes.size} Keep notes are already in MemoryFlow.", false)
                    return@launch
                }

                val thumbnailsByNoteId = mutableMapOf<String, String>()
                withContext(Dispatchers.IO) {
                    freshNotes.forEach { note ->
                        val imgBytes = note.imageAttachmentBytes
                        if (imgBytes != null && imgBytes.isNotEmpty()) {
                            ImageHelper.encodeThumbnailFromBytes(imgBytes)?.let { b64 ->
                                thumbnailsByNoteId[note.stableId] = b64
                                thumbnailDiskCache.putBase64Thumbnail(
                                    context = appContext,
                                    userId = currentUserId,
                                    itemId = note.stableId,
                                    base64 = b64
                                )
                            }
                            HighResImageStore.saveFromBytes(appContext, currentUserId, note.stableId, imgBytes)
                        }
                    }
                }

                val pendingIds = freshNotes.filter { it.isSubstantive }.map { it.stableId }.toSet()
                recordAutoResumedIds(pendingIds)

                val written = repository.batchImportKeepNotes(freshNotes, pendingIds, thumbnailsByNoteId).getOrThrow()
                val dupSuffix = if (skippedCount > 0) " ($skippedCount duplicates skipped)" else ""
                if (pendingIds.isNotEmpty()) {
                    EnrichmentScheduler.enqueueKeepBatchEnrichment(appContext)
                    postFeedback("Imported $written Keep notes$dupSuffix! Enriching ${pendingIds.size} in background...", false)
                } else {
                    postFeedback("Imported $written Keep notes$dupSuffix!", false)
                }
            } catch (err: Exception) {
                postFeedback("Keep import failed: ${err.message ?: "invalid archive"}", true)
            } finally {
                _isImportingKeep.value = false
            }
        }
    }

    fun exportArchive(
        context: Context,
        outputUri: Uri,
        format: ArchiveExportFormat
    ) {
        if (_isExporting.value) return
        scope.launch {
            _isExporting.value = true
            try {
                val res = ArchiveExporter.exportToUri(
                    context = context,
                    outputUri = outputUri,
                    format = format,
                    items = currentItems(),
                    projects = currentProjects()
                )
                res.onSuccess { count ->
                    val label = if (format == ArchiveExportFormat.JSON) "JSON" else "Markdown"
                    postFeedback("Exported $count memories to $label.", false)
                }.onFailure { err ->
                    postFeedback("Export failed: ${err.message ?: "unable to write file"}", true)
                }
            } finally {
                _isExporting.value = false
            }
        }
    }

    fun deleteAccountAndAllData(
        user: FirebaseUser,
        onDeleted: () -> Unit,
        onRequiresRecentLogin: () -> Unit
    ) {
        if (_isDeletingAccount.value) return
        stopActiveChat()
        scope.launch {
            _isDeletingAccount.value = true
            try {
                clearPendingDeleteState()
                EnrichmentScheduler.cancelAllUserWork(appContext)
                repository.deleteAllUserData(user.uid).getOrThrow()
                semanticIndexManager.clearLocalCacheForUser()
                withContext(Dispatchers.IO) {
                    HighResImageStore.clearForUser(appContext, user.uid)
                    thumbnailDiskCache.clearForUser(appContext, user.uid)
                    ImageHelper.cleanupStaleCaptures(appContext, maxAgeMs = 0L)
                    VoiceMemoRecorder.cleanupStaleMemos(appContext, maxAgeMs = 0L)
                }
                themePreferences.clearAll()

                try {
                    user.delete().await()
                    onDeleted()
                } catch (_: FirebaseAuthRecentLoginRequiredException) {
                    postFeedback(
                        "All cloud & local data was deleted. Please sign in once more to complete account removal.",
                        true
                    )
                    onRequiresRecentLogin()
                }
            } catch (err: Exception) {
                Log.e(TAG, "Account deletion failed", err)
                postFeedback(
                    "Could not delete account: ${err.localizedMessage ?: "please try again"}",
                    true
                )
            } finally {
                _isDeletingAccount.value = false
            }
        }
    }
}
