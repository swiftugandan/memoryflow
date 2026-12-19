package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ai.SemanticIndexStage
import com.example.ai.SemanticIndexStatus

/**
 * Subtle, calm status pill showing on-device semantic index coverage inside Talk to Your World.
 * Preserves a full 48.dp interactive target while keeping visual chrome lightweight.
 */
@Composable
fun SemanticStatusPill(
    status: SemanticIndexStatus,
    fallbackCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val total = maxOf(status.totalCorpusCount, fallbackCount)
    val isBusy = status.stage == SemanticIndexStage.DOWNLOADING_MODEL ||
        status.stage == SemanticIndexStage.INDEXING

    val containerColor = when (status.stage) {
        SemanticIndexStage.READY -> MaterialTheme.colorScheme.primaryContainer
        SemanticIndexStage.DOWNLOADING_MODEL,
        SemanticIndexStage.INDEXING -> MaterialTheme.colorScheme.secondaryContainer
        SemanticIndexStage.DEGRADED_LEXICAL,
        SemanticIndexStage.IDLE -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when (status.stage) {
        SemanticIndexStage.READY -> MaterialTheme.colorScheme.onPrimaryContainer
        SemanticIndexStage.DOWNLOADING_MODEL,
        SemanticIndexStage.INDEXING -> MaterialTheme.colorScheme.onSecondaryContainer
        SemanticIndexStage.DEGRADED_LEXICAL,
        SemanticIndexStage.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val label = when (status.stage) {
        SemanticIndexStage.DOWNLOADING_MODEL -> "Preparing model…"
        SemanticIndexStage.INDEXING -> "Indexing ${status.indexedCount}/$total…"
        SemanticIndexStage.READY -> "Semantic · $total"
        SemanticIndexStage.DEGRADED_LEXICAL -> "Keyword · $total"
        SemanticIndexStage.IDLE -> "$total memories"
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .testTag("chat_semantic_status_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(10.dp),
                    strokeWidth = 1.5.dp,
                    color = contentColor
                )
            } else {
                Icon(
                    imageVector = if (status.stage == SemanticIndexStage.READY) {
                        Icons.Outlined.AutoAwesome
                    } else {
                        Icons.Outlined.Hub
                    },
                    contentDescription = "Semantic index status",
                    tint = contentColor,
                    modifier = Modifier.size(11.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SemanticIndexOverviewDialog(
    status: SemanticIndexStatus,
    fallbackCount: Int,
    onDismiss: () -> Unit,
    onReindex: () -> Unit
) {
    val total = maxOf(status.totalCorpusCount, fallbackCount)
    val stageSummary = when (status.stage) {
        SemanticIndexStage.READY -> "On-device Universal Sentence Encoder active. Chat, Archive Search, Project Lenses, and Weekly Collisions all use hybrid meaning + keyword discovery."
        SemanticIndexStage.INDEXING -> "Embedding your memories locally on device (${status.indexedCount} of $total complete)."
        SemanticIndexStage.DOWNLOADING_MODEL -> "Downloading the ~6 MB Universal Sentence Encoder model once to private device storage."
        SemanticIndexStage.DEGRADED_LEXICAL -> "The on-device semantic model is not downloaded yet. Keyword + Archive World Map search is active; reconnect and tap Re-index to enable neural vectors."
        SemanticIndexStage.IDLE -> "Preparing your on-device semantic corpus index."
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Hub,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Semantic Corpus Index") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stageSummary,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Corpus size: $total memories\nIndexed vectors: ${status.indexedCount} / $total",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (status.topThemes.isNotEmpty()) {
                    Text(
                        text = "World Map Top Themes",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        status.topThemes.take(8).forEach { theme ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer
                            ) {
                                Text(
                                    text = theme,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
                if (!status.errorMessage.isNullOrBlank()) {
                    Text(
                        text = status.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onReindex,
                modifier = Modifier.testTag("chat_semantic_reindex_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (status.stage == SemanticIndexStage.DEGRADED_LEXICAL) "Retry Download" else "Re-index")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
