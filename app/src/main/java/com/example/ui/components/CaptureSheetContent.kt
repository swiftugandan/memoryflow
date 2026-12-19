package com.example.ui.components

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.example.data.CaptureType
import com.example.data.ImageHelper
import com.example.data.UrlMetadataExtractor
import com.example.data.VoiceMemoRecorder
import com.example.ui.theme.LocalMemoryFlowColors
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

@Composable
fun CaptureSheetContent(
    initialMode: CaptureType = CaptureType.URL,
    initialText: String = "",
    initialImageUri: Uri? = null,
    initialImageUris: List<Uri> = emptyList(),
    isSaving: Boolean = false,
    onDismiss: () -> Unit,
    onSaveLinkOrText: (mode: CaptureType, rawInput: String, whisper: String) -> Unit,
    onSaveImage: (imageUri: Uri, whisper: String, sourceLabel: String) -> Unit,
    onSaveImages: ((imageUris: List<Uri>, whisper: String, sourceLabel: String) -> Unit)? = null,
    onSaveVoiceMemo: ((audioFile: File, whisper: String) -> Unit)? = null,
    onSaveDocument: ((documentUri: Uri, whisper: String) -> Unit)? = null
) {
    val context = LocalContext.current
    val extColors = LocalMemoryFlowColors.current
    val startingUris = remember(initialImageUri, initialImageUris) {
        when {
            initialImageUris.isNotEmpty() -> initialImageUris.take(10)
            initialImageUri != null -> listOf(initialImageUri)
            else -> emptyList()
        }
    }

    var mode by remember(initialMode) { mutableStateOf(initialMode) }
    var rawInput by remember(initialText) { mutableStateOf(initialText) }
    var selectedImageUriStrings by rememberSaveable(startingUris) {
        mutableStateOf(startingUris.map { it.toString() })
    }
    var pendingCameraUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var imageSourceLabel by rememberSaveable {
        mutableStateOf(if (startingUris.size > 1) "Shared Images" else "Gallery")
    }
    var cameraPermissionDenied by remember { mutableStateOf(false) }

    // Voice memo state
    val voiceRecorder = remember(context) { VoiceMemoRecorder(context) }
    var isRecordingAudio by remember { mutableStateOf(false) }
    var recordedAudioFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var recordingSeconds by remember { mutableIntStateOf(0) }
    var liveAmplitude by remember { mutableFloatStateOf(0.12f) }
    var micPermissionDenied by remember { mutableStateOf(false) }

    // Document picker state
    var selectedDocumentUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedDocumentName by rememberSaveable { mutableStateOf<String?>(null) }

    var whisper by rememberSaveable { mutableStateOf("") }

    val selectedImageUris = remember(selectedImageUriStrings) {
        selectedImageUriStrings.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
    }
    val selectedDocumentUri = remember(selectedDocumentUriString) {
        selectedDocumentUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }
    val recordedAudioFile = remember(recordedAudioFilePath) {
        recordedAudioFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
    }

    DisposableEffect(voiceRecorder) {
        onDispose {
            if (isRecordingAudio) {
                voiceRecorder.cancel()
            }
        }
    }

    LaunchedEffect(isRecordingAudio) {
        if (!isRecordingAudio) return@LaunchedEffect
        val startTime = System.currentTimeMillis()
        while (isRecordingAudio) {
            val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000L).toInt()
            recordingSeconds = elapsedSec
            liveAmplitude = voiceRecorder.currentAmplitudeNormalized()
            if (elapsedSec >= VoiceMemoRecorder.MAX_DURATION_MS / 1000) {
                val finished = voiceRecorder.stop()
                isRecordingAudio = false
                recordedAudioFilePath = finished?.absolutePath
                break
            }
            delay(180L)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedImageUriStrings = listOf(uri.toString())
            imageSourceLabel = "Gallery"
            cameraPermissionDenied = false
            mode = CaptureType.IMAGE
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val captured = pendingCameraUriString
        pendingCameraUriString = null
        if (success && captured != null) {
            selectedImageUriStrings = listOf(captured)
            imageSourceLabel = "Camera"
            cameraPermissionDenied = false
            mode = CaptureType.IMAGE
        }
    }

    fun launchCameraCapture() {
        val photoUri = runCatching { ImageHelper.createTempCameraImageUri(context) }
            .onFailure {
                Toast.makeText(
                    context,
                    "Unable to prepare camera capture.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .getOrNull() ?: return

        pendingCameraUriString = photoUri.toString()
        runCatching { takePictureLauncher.launch(photoUri) }
            .onFailure {
                pendingCameraUriString = null
                Toast.makeText(
                    context,
                    "Camera is not available on this device.",
                    Toast.LENGTH_SHORT
                ).show()
            }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            cameraPermissionDenied = false
            launchCameraCapture()
        } else {
            cameraPermissionDenied = true
        }
    }

    fun requestCameraAndCapture() {
        mode = CaptureType.IMAGE
        val hasCameraPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCameraPermission) {
            cameraPermissionDenied = false
            launchCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun startVoiceRecording() {
        recordedAudioFile?.let { VoiceMemoRecorder.deleteConfinedMemo(context, it) }
        recordedAudioFilePath = null
        recordingSeconds = 0
        voiceRecorder.start()
            .onSuccess {
                micPermissionDenied = false
                isRecordingAudio = true
            }
            .onFailure {
                isRecordingAudio = false
                Toast.makeText(
                    context,
                    "Could not start microphone recording.",
                    Toast.LENGTH_SHORT
                ).show()
            }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            micPermissionDenied = false
            startVoiceRecording()
        } else {
            micPermissionDenied = true
        }
    }

    fun requestMicAndRecord() {
        mode = CaptureType.AUDIO
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            micPermissionDenied = false
            startVoiceRecording()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            selectedDocumentUriString = uri.toString()
            selectedDocumentName = resolveDocumentDisplayName(context, uri)
            mode = CaptureType.DOCUMENT
        }
    }

    val voiceWhisperLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrBlank()) {
                whisper = if (whisper.isBlank()) spoken else "$whisper $spoken"
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BrandInfinityEmblem(size = 28.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Save to MemoryFlow",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        if (isRecordingAudio) {
                            voiceRecorder.cancel()
                            isRecordingAudio = false
                        }
                        onDismiss()
                    },
                    modifier = Modifier.testTag("capture_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close capture sheet"
                    )
                }
            }

            // Mode selector row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CaptureModeChip(
                    label = "Camera",
                    selected = mode == CaptureType.IMAGE && imageSourceLabel == "Camera",
                    icon = Icons.Outlined.PhotoCamera,
                    tag = "capture_mode_camera",
                    onClick = { requestCameraAndCapture() }
                )
                CaptureModeChip(
                    label = "Gallery",
                    selected = mode == CaptureType.IMAGE && imageSourceLabel != "Camera",
                    icon = Icons.Outlined.Image,
                    tag = "capture_mode_image",
                    onClick = {
                        mode = CaptureType.IMAGE
                        imageSourceLabel = "Gallery"
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                )
                CaptureModeChip(
                    label = "Link",
                    selected = mode == CaptureType.URL,
                    icon = Icons.Outlined.Link,
                    tag = "capture_mode_link",
                    onClick = { mode = CaptureType.URL }
                )
                CaptureModeChip(
                    label = "Text",
                    selected = mode == CaptureType.TEXT,
                    icon = Icons.Outlined.Description,
                    tag = "capture_mode_text",
                    onClick = { mode = CaptureType.TEXT }
                )
                if (onSaveVoiceMemo != null) {
                    CaptureModeChip(
                        label = "Voice",
                        selected = mode == CaptureType.AUDIO,
                        icon = Icons.Outlined.GraphicEq,
                        tag = "capture_mode_voice",
                        onClick = { mode = CaptureType.AUDIO }
                    )
                }
                if (onSaveDocument != null) {
                    CaptureModeChip(
                        label = "Doc",
                        selected = mode == CaptureType.DOCUMENT,
                        icon = Icons.Outlined.PictureAsPdf,
                        tag = "capture_mode_document",
                        onClick = {
                            mode = CaptureType.DOCUMENT
                            if (selectedDocumentUri == null) {
                                documentPickerLauncher.launch(
                                    arrayOf("application/pdf", "text/plain", "text/markdown", "text/csv", "text/*")
                                )
                            }
                        }
                    )
                }
            }

            // Capture payload input or preview
            when (mode) {
                CaptureType.IMAGE -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (selectedImageUris.size > 1) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = extColors.softSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("capture_multi_image_strip")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "${selectedImageUris.size} images ready to save",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        itemsIndexed(selectedImageUris) { idx, uri ->
                                            Box(
                                                modifier = Modifier
                                                    .size(116.dp)
                                                    .clip(RoundedCornerShape(14.dp))
                                            ) {
                                                AsyncImage(
                                                    model = uri,
                                                    contentDescription = "Shared image ${idx + 1}",
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.matchParentSize()
                                                )
                                                IconButton(
                                                    onClick = {
                                                        selectedImageUriStrings = selectedImageUriStrings
                                                            .filterIndexed { i, _ -> i != idx }
                                                    },
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .testTag("capture_remove_multi_image_$idx")
                                                ) {
                                                    Surface(
                                                        shape = CircleShape,
                                                        color = Color.Black.copy(alpha = 0.65f),
                                                        modifier = Modifier.size(26.dp)
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            Icon(
                                                                imageVector = Icons.Outlined.Close,
                                                                contentDescription = "Remove image ${idx + 1}",
                                                                tint = Color.White,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            val singleUri = selectedImageUris.firstOrNull()
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = extColors.softSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("capture_pick_image_card")
                            ) {
                                if (singleUri != null) {
                                    Box {
                                        AsyncImage(
                                            model = singleUri,
                                            contentDescription = "Captured or selected photo",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(176.dp)
                                        )
                                        Surface(
                                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(10.dp)
                                        ) {
                                            Text(
                                                text = if (imageSourceLabel == "Camera") "Camera photo" else "Gallery photo",
                                                style = MaterialTheme.typography.labelMedium,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                } else {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.PhotoCamera,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(32.dp)
                                        )
                                        Text(
                                            text = "Snap a photo or pick an image",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = "AI extracts OCR text, book pages, sketches & visual vibe",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilledTonalButton(
                                onClick = { requestCameraAndCapture() },
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("capture_take_photo_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PhotoCamera,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (selectedImageUris.isNotEmpty()) "Retake" else "Take Photo")
                            }
                            OutlinedButton(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("capture_choose_gallery_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Image,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Gallery")
                            }
                        }

                        if (cameraPermissionDenied) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Camera permission is needed to snap photos directly. Allow camera access or choose an image from Gallery.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }

                CaptureType.AUDIO -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = extColors.softSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("capture_voice_card")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = formatElapsedTime(recordingSeconds),
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = if (isRecordingAudio) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                )
                                if (isRecordingAudio) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        val multipliers = listOf(0.45f, 0.78f, 1.0f, 0.85f, 0.62f, 0.92f, 0.55f)
                                        multipliers.forEach { mult ->
                                            val barH = (10f + 24f * liveAmplitude * mult).dp
                                            Box(
                                                modifier = Modifier
                                                    .width(6.dp)
                                                    .height(barH)
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(MaterialTheme.colorScheme.primary)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "Recording voice memo (max 3 min)...",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else if (recordedAudioFile != null) {
                                    Text(
                                        text = "Voice memo ready (${formatElapsedTime(recordingSeconds)})",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Gemini will transcribe your note, extract takeaways, and bridge it to your archive.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    Text(
                                        text = "Record a quick voice memo",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        text = "Speak ideas naturally — MemoryFlow transcribes and synthesizes them automatically.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (isRecordingAudio) {
                                        Button(
                                            onClick = {
                                                val file = voiceRecorder.stop()
                                                isRecordingAudio = false
                                                recordedAudioFilePath = file?.absolutePath
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.error,
                                                contentColor = MaterialTheme.colorScheme.onError
                                            ),
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("capture_voice_stop_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Stop,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Stop Recording")
                                        }
                                    } else {
                                        FilledTonalButton(
                                            onClick = { requestMicAndRecord() },
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("capture_voice_record_button")
                                        ) {
                                            Icon(
                                                imageVector = if (recordedAudioFile != null) Icons.Outlined.Refresh else Icons.Outlined.Mic,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(if (recordedAudioFile != null) "Record Again" else "Start Recording")
                                        }
                                    }
                                }
                            }
                        }

                        if (micPermissionDenied) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Microphone permission is required to record voice memos. Allow microphone access in Settings to continue.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }

                CaptureType.DOCUMENT -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = extColors.softSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("capture_document_card")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PictureAsPdf,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(34.dp)
                                )
                                Text(
                                    text = selectedDocumentName ?: "Import PDF, Markdown, or Text File",
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (selectedDocumentUri != null) {
                                        "Ready to synthesize key takeaways & archive bridges"
                                    } else {
                                        "Reads PDF pages natively or imports .md / .txt files with zero extra permissions"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        FilledTonalButton(
                            onClick = {
                                documentPickerLauncher.launch(
                                    arrayOf("application/pdf", "text/plain", "text/markdown", "text/csv", "text/*")
                                )
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("capture_choose_document_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PictureAsPdf,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(if (selectedDocumentUri != null) "Choose Different Document" else "Choose Document")
                        }
                    }
                }

                else -> {
                    val detectedDomain = remember(rawInput) {
                        UrlMetadataExtractor.extractFirstUrl(rawInput)?.let { UrlMetadataExtractor.extractDomain(it) }
                    }
                    OutlinedTextField(
                        value = rawInput,
                        onValueChange = { rawInput = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("capture_content_input"),
                        placeholder = {
                            Text(
                                if (mode == CaptureType.URL) {
                                    "Paste any article, YouTube, or inspiration link..."
                                } else {
                                    "Drop a quote, spark, or messy thought..."
                                }
                            )
                        },
                        supportingText = if (detectedDomain != null) {
                            {
                                Text(
                                    text = "Source: $detectedDomain",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else null,
                        minLines = if (mode == CaptureType.TEXT) 3 else 1,
                        maxLines = 5,
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = extColors.softSurface,
                            unfocusedContainerColor = extColors.softSurface
                        )
                    )
                }
            }

            // The "Why" Whisper input + Voice dictation mic
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(extColors.softSurface)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(18.dp)
                    )
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lightbulb,
                    contentDescription = null,
                    tint = extColors.amberAccent,
                    modifier = Modifier.padding(start = 10.dp).size(22.dp)
                )
                OutlinedTextField(
                    value = whisper,
                    onValueChange = { whisper = it },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("capture_whisper_input"),
                    placeholder = {
                        Text(
                            text = "Why save this? (e.g. love this palette...)",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent
                    )
                )
                IconButton(
                    onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(
                                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                            )
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Whisper why you saved this...")
                        }
                        runCatching { voiceWhisperLauncher.launch(intent) }
                            .onFailure {
                                Toast.makeText(
                                    context,
                                    "Voice dictation is not available on this device.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                    },
                    modifier = Modifier.testTag("capture_voice_whisper_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Mic,
                            contentDescription = "Speak your Why whisper",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Primary Save button
            val canSave = when (mode) {
                CaptureType.IMAGE -> selectedImageUris.isNotEmpty()
                CaptureType.AUDIO -> !isRecordingAudio && recordedAudioFile != null && onSaveVoiceMemo != null
                CaptureType.DOCUMENT -> selectedDocumentUri != null && onSaveDocument != null
                else -> rawInput.isNotBlank()
            } && !isSaving

            Button(
                onClick = {
                    when (mode) {
                        CaptureType.IMAGE -> {
                            if (selectedImageUris.size > 1 && onSaveImages != null) {
                                onSaveImages(selectedImageUris, whisper, imageSourceLabel)
                            } else {
                                selectedImageUris.firstOrNull()?.let { onSaveImage(it, whisper, imageSourceLabel) }
                            }
                        }
                        CaptureType.AUDIO -> {
                            recordedAudioFile?.let { file ->
                                recordedAudioFilePath = null
                                onSaveVoiceMemo?.invoke(file, whisper)
                            }
                        }
                        CaptureType.DOCUMENT -> {
                            selectedDocumentUri?.let { uri ->
                                onSaveDocument?.invoke(uri, whisper)
                            }
                        }
                        else -> onSaveLinkOrText(mode, rawInput, whisper)
                    }
                },
                enabled = canSave,
                shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("capture_save_button")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(
                        text = if (mode == CaptureType.IMAGE && selectedImageUris.size > 1) {
                            "Save ${selectedImageUris.size} Images"
                        } else {
                            "Save"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }
    }
}

private fun formatElapsedTime(totalSeconds: Int): String {
    val mins = totalSeconds / 60
    val secs = totalSeconds % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

private fun resolveDocumentDisplayName(context: android.content.Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)?.trim()
                    if (!name.isNullOrEmpty()) return name
                }
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "Selected Document"
}

@Composable
private fun CaptureModeChip(
    label: String,
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tag: String,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
        },
        shape = RoundedCornerShape(14.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        modifier = Modifier.testTag(tag)
    )
}
