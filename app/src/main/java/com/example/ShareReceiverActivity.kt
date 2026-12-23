package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.auth.authStateFlow
import com.example.auth.onGoogleSignInClicked
import com.example.core.configureAppCheck
import com.example.data.CaptureType
import com.example.app.appContainer
import com.example.data.DocumentExtractor
import com.example.data.EnrichmentStatus
import com.example.data.HighResImageStore
import com.example.data.ImageHelper
import com.example.data.MemoryRepository
import com.example.data.UrlMetadataExtractor
import com.example.data.VoiceMemoRecorder
import com.example.ui.components.CaptureSheetContent
import com.example.ui.theme.MemoryFlowTheme
import com.example.ui.theme.ThemeMode
import com.example.work.EnrichmentScheduler
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

class ShareReceiverActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configureAppCheck(this, intent)
        enableEdgeToEdge()

        val sharedText = extractSharedText(intent)
        val sharedImageUris = extractSharedImageUris(intent)
        val sharedAudioUri = extractSharedAudioUri(intent)
        val sharedDocumentUri = extractSharedDocumentUri(intent, sharedText)
        val sharedAudioMime = intent?.type?.takeIf { it.startsWith("audio/") } ?: "audio/mp4"

        val initialMode = when {
            sharedImageUris.isNotEmpty() -> CaptureType.IMAGE
            UrlMetadataExtractor.extractFirstUrl(sharedText) != null -> CaptureType.URL
            else -> CaptureType.TEXT
        }

        val container = applicationContext.appContainer
        val themePrefs = container.themePreferences
        val repository = container.memoryRepository

        setContent {
            val themeMode by themePrefs.themeModeFlow.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val currentUser by Firebase.auth.authStateFlow().collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

            MemoryFlowTheme(themeMode = themeMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { finish() }
                        ),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 600.dp)
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                    ) {
                        val activeUser = currentUser
                        val activeFileUri = sharedAudioUri ?: sharedDocumentUri
                        if (activeUser == null) {
                            ShareSignInPrompt(onCancel = { finish() })
                        } else if (activeFileUri != null) {
                            var isSaving by remember { mutableStateOf(false) }
                            val uiScope = rememberCoroutineScope()
                            val isAudio = sharedAudioUri != null
                            val displayName = remember(activeFileUri) {
                                resolveDisplayName(activeFileUri, isAudio)
                            }

                            SharedFileQuickCaptureSheet(
                                isAudio = isAudio,
                                fileName = displayName,
                                isSaving = isSaving,
                                onDismiss = { finish() },
                                onSave = { whisper ->
                                    isSaving = true
                                    uiScope.launch {
                                        val saved = if (isAudio) {
                                            saveAudioAndScheduleEnrichment(
                                                repository = repository,
                                                uri = activeFileUri,
                                                mimeType = sharedAudioMime,
                                                displayName = displayName,
                                                whisper = whisper
                                            )
                                        } else {
                                            saveDocumentAndScheduleEnrichment(
                                                repository = repository,
                                                userId = activeUser.uid,
                                                uri = activeFileUri,
                                                whisper = whisper
                                            )
                                        }
                                        isSaving = false
                                        saved.onSuccess {
                                            val toastRes = if (isAudio) {
                                                R.string.share_audio_saved_toast
                                            } else {
                                                R.string.share_document_saved_toast
                                            }
                                            Toast.makeText(
                                                applicationContext,
                                                getString(toastRes),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            finish()
                                        }.onFailure { err ->
                                            Toast.makeText(
                                                applicationContext,
                                                err.message ?: getString(R.string.share_file_error_toast),
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                }
                            )
                        } else {
                            var isSaving by remember { mutableStateOf(false) }
                            val uiScope = rememberCoroutineScope()

                            CaptureSheetContent(
                                initialMode = initialMode,
                                initialText = sharedText,
                                initialImageUri = sharedImageUris.firstOrNull(),
                                initialImageUris = sharedImageUris,
                                isSaving = isSaving,
                                onDismiss = { finish() },
                                onSaveLinkOrText = { mode, rawInput, whisper ->
                                    isSaving = true
                                    uiScope.launch {
                                        val saved = saveLinkOrTextAndScheduleEnrichment(
                                            repository = repository,
                                            mode = mode,
                                            rawInput = rawInput,
                                            whisper = whisper
                                        )
                                        isSaving = false
                                        saved.onSuccess {
                                            Toast.makeText(
                                                applicationContext,
                                                "Saved to MemoryFlow",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            finish()
                                        }.onFailure { err ->
                                            Toast.makeText(
                                                applicationContext,
                                                err.message ?: "Could not save capture. Please try again.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                },
                                onSaveImage = { uri, whisper, sourceLabel ->
                                    isSaving = true
                                    uiScope.launch {
                                        val saved = saveImageAndScheduleEnrichment(
                                            repository = repository,
                                            userId = activeUser.uid,
                                            uri = uri,
                                            whisper = whisper,
                                            sourceLabel = if (sourceLabel == "Camera") "Camera" else "Shared Image"
                                        )
                                        isSaving = false
                                        saved.onSuccess {
                                            Toast.makeText(
                                                applicationContext,
                                                "Image saved to MemoryFlow",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            finish()
                                        }.onFailure { err ->
                                            Toast.makeText(
                                                applicationContext,
                                                err.message ?: "Could not read or save that image.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                },
                                onSaveImages = { uris, whisper, sourceLabel ->
                                    isSaving = true
                                    uiScope.launch {
                                        var savedCount = 0
                                        uris.take(MAX_SHARED_IMAGES).forEach { uri ->
                                            val res = saveImageAndScheduleEnrichment(
                                                repository = repository,
                                                userId = activeUser.uid,
                                                uri = uri,
                                                whisper = whisper,
                                                sourceLabel = if (sourceLabel == "Camera") "Camera" else "Shared Images"
                                            )
                                            if (res.isSuccess) savedCount++
                                        }
                                        isSaving = false
                                        if (savedCount > 0) {
                                            Toast.makeText(
                                                applicationContext,
                                                "Saved $savedCount image(s) to MemoryFlow",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            finish()
                                        } else {
                                            Toast.makeText(
                                                applicationContext,
                                                "Could not read or save those images.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    private suspend fun saveLinkOrTextAndScheduleEnrichment(
        repository: MemoryRepository,
        mode: CaptureType,
        rawInput: String,
        whisper: String
    ): Result<String> {
        val cleaned = rawInput.trim()
        if (cleaned.isEmpty()) return Result.failure(IllegalArgumentException("Nothing to save."))
        val url = UrlMetadataExtractor.extractFirstUrl(cleaned)
            ?: if (mode == CaptureType.URL) "https://$cleaned" else null
        val type = if (url != null && (mode == CaptureType.URL || cleaned == url)) CaptureType.URL else CaptureType.TEXT
        val domain = url?.let { UrlMetadataExtractor.extractDomain(it) } ?: "Shared Note"
        val initialTitle = if (type == CaptureType.URL) domain else cleaned.lines().first().take(80)

        val result = repository.createItem(
            type = type,
            title = initialTitle,
            rawUrl = url,
            sourceDomain = domain,
            rawText = if (type == CaptureType.TEXT) cleaned else null,
            userWhisper = whisper.takeIf { it.isNotBlank() },
            initialSummary = "Enriching shared item in background...",
            status = EnrichmentStatus.PENDING
        )

        result.getOrNull()?.let { itemId ->
            EnrichmentScheduler.enqueueItemEnrichment(
                context = applicationContext,
                itemId = itemId
            )
        }
        return result
    }

    private suspend fun saveImageAndScheduleEnrichment(
        repository: MemoryRepository,
        userId: String,
        uri: Uri,
        whisper: String,
        sourceLabel: String = "Shared Image"
    ): Result<String> {
        val prepared = ImageHelper.loadAndPrepare(applicationContext, uri)
            ?: return Result.failure(IllegalStateException("Could not decode the shared image."))
        val tempAiImagePath = ImageHelper.saveTempAiImage(applicationContext, prepared.aiBitmap)
        runCatching { prepared.aiBitmap.recycle() }

        val defaultTitle = if (sourceLabel == "Camera") "Camera Capture" else "Shared Image"
        val title = whisper.trim().takeIf { it.isNotBlank() }?.take(80) ?: defaultTitle
        val result = repository.createItem(
            type = CaptureType.IMAGE,
            title = title,
            sourceDomain = sourceLabel,
            imageBase64Thumbnail = prepared.base64Thumbnail,
            userWhisper = whisper.takeIf { it.isNotBlank() },
            initialSummary = "Analyzing screenshot & extracting text...",
            status = EnrichmentStatus.PENDING
        )
        val itemId = result.getOrNull()
        if (itemId != null) {
            HighResImageStore.saveFromUri(applicationContext, userId, itemId, uri)
            applicationContext.appContainer.thumbnailDiskCache.putBase64Thumbnail(
                context = applicationContext,
                userId = userId,
                itemId = itemId,
                base64 = prepared.base64Thumbnail
            )
            ImageHelper.deleteTempCapture(applicationContext, uri.toString())
            EnrichmentScheduler.enqueueItemEnrichment(
                context = applicationContext,
                itemId = itemId,
                tempImagePath = tempAiImagePath
            )
        } else {
            ImageHelper.deleteTempCapture(applicationContext, uri.toString())
            ImageHelper.deleteTempCapture(applicationContext, tempAiImagePath)
        }
        return result
    }

    private suspend fun saveDocumentAndScheduleEnrichment(
        repository: MemoryRepository,
        userId: String,
        uri: Uri,
        whisper: String
    ): Result<String> {
        val extracted = DocumentExtractor.extract(applicationContext, uri)
            ?: return Result.failure(IllegalStateException("Could not read that shared document."))
        val tempPdfImagePath = extracted.pdfPageBitmaps.firstOrNull()?.let { firstPage ->
            ImageHelper.saveTempAiImage(applicationContext, firstPage)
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

        val result = repository.createItem(
            type = CaptureType.DOCUMENT,
            title = initialTitle,
            sourceDomain = sourceDomain,
            rawText = extracted.extractedText,
            imageBase64Thumbnail = extracted.thumbnailBase64,
            userWhisper = whisper.takeIf { it.isNotBlank() },
            initialSummary = "Reading shared document in background...",
            status = EnrichmentStatus.PENDING
        )
        val itemId = result.getOrNull()
        if (itemId != null) {
            if (extracted.isPdf && extracted.pdfPageBitmaps.isNotEmpty()) {
                HighResImageStore.saveBitmap(
                    context = applicationContext,
                    userId = userId,
                    itemId = itemId,
                    bitmap = extracted.pdfPageBitmaps.first()
                )
            }
            if (!extracted.thumbnailBase64.isNullOrBlank()) {
                applicationContext.appContainer.thumbnailDiskCache.putBase64Thumbnail(
                    context = applicationContext,
                    userId = userId,
                    itemId = itemId,
                    base64 = extracted.thumbnailBase64
                )
            }
            extracted.recycleBitmaps()
            EnrichmentScheduler.enqueueItemEnrichment(
                context = applicationContext,
                itemId = itemId,
                tempImagePath = tempPdfImagePath
            )
        } else {
            extracted.recycleBitmaps()
            ImageHelper.deleteTempCapture(applicationContext, tempPdfImagePath)
        }
        return result
    }

    private suspend fun saveAudioAndScheduleEnrichment(
        repository: MemoryRepository,
        uri: Uri,
        mimeType: String,
        displayName: String,
        whisper: String
    ): Result<String> {
        val confinedAudio = VoiceMemoRecorder.copyUriToConfinedMemo(applicationContext, uri)
            ?: return Result.failure(IllegalStateException("Audio file is empty or exceeds the 4 MB limit."))

        val initialTitle = whisper.trim().takeIf { it.isNotBlank() }?.take(80)
            ?: displayName.substringBeforeLast('.').ifBlank { "Shared Audio" }.take(80)

        val result = repository.createItem(
            type = CaptureType.AUDIO,
            title = initialTitle,
            sourceDomain = "Shared Audio",
            userWhisper = whisper.takeIf { it.isNotBlank() },
            initialSummary = "Transcribing shared audio in background...",
            status = EnrichmentStatus.PENDING
        )
        val itemId = result.getOrNull()
        if (itemId != null) {
            EnrichmentScheduler.enqueueItemEnrichment(
                context = applicationContext,
                itemId = itemId,
                tempAudioPath = confinedAudio.absolutePath,
                tempAudioMime = mimeType
            )
        } else {
            VoiceMemoRecorder.deleteConfinedMemo(applicationContext, confinedAudio)
        }
        return result
    }

    private fun extractStreamUri(intent: Intent?): Uri? {
        if (intent?.action != Intent.ACTION_SEND) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }

    private fun extractSharedText(intent: Intent?): String {
        if (intent?.action != Intent.ACTION_SEND) return ""
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
        val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
        return when {
            text.isNotEmpty() && subject.isNotEmpty() && !text.contains(subject) -> "$subject\n$text"
            text.isNotEmpty() -> text
            else -> subject
        }
    }

    private fun extractSharedAudioUri(intent: Intent?): Uri? {
        if (intent?.action != Intent.ACTION_SEND) return null
        if (intent.type?.startsWith("audio/") != true) return null
        return extractStreamUri(intent)
    }

    private fun extractSharedDocumentUri(intent: Intent?, sharedText: String): Uri? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val mime = intent.type.orEmpty().lowercase()
        val streamUri = extractStreamUri(intent) ?: return null
        if (mime == "application/pdf") return streamUri
        if (mime.startsWith("text/") && sharedText.isBlank()) return streamUri
        return null
    }

    private fun extractSharedImageUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        if (intent.type?.startsWith("image/") != true) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(extractStreamUri(intent))
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list?.filterNotNull()?.take(MAX_SHARED_IMAGES).orEmpty()
            }
            else -> emptyList()
        }
    }

    private fun resolveDisplayName(uri: Uri, isAudio: Boolean): String {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)?.trim()
                        if (!name.isNullOrEmpty()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: if (isAudio) "Shared Audio" else "Shared Document"
    }

    companion object {
        private const val MAX_SHARED_IMAGES = 10
    }
}

@Composable
private fun SharedFileQuickCaptureSheet(
    isAudio: Boolean,
    fileName: String,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (whisper: String) -> Unit
) {
    var whisper by remember { mutableStateOf("") }

    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .testTag("shared_file_capture_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isAudio) Icons.Outlined.Mic else Icons.Outlined.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (isAudio) R.string.share_audio_title else R.string.share_document_title
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            OutlinedTextField(
                value = whisper,
                onValueChange = { whisper = it },
                label = { Text(stringResource(R.string.share_whisper_label)) },
                placeholder = { Text(stringResource(R.string.share_whisper_hint)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shared_file_whisper_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDismiss,
                    enabled = !isSaving,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("shared_file_cancel_button")
                ) {
                    Text(stringResource(R.string.action_close))
                }
                Button(
                    onClick = { onSave(whisper) },
                    enabled = !isSaving,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = 48.dp)
                        .testTag("shared_file_save_button")
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text(stringResource(R.string.action_save_to_memoryflow))
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareSignInPrompt(onCancel: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Sign in to save to MemoryFlow",
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Connect your Google account to capture and enrich links, documents, audio, or screenshots from any app.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (errorMsg != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = errorMsg.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    errorMsg = null
                    onGoogleSignInClicked(
                        context = context,
                        credentialManager = credentialManager,
                        onAuthSuccess = {},
                        onAuthError = { errorMsg = it },
                        scope = scope
                    )
                },
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
            ) {
                Text("Sign in with Google")
            }
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Cancel")
            }
        }
    }
}
