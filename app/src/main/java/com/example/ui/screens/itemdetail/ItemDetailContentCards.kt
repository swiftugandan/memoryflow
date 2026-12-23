package com.example.ui.screens.itemdetail

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.ItemDetailInsightsUiState
import com.example.data.ClassificationState
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.MemoryItem
import com.example.data.SmartCategory
import com.example.ui.components.EntityChipsRow
import com.example.ui.components.clusterContainerAndContentColors
import com.example.ui.components.clusterIconFor
import com.example.ui.components.formatRelativeEra
import com.example.ui.components.intentIconFor
import com.example.ui.theme.LocalMemoryFlowColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ItemDetailHeaderMetaSection(
    item: MemoryItem,
    matchedCategory: SmartCategory?,
    insightsState: ItemDetailInsightsUiState,
    onCategoryClick: (String) -> Unit,
    onOpenClassificationEditor: () -> Unit,
    onAcceptClassification: () -> Unit,
    onConceptClick: (String) -> Unit,
    onEntityClick: (String) -> Unit
) {
    val context = LocalContext.current
    val extColors = LocalMemoryFlowColors.current

    Column(
        modifier = Modifier.padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.headlineMedium
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Saved ${formatRelativeEra(item.createdAt)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!item.sourceDomain.isNullOrBlank()) {
                Text(
                    text = "• ${item.sourceDomain}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val clusterName = matchedCategory?.name ?: item.categoryName?.takeIf { it.isNotBlank() }
            if (clusterName != null) {
                val (cBg, cFg) = clusterContainerAndContentColors(
                    matchedCategory?.colorTokenEnum() ?: ClusterColorToken.SLATE
                )
                AssistChip(
                    onClick = {
                        val cid = matchedCategory?.id ?: item.categoryId
                        if (!cid.isNullOrBlank()) {
                            onCategoryClick(cid)
                        } else {
                            onOpenClassificationEditor()
                        }
                    },
                    label = { Text(clusterName) },
                    leadingIcon = {
                        Icon(
                            imageVector = clusterIconFor(matchedCategory?.iconKeyEnum() ?: ClusterIconKey.SPARKLES),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = cBg,
                        labelColor = cFg,
                        leadingIconContentColor = cFg
                    ),
                    border = null,
                    modifier = Modifier.testTag("item_detail_cluster_chip")
                )
            }
            item.intentEnum()?.let { intent ->
                AssistChip(
                    onClick = onOpenClassificationEditor,
                    label = { Text(intent.label) },
                    leadingIcon = {
                        Icon(
                            imageVector = intentIconFor(intent),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        leadingIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ),
                    border = null,
                    modifier = Modifier.testTag("item_detail_intent_chip")
                )
            }
            AssistChip(
                onClick = onOpenClassificationEditor,
                label = {
                    Text(if (clusterName == null && item.intentEnum() == null) "Classify" else "Adjust")
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.testTag("item_detail_adjust_classification_chip")
            )
        }

        if (item.classificationStateEnum() == ClassificationState.NEEDS_REVIEW) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = extColors.insightBannerBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("item_detail_review_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Confirm AI classification?",
                        style = MaterialTheme.typography.labelLarge,
                        color = extColors.insightBannerFg,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onAcceptClassification,
                        modifier = Modifier.testTag("item_detail_confirm_classification_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_confirm))
                    }
                    TextButton(
                        onClick = onOpenClassificationEditor,
                        modifier = Modifier.testTag("item_detail_change_classification_btn")
                    ) {
                        Text(stringResource(R.string.action_adjust))
                    }
                }
            }
        }

        if (!item.rawUrl.isNullOrBlank()) {
            val safeUri = remember(item.rawUrl) {
                runCatching { Uri.parse(item.rawUrl) }.getOrNull()?.takeIf { uri ->
                    uri.scheme.equals("http", ignoreCase = true) ||
                        uri.scheme.equals("https", ignoreCase = true)
                }
            }
            if (safeUri != null) {
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, safeUri))
                        }
                    },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = item.sourceDomain ?: "Open original link",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (item.concepts.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item.concepts.forEach { concept ->
                    val exploreDesc = stringResource(R.string.cd_explore_concept, concept)
                    AssistChip(
                        onClick = { onConceptClick(concept) },
                        label = {
                            Text(text = concept, style = MaterialTheme.typography.labelMedium)
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = extColors.softSurface,
                            labelColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = null,
                        modifier = Modifier
                            .semantics { contentDescription = exploreDesc }
                            .testTag("item_concept_chip_$concept")
                    )
                }
            }
        }

        if (insightsState.entityChips.isNotEmpty()) {
            EntityChipsRow(
                entities = insightsState.entityChips,
                onEntityClick = onEntityClick
            )
        }
    }
}

@Composable
internal fun ItemEnrichmentFailedBanner(onRetry: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.error.copy(alpha = 0.1f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = "AI enrichment didn't finish. Retry to extract nuggets and bridges.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRetry) {
                Text("Retry")
            }
        }
    }
}

@Composable
internal fun ItemWhyWhisperCard(
    userWhisper: String?,
    onEditWhisper: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = extColors.insightBannerBg,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Lightbulb,
                contentDescription = null,
                tint = extColors.amberAccent,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Why you saved this",
                    style = MaterialTheme.typography.labelMedium,
                    color = extColors.insightBannerFg
                )
                Text(
                    text = userWhisper?.takeIf { it.isNotBlank() }
                        ?: "Add a quick 1-line whisper so AI bridges this accurately.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = extColors.insightBannerFg
                )
            }
            IconButton(
                onClick = onEditWhisper,
                modifier = Modifier.testTag("item_edit_whisper_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = "Edit Why whisper",
                    tint = extColors.insightBannerFg
                )
            }
        }
    }
}

@Composable
internal fun ItemSummaryCard(
    aiSummary: String,
    aestheticOrTone: String?
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Silent Librarian Summary",
                    style = MaterialTheme.typography.titleSmall
                )
            }
            Text(
                text = aiSummary.ifBlank { "Enrichment pending..." },
                style = MaterialTheme.typography.bodyLarge
            )
            if (!aestheticOrTone.isNullOrBlank()) {
                Text(
                    text = "Tone & Vibe: $aestheticOrTone",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
internal fun ItemNuggetsCard(nuggets: List<String>) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Key Takeaways",
                style = MaterialTheme.typography.titleSmall
            )
            nuggets.forEach { nugget ->
                Text(
                    text = "• $nugget",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun ItemArchivedSnapshotCard(
    rawText: String,
    expanded: Boolean,
    onToggleExpanded: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Archived Snapshot",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onToggleExpanded) {
                    Text(if (expanded) "Collapse" else "Read")
                }
            }
            Text(
                text = rawText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) 120 else 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
