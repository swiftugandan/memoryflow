package com.example.ui.coordinators

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.example.ai.EmergentTaxonomyEngine
import com.example.data.CaptureType
import com.example.data.DocumentExtractor
import com.example.data.EnrichmentStatus
import com.example.data.HighResImageStore
import com.example.data.ImageHelper
import com.example.data.MemoryItem
import com.example.data.MemoryRepository
import com.example.data.ProjectLens
import com.example.data.ProjectStatus
import com.example.data.SmartCategory
import com.example.data.ThumbnailDiskCache
import com.example.data.UrlMetadataExtractor
import com.example.data.VoiceMemoRecorder
import com.example.domain.InFlightEnrichmentRegistry
import com.example.domain.SingleEnrichmentOutcome
import com.example.domain.SingleEnrichmentRequest
import com.example.domain.SingleItemEnrichmentOrchestrator
import com.example.work.EnrichmentScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val CAPTURE_COORD_TAG = "CaptureCoordinator"

class CaptureCoordinator(
    private val appContext: Context,
    private val currentUserId: String,
    private val repository: MemoryRepository,
    private val enrichmentOrchestrator: SingleItemEnrichmentOrchestrator,
    private val scope: CoroutineScope,
    private val currentItems: () -> List<MemoryItem>,
    private val currentProjects: () -> List<ProjectLens>,
    private val currentSmartCategories: () -> List<SmartCategory>,
    private val autoRouteProjectsEnabled: () -> Boolean,
    private val vectorsSnapshot: () -> Map<String, FloatArray>,
    private val embedQuery: suspend (String) -> FloatArray?,
    private val postFeedback: (message: String, isError: Boolean) -> Unit,
    private val thumbnailDiskCache: ThumbnailDiskCache = ThumbnailDiskCache()
) {

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _enrichingItemIds = MutableStateFlow<Set<String>>(emptySet())
    val enrichingItemIds: StateFlow<Set<String>> = _enrichingItemIds.asStateFlow()

    fun captureLinkOrText(
        type: CaptureType,
        rawInput: String,
        userWhisper: String,
        onSaved: () -> Unit = {}
    ) {
        val cleaned = rawInput.trim()
        if (cleaned.isEmpty()) return

        scope.launch {
            _isCapturing.value = true
            val detectedUrl = UrlMetadataExtractor.extractFirstUrl(cleaned)
                ?: if (type == CaptureType.URL) "https://$cleaned" else null
            val resolvedType = if (detectedUrl != null && (type == CaptureType.URL || cleaned == detectedUrl)) {
                CaptureType.URL
            } else {
                CaptureType.TEXT
            }
            val domain = detectedUrl?.let { UrlMetadataExtractor.extractDomain(it) } ?: "Quick Note"
            val initialTitle = if (resolvedType == CaptureType.URL) domain else cleaned.lines().first().take(80)
            val cleanedWhisper = userWhisper.takeIf { it.isNotBlank() }

            val created = repository.createItem(
                type = resolvedType,
                title = initialTitle,
                rawUrl = detectedUrl,
                sourceDomain = domain,
                rawText = if (resolvedType == CaptureType.TEXT) cleaned else null,
                userWhisper = cleanedWhisper,
                initialSummary = "Silent Librarian is analyzing this capture...",
                status = EnrichmentStatus.PENDING
            )
            _isCapturing.value = false

            created.onSuccess { newId ->
                postFeedback("Saved! Enriching & bridging in background...", false)
                onSaved()
                val syntheticItem = MemoryItem(
                    id = newId,
                    userId = currentUserId,
                    type = resolvedType.value,
                    title = initialTitle,
                    rawUrl = detectedUrl,
                    sourceDomain = domain,
                    rawText = if (resolvedType == CaptureType.TEXT) cleaned else null,
                    userWhisper = cleanedWhisper,
                    enrichmentStatus = EnrichmentStatus.PENDING.value
                )
                launchItemEnrichment(item = syntheticItem, forceReEnrich = false)
            }.onFailure { err ->
                postFeedback(err.message ?: "Could not save capture.", true)
            }
        }
    }

    fun captureImage(
        context: Context,
        imageUri: Uri,
        userWhisper: String,
        sourceLabel: String = "Gallery",
        onSaved: () -> Unit = {}
    ) {
        scope.launch {
            _isCapturing.value = true
            val prepared = ImageHelper.loadAndPrepare(context, imageUri)
            if (prepared == null) {
                _isCapturing.value = false
                postFeedback("Unable to read that image.", true)
                return@launch
            }

            val defaultTitle = if (sourceLabel == "Camera") "Camera Capture" else "Visual Capture"
            val cleanedWhisper = userWhisper.takeIf { it.isNotBlank() }
            val initialTitle = userWhisper.trim().takeIf { it.isNotBlank() }?.take(80) ?: defaultTitle
            val created = repository.createItem(
                type = CaptureType.IMAGE,
                title = initialTitle,
                sourceDomain = sourceLabel,
                imageBase64Thumbnail = prepared.base64Thumbnail,
                userWhisper = cleanedWhisper,
                initialSummary = "Extracting OCR text, layout, and aesthetic vibe...",
                status = EnrichmentStatus.PENDING
            )
            _isCapturing.value = false

            created.onSuccess { newId ->
                HighResImageStore.saveFromUri(context, currentUserId, newId, imageUri)
                thumbnailDiskCache.putBase64Thumbnail(
                    context = appContext,
                    userId = currentUserId,
                    itemId = newId,
                    base64 = prepared.base64Thumbnail
                )
                ImageHelper.deleteTempCapture(context, imageUri.toString())
                postFeedback("Image saved! Analyzing visual details...", false)
                onSaved()
                val syntheticItem = MemoryItem(
                    id = newId,
                    userId = currentUserId,
                    type = CaptureType.IMAGE.value,
                    title = initialTitle,
                    sourceDomain = sourceLabel,
                    imageBase64Thumbnail = prepared.base64Thumbnail,
                    userWhisper = cleanedWhisper,
                    enrichmentStatus = EnrichmentStatus.PENDING.value
                )
                launchItemEnrichment(
                    item = syntheticItem,
                    bitmap = prepared.aiBitmap,
                    forceReEnrich = false
                )
            }.onFailure { err ->
                ImageHelper.deleteTempCapture(context, imageUri.toString())
                runCatching { prepared.aiBitmap.recycle() }
                postFeedback(err.message ?: "Could not save image.", true)
            }
        }
    }

    fun captureVoiceMemo(
        audioFile: File,
        userWhisper: String,
        onSaved: () -> Unit = {}
    ) {
        scope.launch {
            _isCapturing.value = true
            val audioBytes = VoiceMemoRecorder.readBoundedAudioBytes(appContext, audioFile)
            VoiceMemoRecorder.deleteConfinedMemo(appContext, audioFile)
            if (audioBytes == null) {
                _isCapturing.value = false
                postFeedback("Could not read voice memo (empty or over 4 MB).", true)
                return@launch
            }

            val cleanedWhisper = userWhisper.takeIf { it.isNotBlank() }
            val initialTitle = userWhisper.trim().takeIf { it.isNotBlank() }?.take(80) ?: "Voice Memo"
            val created = repository.createItem(
                type = CaptureType.AUDIO,
                title = initialTitle,
                sourceDomain = "Voice Memo",
                userWhisper = cleanedWhisper,
                initialSummary = "Transcribing audio and extracting key ideas...",
                status = EnrichmentStatus.PENDING
            )
            _isCapturing.value = false

            created.onSuccess { newId ->
                postFeedback("Voice memo saved! Transcribing & enriching...", false)
                onSaved()
                val syntheticItem = MemoryItem(
                    id = newId,
                    userId = currentUserId,
                    type = CaptureType.AUDIO.value,
                    title = initialTitle,
                    sourceDomain = "Voice Memo",
                    userWhisper = cleanedWhisper,
                    enrichmentStatus = EnrichmentStatus.PENDING.value
                )
                launchItemEnrichment(
                    item = syntheticItem,
                    audioBytes = audioBytes,
                    audioMimeType = "audio/mp4",
                    forceReEnrich = false
                )
            }.onFailure { err ->
                postFeedback(err.message ?: "Could not save voice memo.", true)
            }
        }
    }

    fun captureDocument(
        context: Context,
        documentUri: Uri,
        userWhisper: String,
        onSaved: () -> Unit = {}
    ) {
        scope.launch {
            _isCapturing.value = true
            val extracted = DocumentExtractor.extract(context, documentUri)
            if (extracted == null) {
                _isCapturing.value = false
                postFeedback("Could not read that document.", true)
                return@launch
            }

            val initialTitle = extracted.fileName
                .substringBeforeLast('.')
                .ifBlank { extracted.fileName }
                .take(80)
            val sourceDomain = if (extracted.isPdf) {
                "PDF (${extracted.pageCount}p)"
            } else {
                extracted.fileName.substringAfterLast('.', "Document").uppercase()
            }
            val cleanedWhisper = userWhisper.takeIf { it.isNotBlank() }

            val created = repository.createItem(
                type = CaptureType.DOCUMENT,
                title = initialTitle,
                sourceDomain = sourceDomain,
                rawText = extracted.extractedText,
                imageBase64Thumbnail = extracted.thumbnailBase64,
                userWhisper = cleanedWhisper,
                initialSummary = "Reading document and synthesizing key insights...",
                status = EnrichmentStatus.PENDING
            )
            _isCapturing.value = false

            created.onSuccess { newId ->
                if (extracted.isPdf && extracted.pdfPageBitmaps.isNotEmpty()) {
                    HighResImageStore.saveBitmap(
                        context = context,
                        userId = currentUserId,
                        itemId = newId,
                        bitmap = extracted.pdfPageBitmaps.first()
                    )
                }
                if (!extracted.thumbnailBase64.isNullOrBlank()) {
                    thumbnailDiskCache.putBase64Thumbnail(
                        context = appContext,
                        userId = currentUserId,
                        itemId = newId,
                        base64 = extracted.thumbnailBase64
                    )
                }
                postFeedback("Document saved! Analyzing content...", false)
                onSaved()
                val syntheticItem = MemoryItem(
                    id = newId,
                    userId = currentUserId,
                    type = CaptureType.DOCUMENT.value,
                    title = initialTitle,
                    sourceDomain = sourceDomain,
                    rawText = extracted.extractedText,
                    imageBase64Thumbnail = extracted.thumbnailBase64,
                    userWhisper = cleanedWhisper,
                    enrichmentStatus = EnrichmentStatus.PENDING.value
                )
                launchItemEnrichment(
                    item = syntheticItem,
                    bitmap = extracted.pdfPageBitmaps.firstOrNull(),
                    extraBitmaps = extracted.pdfPageBitmaps.drop(1),
                    forceReEnrich = false
                )
            }.onFailure { err ->
                extracted.recycleBitmaps()
                postFeedback(err.message ?: "Could not save document.", true)
            }
        }
    }

    fun resumePendingItemIfNotInFlight(item: MemoryItem) {
        if (item.id in _enrichingItemIds.value || InFlightEnrichmentRegistry.isInFlight(item.id)) {
            return
        }
        reEnrichItem(item, forceReEnrich = false)
    }

    fun reEnrichItem(item: MemoryItem, forceReEnrich: Boolean = true) {
        if (item.id in _enrichingItemIds.value || InFlightEnrichmentRegistry.isInFlight(item.id)) return
        scope.launch {
            val decodedBitmap = if (item.captureTypeEnum() == CaptureType.IMAGE ||
                item.captureTypeEnum() == CaptureType.DOCUMENT
            ) {
                withContext(Dispatchers.IO) {
                    val localFile = HighResImageStore.getExistingImageFile(appContext, currentUserId, item.id)
                    if (localFile != null) {
                        BitmapFactory.decodeFile(localFile.absolutePath)
                    } else {
                        val b64 = item.imageBase64Thumbnail?.takeIf { it.isNotBlank() }
                            ?: repository.fetchItemMediaThumbnail(item.id)
                        ImageHelper.decodeBase64ToBitmap(b64)
                    }
                }
            } else null

            launchItemEnrichment(
                item = item,
                bitmap = decodedBitmap,
                forceReEnrich = forceReEnrich
            )
        }
    }

    fun enrichPendingOrFailedItems() {
        val candidates = currentItems().filter { item ->
            (item.enrichmentStatusEnum() == EnrichmentStatus.PENDING ||
                item.enrichmentStatusEnum() == EnrichmentStatus.FAILED) &&
                item.id !in _enrichingItemIds.value &&
                !InFlightEnrichmentRegistry.isInFlight(item.id)
        }
        if (candidates.isEmpty()) {
            postFeedback("All saved memories are already enriched.", false)
            return
        }

        val keepCandidates = candidates.filter { it.captureTypeEnum() == CaptureType.KEEP }
        if (keepCandidates.isNotEmpty()) {
            EnrichmentScheduler.enqueueKeepBatchEnrichment(appContext)
            postFeedback("Background batch enrichment queued for ${keepCandidates.size} Keep notes.", false)
        }

        val singleTargets = candidates
            .filter { it.captureTypeEnum() != CaptureType.KEEP }
            .take(5)
        if (singleTargets.isNotEmpty()) {
            postFeedback("Enriching ${singleTargets.size} item(s) with Silent Librarian...", false)
            singleTargets.forEach { reEnrichItem(it, forceReEnrich = true) }
        }
    }

    fun updateWhisperAndReEnrich(item: MemoryItem, whisper: String) {
        scope.launch {
            repository.updateItemWhisper(item.id, whisper)
                .onSuccess {
                    postFeedback("Whisper updated. Re-bridging...", false)
                    reEnrichItem(
                        item = item.copy(userWhisper = whisper.trim().takeIf { it.isNotEmpty() }),
                        forceReEnrich = true
                    )
                }
                .onFailure {
                    postFeedback("Failed to update whisper.", true)
                }
        }
    }

    fun updateMemoryDetails(
        item: MemoryItem,
        newTitle: String,
        newRawText: String,
        newRawUrl: String,
        newWhisper: String,
        newConcepts: List<String>,
        onSaved: () -> Unit = {}
    ) {
        val cleanedUrl = newRawUrl.trim().takeIf { it.isNotEmpty() }
        val resolvedDomain = when {
            cleanedUrl != null -> UrlMetadataExtractor.extractDomain(cleanedUrl)
            else -> item.sourceDomain
        }
        scope.launch {
            repository.updateItemDetails(
                itemId = item.id,
                title = newTitle,
                rawText = newRawText.trim().takeIf { it.isNotEmpty() },
                rawUrl = cleanedUrl,
                sourceDomain = resolvedDomain,
                userWhisper = newWhisper.trim().takeIf { it.isNotEmpty() },
                concepts = newConcepts
            ).onSuccess {
                postFeedback("Memory updated & semantic index refreshing...", false)
                onSaved()
            }.onFailure { err ->
                postFeedback(err.message ?: "Could not save edits.", true)
            }
        }
    }

    private fun launchItemEnrichment(
        item: MemoryItem,
        bitmap: Bitmap? = null,
        extraBitmaps: List<Bitmap> = emptyList(),
        audioBytes: ByteArray? = null,
        audioMimeType: String = "audio/mp4",
        forceReEnrich: Boolean = false
    ) {
        scope.launch {
            _enrichingItemIds.update { it + item.id }
            try {
                val archive = currentItems()
                val existingItem = archive.firstOrNull { it.id == item.id } ?: item
                val archiveExcludingSelf = archive.filter { it.id != item.id }
                val categories = currentSmartCategories()
                val activeProjects = currentProjects().filter { it.statusEnum() != ProjectStatus.COMPLETED }

                val outcome = enrichmentOrchestrator.enrichAndClassify(
                    SingleEnrichmentRequest(
                        userId = currentUserId,
                        item = existingItem,
                        bitmap = bitmap,
                        extraBitmaps = extraBitmaps,
                        audioBytes = audioBytes,
                        audioMimeType = audioMimeType,
                        existingArchive = archiveExcludingSelf,
                        itemVectors = vectorsSnapshot(),
                        embedQuery = embedQuery,
                        smartCategories = categories,
                        activeProjects = activeProjects,
                        autoRouteProjects = autoRouteProjectsEnabled(),
                        fallbackUrlScrape = true,
                        forceReEnrich = forceReEnrich
                    )
                )

                when (outcome) {
                    is SingleEnrichmentOutcome.Enriched -> {
                        val totalSize = archiveExcludingSelf.size + 1
                        if (categories.size <= 1 && totalSize >= EmergentTaxonomyEngine.MIN_ITEMS_FOR_CLUSTERING) {
                            EnrichmentScheduler.enqueueAutoClassification(appContext, forceRecluster = false)
                        }
                    }

                    is SingleEnrichmentOutcome.Failed -> {
                        Log.e(CAPTURE_COORD_TAG, "Item enrichment failed for ${item.id}", outcome.error)
                        enrichmentOrchestrator.markItemFailed(
                            itemId = item.id,
                            title = existingItem.title,
                            rawText = existingItem.rawText,
                            userWhisper = existingItem.userWhisper,
                            fallbackMessage = "Saved in archive. Tap refresh to retry AI enrichment."
                        )
                    }

                    SingleEnrichmentOutcome.AlreadyInProgress,
                    SingleEnrichmentOutcome.AlreadyEnriched -> Unit
                }
            } catch (err: TimeoutCancellationException) {
                Log.e(CAPTURE_COORD_TAG, "Item enrichment timed out for ${item.id}", err)
                enrichmentOrchestrator.markItemFailed(
                    itemId = item.id,
                    title = item.title,
                    rawText = item.rawText,
                    userWhisper = item.userWhisper,
                    fallbackMessage = "Saved in archive. Tap refresh to retry AI enrichment."
                )
            } catch (err: CancellationException) {
                throw err
            } finally {
                runCatching { bitmap?.recycle() }
                extraBitmaps.forEach { runCatching { it.recycle() } }
                _enrichingItemIds.update { it - item.id }
            }
        }
    }
}
