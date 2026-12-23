package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.ai.SemanticIndexStage
import com.example.ai.SemanticIndexStatus
import com.example.data.ArchiveExportFormat
import com.example.data.AutoClassificationStatus
import com.example.data.SmartCategory
import com.example.ui.screens.settings.SettingsAboutDialog
import com.example.ui.screens.settings.SettingsActionRow
import com.example.ui.screens.settings.SettingsAppearanceDialog
import com.example.ui.screens.settings.SettingsAutoClassifyDialog
import com.example.ui.screens.settings.SettingsDeleteAccountDialog
import com.example.ui.screens.settings.SettingsExportDialog
import com.example.ui.screens.settings.SettingsManageClustersDialog
import com.example.ui.screens.settings.SettingsPrivacyDialog
import com.example.ui.screens.settings.SettingsProfileCard
import com.example.ui.screens.settings.SettingsSemanticIndexDialog
import com.example.ui.screens.settings.SettingsSignOutDialog
import com.example.ui.screens.settings.SettingsSyncDialog
import com.example.ui.screens.settings.SettingsWeeklyDigestRow
import com.example.ui.theme.LocalMemoryFlowColors
import com.example.ui.theme.ThemeMode
import com.example.work.KeepWorkProgress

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
    ) { uri -> if (uri != null) onImportGoogleKeepUri(uri) }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ArchiveExportFormat.JSON.mimeType)
    ) { uri -> if (uri != null) onExportArchive(uri, ArchiveExportFormat.JSON) }

    val exportMarkdownLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ArchiveExportFormat.MARKDOWN_ZIP.mimeType)
    ) { uri -> if (uri != null) onExportArchive(uri, ArchiveExportFormat.MARKDOWN_ZIP) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onToggleWeeklyDigest(true)
        else Toast.makeText(
            context,
            "Notification permission is required to receive Weekly Collision Digests.",
            Toast.LENGTH_LONG
        ).show()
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
            if (granted) onToggleWeeklyDigest(true)
            else notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onToggleWeeklyDigest(true)
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .statusBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item { Text(text = "Settings", style = MaterialTheme.typography.headlineLarge) }

            item {
                SettingsProfileCard(displayName = displayName, email = email, photoUrl = photoUrl)
            }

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
                        SettingsWeeklyDigestRow(
                            weeklyDigestEnabled = weeklyDigestEnabled,
                            onToggle = ::handleWeeklyDigestToggle
                        )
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
                            subtitle = if (isExporting) "Preparing archive export..." else stringResource(R.string.settings_export_subtitle),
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
                        subtitle = if (isDeletingAccount) "Deleting cloud & local data..." else stringResource(R.string.settings_delete_account_subtitle),
                        trailingBusy = isDeletingAccount,
                        tintColor = MaterialTheme.colorScheme.error,
                        testTag = "settings_delete_account_row",
                        onClick = { if (!isDeletingAccount) showDeleteAccountDialog = true }
                    )
                }
            }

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
                    Text(text = "Sign Out", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }

    if (showExportDialog) {
        SettingsExportDialog(
            savedItemsCount = savedItemsCount,
            projectsCount = projectsCount,
            onDismiss = { showExportDialog = false },
            onExportJson = { exportJsonLauncher.launch(it) },
            onExportMarkdown = { exportMarkdownLauncher.launch(it) }
        )
    }
    if (showDeleteAccountDialog) {
        SettingsDeleteAccountDialog(
            isDeletingAccount = isDeletingAccount,
            onDismiss = { showDeleteAccountDialog = false },
            onConfirmDelete = onDeleteAccount
        )
    }
    if (showSyncDialog) {
        SettingsSyncDialog(
            savedItemsCount = savedItemsCount,
            pendingItemsCount = pendingItemsCount,
            projectsCount = projectsCount,
            onDismiss = { showSyncDialog = false },
            onEnrichPendingItems = onEnrichPendingItems
        )
    }
    if (showSemanticDialog) {
        SettingsSemanticIndexDialog(
            savedItemsCount = savedItemsCount,
            semanticIndexStatus = semanticIndexStatus,
            onDismiss = { showSemanticDialog = false },
            onReindexSemantic = onReindexSemantic
        )
    }
    if (showAutoClassifyDialog) {
        SettingsAutoClassifyDialog(
            savedItemsCount = savedItemsCount,
            smartCategories = smartCategories,
            autoClassificationStatus = autoClassificationStatus,
            autoRouteProjectsEnabled = autoRouteProjectsEnabled,
            onToggleAutoRouteProjects = onToggleAutoRouteProjects,
            onManageClusters = {
                showAutoClassifyDialog = false
                showManageClustersDialog = true
            },
            onRediscoverSmartClusters = onRediscoverSmartClusters,
            onDismiss = { showAutoClassifyDialog = false }
        )
    }
    if (showManageClustersDialog) {
        SettingsManageClustersDialog(
            smartCategories = smartCategories,
            onRenameSmartCategory = onRenameSmartCategory,
            onDeleteSmartCategory = onDeleteSmartCategory,
            onDismiss = { showManageClustersDialog = false }
        )
    }
    if (showAppearanceDialog) {
        SettingsAppearanceDialog(
            themeMode = themeMode,
            onSelectThemeMode = onSelectThemeMode,
            onDismiss = { showAppearanceDialog = false }
        )
    }
    if (showPrivacyDialog) SettingsPrivacyDialog(onDismiss = { showPrivacyDialog = false })
    if (showAboutDialog) SettingsAboutDialog(onDismiss = { showAboutDialog = false })
    if (showSignOutConfirm) {
        SettingsSignOutDialog(
            onDismiss = { showSignOutConfirm = false },
            onConfirmSignOut = onSignOut
        )
    }
}
