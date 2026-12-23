package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ClusterColorToken
import com.example.data.ClusterIconKey
import com.example.data.MemoryIntent
import com.example.data.SmartCategory
import com.example.ui.theme.LocalMemoryFlowColors

fun clusterIconFor(key: ClusterIconKey): ImageVector = when (key) {
    ClusterIconKey.SPARKLES -> Icons.Outlined.AutoAwesome
    ClusterIconKey.ARCHITECTURE -> Icons.Outlined.AccountBalance
    ClusterIconKey.LIGHTBULB -> Icons.Outlined.Lightbulb
    ClusterIconKey.PALETTE -> Icons.Outlined.Palette
    ClusterIconKey.BOOK -> Icons.Outlined.MenuBook
    ClusterIconKey.COMPASS -> Icons.Outlined.Explore
    ClusterIconKey.CODE -> Icons.Outlined.Code
    ClusterIconKey.LEAF -> Icons.Outlined.Eco
    ClusterIconKey.HEART -> Icons.Outlined.FavoriteBorder
    ClusterIconKey.FOLDER -> Icons.Outlined.Folder
}

fun intentIconFor(intent: MemoryIntent): ImageVector = when (intent) {
    MemoryIntent.INSPIRATION -> Icons.Outlined.AutoAwesome
    MemoryIntent.REFERENCE -> Icons.Outlined.MenuBook
    MemoryIntent.IDEA -> Icons.Outlined.Lightbulb
    MemoryIntent.ACTION -> Icons.Outlined.TaskAlt
    MemoryIntent.REFLECTION -> Icons.Outlined.EditNote
}

@Composable
fun clusterContainerAndContentColors(token: ClusterColorToken): Pair<Color, Color> =
    LocalMemoryFlowColors.current.clusterColors(token)

@Composable
fun SmartClusterCard(
    category: SmartCategory,
    itemCount: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (container, content) = clusterContainerAndContentColors(category.colorTokenEnum())
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else container,
        border = if (selected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else null,
        tonalElevation = if (selected) 2.dp else 0.dp,
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("smart_cluster_card_${category.id}")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else content
            Surface(
                shape = CircleShape,
                color = fg.copy(alpha = 0.14f),
                modifier = Modifier.size(28.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = clusterIconFor(category.iconKeyEnum()),
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Column {
                Text(
                    text = category.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$itemCount",
                    style = MaterialTheme.typography.labelSmall,
                    color = fg.copy(alpha = 0.78f)
                )
            }
        }
    }
}

@Composable
fun MicroClassificationPill(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(11.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
