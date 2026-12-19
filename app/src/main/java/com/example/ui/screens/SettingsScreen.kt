package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.IconButton
import coil.compose.AsyncImage
import com.example.R
import com.example.ai.SemanticIndexStage
import com.example.ai.SemanticIndexStatus
import com.example.data.ArchiveExportFormat
import com.example.data.AutoClassificationStatus
import com.example.data.SmartCategory
import com.example.ui.components.BrandInfinityEmblem
import com.example.ui.components.clusterIconFor
import com.example.ui.theme.LocalMemoryFlowColors
import com.example.ui.theme.ThemeMode
import com.example.work.KeepWorkProgress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    displayName: String,
    email: String,
    photoUrl: String?,
    savedItemsCount: Int,
    pendingItemsCount: Int,
    projectsCount: Int,
    semanticIndexStatus: SemanticIndexStatus,
    smartCategories: List<SmartCategory> = emptyList(),
    autoClassificationStatus: AutoClassificationStatus = AutoClassificationStatus(),
    autoRouteProjectsEnabled: Boolean = true,
    themeMode: ThemeMode,
    weeklyDigestEnabled: Boolean = false,
    isImportingKeep: Boolean,
    isExporting: Boolean = false,
    isDeletingAccount: Boolean = false,
    keepWorkProgress: KeepWorkProgress = KeepWorkProgress(),
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleWeeklyDigest: (Boolean) -> Unit = {},
    onToggleAutoRouteProjects: (Boolean) -> Unit = {},
    onRediscoverSmartClusters: () -> Unit = {},
    onRenameSmartCategory: (String, String) -> Unit = { _, _ -> },
    onDeleteSmartCategory: (String) -> Unit = {},
    onEnrichPendingItems: () -> Unit,
    onReindexSemantic: () -> Unit,
    onImportGoogleKeepUri: (Uri) -> Unit,
    onExportArchive: (Uri, ArchiveExportFormat) -> Unit = { _, _ -> },
    onDeleteAccount: () -> Unit = {},
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val extColors = LocalMemoryFlowColors.current
    var showSyncDialog by remember { mutableStateOf(false) }
    var showSemanticDialog by remember { mutableStateOf(false) }
    var showAutoClassifyDialog by remember { mutableStateOf(false) }
    var showManageClustersDialog by remember { mutableStateOf(false) }
    var showAppearanceDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showSignOutConfirm by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }

    val keepDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onImportGoogleKeepUri(uri)
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ArchiveExportFormat.JSON.mimeType)
    ) { uri ->
        if (uri != null) {
            onExportArchive(uri, ArchiveExportFormat.JSON)
        }
    }

    val exportMarkdownLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ArchiveExportFormat.MARKDOWN_ZIP.mimeType)
    ) { uri ->
        if (uri != null) {
            onExportArchive(uri, ArchiveExportFormat.MARKDOWN_ZIP)
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onToggleWeeklyDigest(true)
        } else {
            Toast.makeText(
                context,
                "Notification permission is required to receive Weekly Collision Digests.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun handleWeeklyDigestToggle(enable: Boolean) {
        if (!enable) {
            onToggleWeeklyDigest(false)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                onToggleWeeklyDigest(true)
            } else {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            onToggleWeeklyDigest(true)
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .statusBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineLarge
                )
            }

            // User profile card
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!photoUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = photoUrl,
                                contentDescription = displayName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(CircleShape)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = displayName.firstOrNull()?.uppercase() ?: "M",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = email,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Settings group card
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        SettingsActionRow(
                            icon = Icons.Outlined.CloudDone,
                            title = "Sync Status",
                            subtitle = when {
                                keepWorkProgress.isRunning -> "Background enriching Keep notes (${keepWorkProgress.processedCount} done) • $savedItemsCount memories"
                                pendingItemsCount > 0 -> "$savedItemsCount memories ($pendingItemsCount awaiting enrichment) • $projectsCount projects"
                                else -> "Firestore offline-first active • $savedItemsCount memories, $projectsCount projects"
                            },
                            trailingBusy = keepWorkProgress.isRunning,
                            testTag = "settings_sync_row",
                            onClick = { showSyncDialog = true }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp))
                        val totalCorpus = maxOf(semanticIndexStatus.totalCorpusCount, savedItemsCount)
                        val semanticSubtitle = when (semanticIndexStatus.stage) {
                            SemanticIndexStage.DOWNLOADING_MODEL -> "Downloading on-device neural model (~6 MB)..."
                            SemanticIndexStage.INDEXING -> "Indexing ${semanticIndexStatus.indexedCount} of $totalCorpus memories on device..."
                            SemanticIndexStage.READY -> "${semanticIndexStatus.indexedCount} of $totalCorpus memories indexed • On-device vectors"
                            SemanticIndexStage.DEGRADED_LEXICAL -> "Keyword + World Map fallback • Tap to retry model"
                            SemanticIndexStage.IDLE -> "$totalCorpus memories ready to index on device"
                        }
                        SettingsActionRow(
                            icon = Icons.Outlined.Hub,
                            title = "Semantic Index",
                            subtitle = semanticSubtitle,
                            trailingBusy = semanticIndexStatus.stage == SemanticIndexStage.DOWNLOADING_MODEL ||
                                semanticIndexStatus.stage == SemanticIndexStage.INDEXING,
                            testTag = "settings_semantic_index_row",
                            onClick = { showSemanticDialog = true }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp))
                        val classifySubtitle = when {
                            autoClassificationStatus.isRunning -> autoClassificationStatus.stageLabel
                                ?: "Discovering emergent clusters & classifying..."
                            else -> "${smartCategories.size} emergent clusters • ${autoClassificationStatus.classifiedCount}/${maxOf(autoClassificationStatus.totalCount, savedItemsCount)} classified" +
                                if (autoClassificationStatus.reviewQueueCount > 0) " • ${autoClassificationStatus.reviewQueueCount} to review" else ""
                        }
                        SettingsActionRow(
                            icon = Icons.Outlined.Category,
                            title = stringResource(R.string.settings_auto_classify_title),
                            subtitle = classifySubtitle,
                            trailingBusy = autoClassificationStatus.isRunning,
                            testTag = "settings_auto_classify_row",
                            onClick = { showAutoClassifyDialog = true }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { handleWeeklyDigestToggle(!weeklyDigestEnabled) }
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                                .testTag("settings_weekly_digest_row"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.NotificationsActive,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.settings_weekly_digest_title),
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = stringResource(R.string.settings_weekly_digest_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Switch(
                                checked = weeklyDigestEnabled,
                                onCheckedChange = { handleWeeklyDigestToggle(it) },
                                modifier = Modifier.testTag("settings_weekly_digest_switch")
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp))
                        SettingsActionRow(
                            icon = Icons.Outlined.Download,
                            title = "Import from Google Keep",
                            subtitle = when {
                                isImportingKeep -> "Reading Keep archive..."
                                keepWorkProgress.isRunning -> "Background enriching Keep notes (${keepWorkProgress.processedCount} done)..."
                                else -> "Import a Google Takeout Keep .zip, .json, or .html file"
                            },
                            trailingBusy = isImportingKeep || keepWorkProgress.isRunning,
                            testTag = "settings_import_keep_row",
                            onClick = {
                                keepDocumentLauncher.launch(
                                    arrayOf("application/zip", "application/json", "text/html", "text/plain", "*/*")
                                )
                            }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp))
                        SettingsActionRow(
                            icon = Icons.Outlined.UploadFile,
                            title = stringResource(R.string.settings_export_title),
                            subtitle = if (isExporting) {
                                "Preparing archive export..."
                            } else {
                                stringResource(R.string.settings_export_subtitle)
                            },
                            trailingBusy = isExporting,
                            testTag = "settings_export_archive_row",
                            onClick = { showExportDialog = true }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp))
                        SettingsActionRow(
                            icon = Icons.Outlined.Palette,
                            title = "Appearance",
                            subtitle = themeMode.label,
                            testTag = "settings_appearance_row",
                            onClick = { showAppearanceDialog = true }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp))
                        SettingsActionRow(
                            icon = Icons.Outlined.Shield,
                            title = "Privacy & Security",
                            subtitle = "Zero-trust user isolation & App Check attestation",
                            testTag = "settings_privacy_row",
                            onClick = { showPrivacyDialog = true }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp))
                        SettingsActionRow(
                            icon = Icons.Outlined.Info,
                            title = "About MemoryFlow",
                            subtitle = "Capture. Connect. Create.",
                            testTag = "settings_about_row",
                            onClick = { showAboutDialog = true }
                        )
                    }
                }
            }

            // Account management / Danger zone
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SettingsActionRow(
                        icon = Icons.Outlined.DeleteForever,
                        title = stringResource(R.string.settings_delete_account_title),
                        subtitle = if (isDeletingAccount) {
                            "Deleting cloud & local data..."
                        } else {
                            stringResource(R.string.settings_delete_account_subtitle)
                        },
                        trailingBusy = isDeletingAccount,
                        tintColor = MaterialTheme.colorScheme.error,
                        testTag = "settings_delete_account_row",
                        onClick = { if (!isDeletingAccount) showDeleteAccountDialog = true }
                    )
                }
            }

            // Sign Out button
            item {
                Button(
                    onClick = { showSignOutConfirm = true },
                    shape = RoundedCornerShape(26.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = extColors.signOutBg,
                        contentColor = extColors.signOutFg
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("settings_sign_out_button")
                ) {
                    Text(
                        text = "Sign Out",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }
    }

    if (showExportDialog) {
        val dateStamp = remember {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        }
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text(stringResource(R.string.settings_export_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Export your $savedItemsCount memories and $projectsCount Project Lenses to a file you own.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Button(
                        onClick = {
                            showExportDialog = false
                            exportJsonLauncher.launch("memoryflow_backup_$dateStamp.json")
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("export_format_json_button")
                    ) {
                        Text(ArchiveExportFormat.JSON.label)
                    }
                    OutlinedButton(
                        onClick = {
                            showExportDialog = false
                            exportMarkdownLauncher.launch("memoryflow_markdown_$dateStamp.zip")
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("export_format_markdown_button")
                    ) {
                        Text(ArchiveExportFormat.MARKDOWN_ZIP.label)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showDeleteAccountDialog) {
        var confirmInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showDeleteAccountDialog = false },
            title = { Text(stringResource(R.string.settings_delete_account_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.settings_delete_account_dialog_body),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = confirmInput,
                        onValueChange = { confirmInput = it },
                        label = { Text(stringResource(R.string.settings_delete_account_type_hint)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("delete_account_confirm_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteAccountDialog = false
                        onDeleteAccount()
                    },
                    enabled = confirmInput.trim().equals("DELETE", ignoreCase = false) && !isDeletingAccount,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_account_button")
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAccountDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showSyncDialog) {
        val enrichedCount = (savedItemsCount - pendingItemsCount).coerceAtLeast(0)
        AlertDialog(
            onDismissRequest = { showSyncDialog = false },
            title = { Text("Cloud Sync & Librarian") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Cloud Firestore offline caching is active. Your archive stays browsable without signal and syncs automatically when online.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Enriched memories: $enrichedCount\nPending or needs retry: $pendingItemsCount\nActive Project Lenses: $projectsCount",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                if (pendingItemsCount > 0) {
                    Button(
                        onClick = {
                            showSyncDialog = false
                            onEnrichPendingItems()
                        }
                    ) {
                        Text("Enrich Pending")
                    }
                } else {
                    TextButton(onClick = { showSyncDialog = false }) { Text("Done") }
                }
            },
            dismissButton = if (pendingItemsCount > 0) {
                {
                    TextButton(onClick = { showSyncDialog = false }) { Text("Close") }
                }
            } else null
        )
    }

    if (showSemanticDialog) {
        val totalCorpus = maxOf(semanticIndexStatus.totalCorpusCount, savedItemsCount)
        val modelLabel = when (semanticIndexStatus.stage) {
            SemanticIndexStage.READY -> "Universal Sentence Encoder • Ready on device"
            SemanticIndexStage.INDEXING -> "Universal Sentence Encoder • Indexing..."
            SemanticIndexStage.DOWNLOADING_MODEL -> "Downloading Universal Sentence Encoder (~6 MB)..."
            SemanticIndexStage.DEGRADED_LEXICAL -> "Model unavailable offline • Keyword + World Map active"
            SemanticIndexStage.IDLE -> "Standing by"
        }
        AlertDialog(
            onDismissRequest = { showSemanticDialog = false },
            title = { Text("On-Device Semantic Index") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "MemoryFlow computes private neural vectors locally on your phone to power meaning-based discovery across Talk to Your World, Archive Search, Project Lenses, and Weekly Collisions.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Model: $modelLabel\nIndexed memories: ${semanticIndexStatus.indexedCount} / $totalCorpus",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (semanticIndexStatus.topThemes.isNotEmpty()) {
                        Text(
                            text = "Top themes: ${semanticIndexStatus.topThemes.take(6).joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!semanticIndexStatus.errorMessage.isNullOrBlank()) {
                        Text(
                            text = semanticIndexStatus.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSemanticDialog = false
                        onReindexSemantic()
                    },
                    modifier = Modifier.testTag("settings_reindex_button")
                ) {
                    Text(
                        if (semanticIndexStatus.stage == SemanticIndexStage.DEGRADED_LEXICAL) {
                            "Retry & Re-index"
                        } else {
                            "Re-index Archive"
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showSemanticDialog = false }) { Text("Close") }
            }
        )
    }

    if (showAutoClassifyDialog) {
        AlertDialog(
            onDismissRequest = { showAutoClassifyDialog = false },
            title = { Text(stringResource(R.string.settings_auto_classify_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "MemoryFlow discovers emergent themes from your archive, assigns an intent to each memory, and routes high-confidence matches into active Project Lenses.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Emergent clusters: ${smartCategories.size}\nClassified memories: ${autoClassificationStatus.classifiedCount} / ${maxOf(autoClassificationStatus.totalCount, savedItemsCount)}\nPending review: ${autoClassificationStatus.reviewQueueCount}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onToggleAutoRouteProjects(!autoRouteProjectsEnabled) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_auto_route_projects_title),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = stringResource(R.string.settings_auto_route_projects_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = autoRouteProjectsEnabled,
                            onCheckedChange = onToggleAutoRouteProjects,
                            modifier = Modifier.testTag("settings_auto_route_projects_switch")
                        )
                    }
                    if (smartCategories.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                showAutoClassifyDialog = false
                                showManageClustersDialog = true
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_manage_clusters_button")
                        ) {
                            Text("${stringResource(R.string.action_manage_clusters)} (${smartCategories.size})")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showAutoClassifyDialog = false
                        onRediscoverSmartClusters()
                    },
                    modifier = Modifier.testTag("settings_rediscover_clusters_button")
                ) {
                    Text(stringResource(R.string.action_rediscover_clusters))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAutoClassifyDialog = false }) { Text("Close") }
            }
        )
    }

    if (showManageClustersDialog) {
        var renamingTarget by remember { mutableStateOf<SmartCategory?>(null) }
        AlertDialog(
            onDismissRequest = { showManageClustersDialog = false },
            title = { Text(stringResource(R.string.action_manage_clusters)) },
            text = {
                if (smartCategories.isEmpty()) {
                    Text("No emergent clusters yet. Capture a few memories or tap Re-discover Smart Clusters.")
                } else {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        smartCategories.forEach { cat ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = clusterIconFor(cat.iconKeyEnum()),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = cat.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { renamingTarget = cat },
                                        modifier = Modifier.testTag("rename_cluster_${cat.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = "Rename ${cat.name}",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteSmartCategory(cat.id) },
                                        modifier = Modifier.testTag("delete_cluster_${cat.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = "Delete ${cat.name}",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showManageClustersDialog = false }) { Text("Done") }
            }
        )

        val target = renamingTarget
        if (target != null) {
            var draftName by remember(target.id) { mutableStateOf(target.name) }
            AlertDialog(
                onDismissRequest = { renamingTarget = null },
                title = { Text("Rename Cluster") },
                text = {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it },
                        label = { Text(stringResource(R.string.label_new_cluster_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            onRenameSmartCategory(target.id, draftName)
                            renamingTarget = null
                        },
                        enabled = draftName.trim().isNotEmpty()
                    ) {
                        Text(stringResource(R.string.action_save))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { renamingTarget = null }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }
    }

    if (showAppearanceDialog) {
        AlertDialog(
            onDismissRequest = { showAppearanceDialog = false },
            title = { Text("Appearance") },
            text = {
                Column {
                    ThemeMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onSelectThemeMode(mode)
                                    showAppearanceDialog = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = themeMode == mode,
                                onClick = {
                                    onSelectThemeMode(mode)
                                    showAppearanceDialog = false
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(text = mode.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAppearanceDialog = false }) { Text("Done") }
            }
        )
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Privacy & Security") },
            text = {
                Text(
                    "Your MemoryFlow archive, projects, and chat history are stored strictly under your private Google account UID in Cloud Firestore with zero-trust per-user security rules. All AI synthesis calls are attested with Firebase App Check, and local high-res photos and semantic vectors remain isolated in private app storage."
                )
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyDialog = false }) { Text("Got it") }
            }
        )
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            icon = { BrandInfinityEmblem(size = 40.dp) },
            title = { Text("MemoryFlow") },
            text = {
                Text(
                    "Zero organization on input; proactive synthesis on output. Share links, photos, voice memos, or documents from anywhere with a 1-line Why Whisper, and let MemoryFlow bridge your world across Project Lenses, Weekly Collisions, and grounded conversations."
                )
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) { Text("Close") }
            }
        )
    }

    if (showSignOutConfirm) {
        AlertDialog(
            onDismissRequest = { showSignOutConfirm = false },
            title = { Text("Sign out of MemoryFlow?") },
            text = {
                Text("Your memories, projects, and chat history stay safely synced in your Google account whenever you sign back in.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSignOutConfirm = false
                        onSignOut()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = extColors.signOutBg,
                        contentColor = extColors.signOutFg
                    )
                ) {
                    Text("Sign Out")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    trailingBusy: Boolean = false,
    tintColor: Color? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tintColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = tintColor ?: MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (trailingBusy) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp
            )
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = tintColor ?: MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
