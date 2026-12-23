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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.ai.CitationFormatter
import com.example.ai.SemanticIndexStatus
import com.example.data.ChatThreadSummary
import com.example.data.ImageHelper
import com.example.data.MemoryItem
import com.example.data.UiState
import com.example.data.WorldChatMessage
import com.example.ui.ChatStreamingState
import com.example.ui.components.SemanticIndexOverviewDialog
import com.example.ui.screens.chat.ChatComposerBar
import com.example.ui.screens.chat.ChatEmptyStateCard
import com.example.ui.screens.chat.ChatInlineErrorCard
import com.example.ui.screens.chat.ChatThreadsModalSheet
import com.example.ui.screens.chat.ChatTopAppBar
import com.example.ui.screens.chat.ClearChatConfirmDialog
import com.example.ui.screens.chat.ModelSynthesisBubble
import com.example.ui.screens.chat.RenameThreadDialog
import com.example.ui.screens.chat.StreamingAssistantBubble
import com.example.ui.screens.chat.UserChatBubble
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
    ) { uri -> if (uri != null) attachedImageUri = uri }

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
            if (total > 0) listState.scrollToItem(total - 1)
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
            ChatTopAppBar(
                semanticIndexStatus = semanticIndexStatus,
                corpusCount = allItems.size,
                threadSubtitle = activeThreadSummary?.title?.takeIf { messages.isNotEmpty() },
                voiceReadbackEnabled = voiceReadbackEnabled,
                hasMessages = messages.isNotEmpty(),
                onBack = onBack,
                onOpenThreads = { showThreadsSheet = true },
                onOpenSemanticStatus = { showSemanticStatusDialog = true },
                onNewThread = onNewThread,
                onToggleVoiceReadback = {
                    voiceReadbackEnabled = !voiceReadbackEnabled
                    if (!voiceReadbackEnabled) tts.stop()
                },
                onRequestClearChat = { showClearConfirm = true }
            )
        },
        bottomBar = {
            ChatComposerBar(
                inputText = inputText,
                attachedImageUri = attachedImageUri,
                hasMessages = messages.isNotEmpty(),
                isStreaming = isStreaming,
                onInputChange = { inputText = it },
                onAttachPhoto = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onRemovePhoto = { attachedImageUri = null },
                onVoicePrompt = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask your world...")
                    }
                    runCatching { voicePromptLauncher.launch(intent) }
                        .onFailure {
                            Toast.makeText(context, "Voice input is not available on this device.", Toast.LENGTH_SHORT).show()
                        }
                },
                onSubmit = ::submitInput,
                onStopGenerating = onStopGenerating
            )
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
                                ChatEmptyStateCard(
                                    savedItemsCount = allItems.size,
                                    starterPrompts = starterPrompts,
                                    onSelectPrompt = { prompt -> onSendPrompt(prompt, null) }
                                )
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
                        ChatInlineErrorCard(
                            errorMessage = chatError,
                            canRetry = streamingState.canRetry,
                            onDismiss = onDismissChatError,
                            onRetry = onRetryLastPrompt
                        )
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
                onUpdateThreadMeta(threadToRename.threadId, newName, threadToRename.pinned)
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
