package com.example.ui.components

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.CaptureType
import com.example.data.ImageHelper
import com.example.data.VoiceMemoRecorder
import com.example.ui.components.capture.CaptureDocumentPanel
import com.example.ui.components.capture.CaptureImagePanel
import com.example.ui.components.capture.CaptureModeSelectorRow
import com.example.ui.components.capture.CapturePrimarySaveButton
import com.example.ui.components.capture.CaptureTextOrLinkPanel
import com.example.ui.components.capture.CaptureVoiceRecorderPanel
import com.example.ui.components.capture.CaptureWhyWhisperRow
import com.example.ui.components.capture.resolveDocumentDisplayName
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun CaptureSheetContent(
    initialMode: CaptureType = CaptureType.URL,
    initialText: String = "",
    initialImageUri: Uri? = null,
    initialImageUris: List<Uri> = emptyList(),
    isSaving: Boolean = false,
    embeddedInModalSheet: Boolean = false,
    onDismiss: () -> Unit,
    onSaveLinkOrText: (mode: CaptureType, rawInput: String, whisper: String) -> Unit,
    onSaveImage: (imageUri: Uri, whisper: String, sourceLabel: String) -> Unit,
    onSaveImages: ((imageUris: List<Uri>, whisper: String, sourceLabel: String) -> Unit)? = null,
    onSaveVoiceMemo: ((audioFile: File, whisper: String) -> Unit)? = null,
    onSaveDocument: ((documentUri: Uri, whisper: String) -> Unit)? = null
) {
    val context = LocalContext.current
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

    val voiceRecorder = remember(context) { VoiceMemoRecorder(context) }
    var isRecordingAudio by remember { mutableStateOf(false) }
    var recordedAudioFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var recordingSeconds by remember { mutableIntStateOf(0) }
    var liveAmplitude by remember { mutableFloatStateOf(0.12f) }
    var micPermissionDenied by remember { mutableStateOf(false) }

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
        onDispose { if (isRecordingAudio) voiceRecorder.cancel() }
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
            .onFailure { Toast.makeText(context, "Unable to prepare camera capture.", Toast.LENGTH_SHORT).show() }
            .getOrNull() ?: return
        pendingCameraUriString = photoUri.toString()
        runCatching { takePictureLauncher.launch(photoUri) }
            .onFailure {
                pendingCameraUriString = null
                Toast.makeText(context, "Camera is not available on this device.", Toast.LENGTH_SHORT).show()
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
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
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
                Toast.makeText(context, "Could not start microphone recording.", Toast.LENGTH_SHORT).show()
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
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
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

    val sheetBody: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .let { if (embeddedInModalSheet) it else it.navigationBarsPadding() }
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
                    Icon(imageVector = Icons.Outlined.Close, contentDescription = "Close capture sheet")
                }
            }

            CaptureModeSelectorRow(
                mode = mode,
                imageSourceLabel = imageSourceLabel,
                showVoice = onSaveVoiceMemo != null,
                showDocument = onSaveDocument != null,
                onSelectCamera = ::requestCameraAndCapture,
                onSelectGallery = {
                    mode = CaptureType.IMAGE
                    imageSourceLabel = "Gallery"
                    photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onSelectLink = { mode = CaptureType.URL },
                onSelectText = { mode = CaptureType.TEXT },
                onSelectVoice = { mode = CaptureType.AUDIO },
                onSelectDocument = {
                    mode = CaptureType.DOCUMENT
                    if (selectedDocumentUri == null) {
                        documentPickerLauncher.launch(
                            arrayOf("application/pdf", "text/plain", "text/markdown", "text/csv", "text/*")
                        )
                    }
                }
            )

            when (mode) {
                CaptureType.IMAGE -> CaptureImagePanel(
                    selectedImageUris = selectedImageUris,
                    imageSourceLabel = imageSourceLabel,
                    cameraPermissionDenied = cameraPermissionDenied,
                    onRemoveImageAt = { idx ->
                        selectedImageUriStrings = selectedImageUriStrings.filterIndexed { i, _ -> i != idx }
                    },
                    onTakePhoto = ::requestCameraAndCapture,
                    onChooseGallery = {
                        photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                )

                CaptureType.AUDIO -> CaptureVoiceRecorderPanel(
                    isRecordingAudio = isRecordingAudio,
                    recordingSeconds = recordingSeconds,
                    liveAmplitude = liveAmplitude,
                    recordedAudioFile = recordedAudioFile,
                    micPermissionDenied = micPermissionDenied,
                    onStopRecording = {
                        val file = voiceRecorder.stop()
                        isRecordingAudio = false
                        recordedAudioFilePath = file?.absolutePath
                    },
                    onStartRecording = ::requestMicAndRecord
                )

                CaptureType.DOCUMENT -> CaptureDocumentPanel(
                    selectedDocumentName = selectedDocumentName,
                    selectedDocumentUri = selectedDocumentUri,
                    onChooseDocument = {
                        documentPickerLauncher.launch(
                            arrayOf("application/pdf", "text/plain", "text/markdown", "text/csv", "text/*")
                        )
                    }
                )

                else -> CaptureTextOrLinkPanel(
                    mode = mode,
                    rawInput = rawInput,
                    onRawInputChange = { rawInput = it }
                )
            }

            CaptureWhyWhisperRow(
                whisper = whisper,
                onWhisperChange = { whisper = it },
                onVoiceDictate = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Whisper why you saved this...")
                    }
                    runCatching { voiceWhisperLauncher.launch(intent) }
                        .onFailure {
                            Toast.makeText(context, "Voice dictation is not available on this device.", Toast.LENGTH_SHORT).show()
                        }
                }
            )

            val canSave = when (mode) {
                CaptureType.IMAGE -> selectedImageUris.isNotEmpty()
                CaptureType.AUDIO -> !isRecordingAudio && recordedAudioFile != null && onSaveVoiceMemo != null
                CaptureType.DOCUMENT -> selectedDocumentUri != null && onSaveDocument != null
                else -> rawInput.isNotBlank()
            } && !isSaving

            CapturePrimarySaveButton(
                enabled = canSave,
                isSaving = isSaving,
                label = if (mode == CaptureType.IMAGE && selectedImageUris.size > 1) {
                    "Save ${selectedImageUris.size} Images"
                } else {
                    "Save"
                },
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
                            selectedDocumentUri?.let { uri -> onSaveDocument?.invoke(uri, whisper) }
                        }
                        else -> onSaveLinkOrText(mode, rawInput, whisper)
                    }
                }
            )
        }
    }

    if (embeddedInModalSheet) {
        sheetBody()
    } else {
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
        ) {
            sheetBody()
        }
    }
}
