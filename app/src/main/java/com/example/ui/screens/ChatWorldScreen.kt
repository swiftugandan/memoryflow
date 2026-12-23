package com.example.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.ai.CitationFormatter
import com.example.ai.SemanticIndexStatus
import com.example.data.ChatThreadSummary
import com.example.data.ImageHelper
import com.example.data.MemoryItem
import com.example.data.UiState
import com.example.data.WorldChatMessage
import com.example.ui.ChatStreamingState
import com.example.ui.components.BrandInfinityEmblem
import com.example.ui.components.SemanticIndexOverviewDialog
import com.example.ui.components.SemanticStatusPill
import com.example.ui.screens.chat.ChatThreadsModalSheet
import com.example.ui.screens.chat.ClearChatConfirmDialog
import com.example.ui.screens.chat.ModelSynthesisBubble
import com.example.ui.screens.chat.RenameThreadDialog
import com.example.ui.screens.chat.StreamingAssistantBubble
import com.example.ui.screens.chat.UserChatBubble
import com.example.ui.theme.LocalMemoryFlowColors
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatWorldScreen(
    chatState: UiState<List<WorldChatMessage>>,
    threads: List<ChatThreadSummary>,
    activeThreadId: String,
    allItems: List<MemoryItem>,
    streamingState: ChatStreamingState,
    semanticIndexStatus: SemanticIndexStatus,
    onBack: () -> Unit,
    onSendPrompt: (String, Bitmap?) -> Unit,
    onStopGenerating: () -> Unit,
    onRegenerateLast: () -> Unit,
    onRetryLastPrompt: () -> Unit,
    onDismissChatError: () -> Unit,
    onNewThread: () -> Unit,
    onSelectThread: (String) -> Unit,
    onUpdateThreadMeta: (threadId: String, customTitle: String?, pinned: Boolean) -> Unit = { _, _, _ -> },
    onClearChat: () -> Unit,
    onReindexSemantic: () -> Unit,
    onOpenItem: (String) -> Unit,
    onStartProjectFromIdea: (title: String, body: String) -> Unit,
    isOnline: Boolean = true
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extColors = LocalMemoryFlowColors.current
    val listState = rememberLazyListState()
    var inputText by remember { mutableStateOf("") }
    var attachedImageUri by remember { mutableStateOf<Uri?>(null) }
    var voiceReadbackEnabled by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showThreadsSheet by remember { mutableStateOf(false) }
    var threadSearchQuery by remember { mutableStateOf("") }
    var renamingThread by remember { mutableStateOf<ChatThreadSummary?>(null) }
    var showSemanticStatusDialog by remember { mutableStateOf(false) }

    val isStreaming = streamingState.isStreaming && streamingState.threadId == activeThreadId
    val chatError = streamingState.errorMessage.takeIf { streamingState.threadId == null || streamingState.threadId == activeThreadId }

    val tts = remember(context) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine?.language = Locale.getDefault()
            }
        }
        engine
    }

    DisposableEffect(tts) {
        onDispose {
            tts.stop()
            tts.shutdown()
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            attachedImageUri = uri
        }
    }

    val voicePromptLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrBlank()) {
                onSendPrompt(spoken, null)
            }
        }
    }

    val messages = (chatState as? UiState.Success)?.data.orEmpty()
    val itemsById = remember(allItems) { allItems.associateBy { it.id } }
    val activeThreadSummary = remember(threads, activeThreadId) {
        threads.firstOrNull { it.threadId == activeThreadId }
    }

    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    // Track whether the user is near the bottom so auto-scroll doesn't fight manual scrollback
    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount <= 1 || lastVisible >= info.totalItemsCount - 2
        }
    }

    LaunchedEffect(messages.size, isStreaming, chatError, isImeVisible) {
        val total = listState.layoutInfo.totalItemsCount
        if (total > 0 && (isNearBottom || isImeVisible)) {
            listState.animateScrollToItem(total - 1)
        }
    }

    LaunchedEffect(streamingState.partialReply.length) {
        if (isStreaming && isNearBottom) {
            val total = listState.layoutInfo.totalItemsCount
            if (total > 0) {
                listState.scrollToItem(total - 1)
            }
        }
    }

    LaunchedEffect(messages.lastOrNull()?.id) {
        val latest = messages.lastOrNull()
        if (voiceReadbackEnabled && latest != null && latest.role == "model") {
            val spokenText = CitationFormatter.cleanProse(latest.text, itemsById)
            tts.speak(spokenText, TextToSpeech.QUEUE_FLUSH, null, latest.id)
        }
    }

    val starterPrompts = remember {
        listOf(
            "What's a cool weekend project combining my saves?",
            "Find common themes across everything I've saved recently.",
            "What quiet design principles show up in my collection?",
            "Surface forgotten ideas from my older notes that connect to my current projects."
        )
    }

    fun submitInput() {
        val q = inputText.trim()
        val photoUri = attachedImageUri
        if ((q.isNotEmpty() || photoUri != null) && !isStreaming) {
            if (!isOnline) {
                Toast.makeText(context, "You are offline. Reconnect to chat with your archive.", Toast.LENGTH_SHORT).show()
                return
            }
            inputText = ""
            attachedImageUri = null
            if (photoUri != null) {
                scope.launch {
                    val prepared = ImageHelper.loadAndPrepare(context, photoUri)
                    onSendPrompt(q, prepared?.aiBitmap)
                }
            } else {
                onSendPrompt(q, null)
            }
        }
    }

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("MemoryFlow Reply", text))
        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.background,
                tonalElevation = 1.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("chat_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showThreadsSheet = true }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Talk to Your World",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SemanticStatusPill(
                                status = semanticIndexStatus,
                                fallbackCount = allItems.size,
                                onClick = { showSemanticStatusDialog = true }
                            )
                            val threadSubtitle = activeThreadSummary?.title?.takeIf { messages.isNotEmpty() }
                            if (!threadSubtitle.isNullOrBlank()) {
                                Text(
                                    text = "• $threadSubtitle",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { showThreadsSheet = true },
                        modifier = Modifier.testTag("chat_threads_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Forum,
                            contentDescription = "Conversation threads"
                        )
                    }
                    IconButton(
                        onClick = onNewThread,
                        modifier = Modifier.testTag("chat_new_thread_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AddComment,
                            contentDescription = "New conversation"
                        )
                    }
                    IconButton(
                        onClick = {
                            voiceReadbackEnabled = !voiceReadbackEnabled
                            if (!voiceReadbackEnabled) tts.stop()
                        },
                        modifier = Modifier.testTag("chat_tts_toggle")
                    ) {
                        Icon(
                            imageVector = if (voiceReadbackEnabled) {
                                Icons.AutoMirrored.Outlined.VolumeUp
                            } else {
                                Icons.AutoMirrored.Outlined.VolumeOff
                            },
                            contentDescription = "Toggle spoken responses"
                        )
                    }
                    if (messages.isNotEmpty()) {
                        IconButton(
                            onClick = { showClearConfirm = true },
                            modifier = Modifier.testTag("chat_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteSweep,
                                contentDescription = "Clear conversation"
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    if (attachedImageUri != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 12.dp, top = 8.dp)
                                .testTag("chat_attached_photo_preview"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AsyncImage(
                                model = attachedImageUri,
                                contentDescription = "Attached photo preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            Text(
                                text = "Photo attached for multimodal synthesis",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { attachedImageUri = null },
                                modifier = Modifier.testTag("chat_remove_photo_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.cd_remove_attached_photo)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            enabled = !isStreaming,
                            modifier = Modifier.testTag("chat_attach_photo_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddPhotoAlternate,
                                contentDescription = stringResource(R.string.cd_attach_photo),
                                tint = if (attachedImageUri != null) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        IconButton(
                            onClick = {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(
                                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                                    )
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask your world...")
                                }
                                runCatching { voicePromptLauncher.launch(intent) }
                                    .onFailure {
                                        Toast.makeText(
                                            context,
                                            "Voice input is not available on this device.",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                            },
                            enabled = !isStreaming,
                            modifier = Modifier.testTag("chat_mic_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Mic,
                                contentDescription = "Speak question",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_input_field"),
                            placeholder = {
                                Text(
                                    when {
                                        attachedImageUri != null -> "Ask about this photo..."
                                        messages.isEmpty() -> "Ask your saved world..."
                                        else -> "Ask a follow-up..."
                                    }
                                )
                            },
                            maxLines = 4,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { submitInput() }),
                            shape = RoundedCornerShape(26.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = extColors.softSurface,
                                unfocusedContainerColor = extColors.softSurface
                            )
                        )
                        val canSend = inputText.isNotBlank() || attachedImageUri != null
                        if (isStreaming) {
                            IconButton(
                                onClick = onStopGenerating,
                                modifier = Modifier.testTag("chat_stop_button")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Stop,
                                        contentDescription = "Stop generating",
                                        tint = MaterialTheme.colorScheme.onError,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        } else {
                            IconButton(
                                onClick = { submitInput() },
                                enabled = canSend,
                                modifier = Modifier.testTag("chat_send_button")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (canSend) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.surfaceVariant
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.Send,
                                        contentDescription = "Send question",
                                        tint = if (canSend) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (chatState) {
                    is UiState.Loading -> {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }

                    is UiState.Error -> {
                        item {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = chatState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    }

                    is UiState.Success -> {
                        if (messages.isEmpty() && !isStreaming) {
                            item {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    BrandInfinityEmblem(size = 48.dp)
                                    Text(
                                        text = "Talk to Your World",
                                        style = MaterialTheme.typography.headlineSmall
                                    )
                                    Text(
                                        text = "Live-streaming synthesis grounded in your ${allItems.size} saved memories and active projects—with on-demand deep archive lookup.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    starterPrompts.forEach { prompt ->
                                        Surface(
                                            onClick = { onSendPrompt(prompt, null) },
                                            shape = RoundedCornerShape(18.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            tonalElevation = 1.dp,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.AutoAwesome,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Text(
                                                    text = prompt,
                                                    style = MaterialTheme.typography.bodyMedium
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            itemsIndexed(messages, key = { _, msg -> msg.id }) { index, msg ->
                                if (msg.role == "user") {
                                    UserChatBubble(text = msg.text)
                                } else {
                                    val isLatestModel = index == messages.lastIndex && !isStreaming
                                    ModelSynthesisBubble(
                                        message = msg,
                                        itemsById = itemsById,
                                        showRegenerate = isLatestModel,
                                        onCopy = { copyToClipboard(it) },
                                        onRegenerate = onRegenerateLast,
                                        onOpenItem = onOpenItem,
                                        onStartProjectFromIdea = onStartProjectFromIdea
                                    )
                                }
                            }
                        }
                    }
                }

                if (isStreaming) {
                    item(key = "streaming_assistant_bubble") {
                        StreamingAssistantBubble(streamingState = streamingState)
                    }
                }

                if (!chatError.isNullOrBlank() && !isStreaming) {
                    item(key = "chat_error_inline") {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("chat_error_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ErrorOutline,
                                        contentDescription = "Synthesis error",
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(20.dp)
                                    )
                                    Text(
                                        text = chatError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(
                                        onClick = onDismissChatError,
                                        modifier = Modifier.testTag("chat_dismiss_error_button")
                                    ) {
                                        Text(
                                            text = "Dismiss",
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                    if (streamingState.canRetry) {
                                        Spacer(Modifier.width(8.dp))
                                        Button(
                                            onClick = onRetryLastPrompt,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.error,
                                                contentColor = MaterialTheme.colorScheme.onError
                                            ),
                                            modifier = Modifier.testTag("chat_retry_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Refresh,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Retry")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSemanticStatusDialog) {
        SemanticIndexOverviewDialog(
            status = semanticIndexStatus,
            fallbackCount = allItems.size,
            onDismiss = { showSemanticStatusDialog = false },
            onReindex = {
                showSemanticStatusDialog = false
                onReindexSemantic()
            }
        )
    }

    if (showThreadsSheet) {
        ChatThreadsModalSheet(
            threads = threads,
            activeThreadId = activeThreadId,
            searchQuery = threadSearchQuery,
            onSearchQueryChange = { threadSearchQuery = it },
            onDismiss = { showThreadsSheet = false },
            onNewThread = {
                showThreadsSheet = false
                onNewThread()
            },
            onSelectThread = { threadId ->
                showThreadsSheet = false
                onSelectThread(threadId)
            },
            onTogglePin = { thread ->
                onUpdateThreadMeta(thread.threadId, thread.customTitle, !thread.pinned)
            },
            onRequestRename = { thread -> renamingThread = thread }
        )
    }

    val threadToRename = renamingThread
    if (threadToRename != null) {
        RenameThreadDialog(
            thread = threadToRename,
            onDismiss = { renamingThread = null },
            onSave = { newName ->
                onUpdateThreadMeta(
                    threadToRename.threadId,
                    newName,
                    threadToRename.pinned
                )
                renamingThread = null
            }
        )
    }

    if (showClearConfirm) {
        ClearChatConfirmDialog(
            onDismiss = { showClearConfirm = false },
            onConfirm = {
                showClearConfirm = false
                onClearChat()
            }
        )
    }
}
