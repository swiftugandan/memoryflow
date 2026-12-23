package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Responsive width tiers for [MemoryFlowDialog].
 *
 * Stock M3 [androidx.compose.material3.AlertDialog] relies on platform dialog width constraints
 * (`usePlatformDefaultWidth = true`), which shrinks portrait phone dialogs down to ~280dp.
 * [MemoryFlowDialog] disables platform width constraints and scales cleanly across compact phones,
 * landscape, foldables, and tablets:
 * - [COMPACT]: confirmations, alerts, quick single-field renames (20dp side margins on phones,
 *   capped at 440dp on medium/expanded screens).
 * - [FORM]: multi-field editors, chip pickers, cluster/project lists, status dashboards
 *   (16dp side margins on phones, capped at 560dp on medium/expanded screens).
 */
enum class MemoryFlowDialogSize(
    val compactHorizontalMargin: Dp,
    val expandedHorizontalMargin: Dp,
    val maxWidth: Dp
) {
    COMPACT(
        compactHorizontalMargin = 20.dp,
        expandedHorizontalMargin = 32.dp,
        maxWidth = 440.dp
    ),
    FORM(
        compactHorizontalMargin = 16.dp,
        expandedHorizontalMargin = 32.dp,
        maxWidth = 560.dp
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryFlowDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    size: MemoryFlowDialogSize = MemoryFlowDialogSize.COMPACT,
    icon: ImageVector? = null,
    isDestructiveIcon: Boolean = false,
    headerLeading: (@Composable () -> Unit)? = null,
    scrollableContent: Boolean = true,
    showFooterDivider: Boolean = size == MemoryFlowDialogSize.FORM,
    cardTestTag: String = "memoryflow_dialog_card",
    dismissButton: (@Composable () -> Unit)? = null,
    confirmButton: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            // Sibling tap-outside scrim avoids injecting clickable semantics onto the dialog container.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(onDismissRequest) {
                        detectTapGestures(onTap = { onDismissRequest() })
                    }
                    .testTag("memoryflow_dialog_backdrop")
            )

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding(),
                contentAlignment = Alignment.Center
            ) {
                val isCompactWidth = maxWidth < 600.dp
                val horizontalMargin = if (isCompactWidth) {
                    size.compactHorizontalMargin
                } else {
                    size.expandedHorizontalMargin
                }
                val verticalMargin = if (maxHeight.isFinite && maxHeight < 520.dp) 12.dp else 24.dp
                val maxDialogHeight = if (maxHeight.isFinite) {
                    (maxHeight - verticalMargin * 2).coerceAtLeast(220.dp)
                } else {
                    640.dp
                }

                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 6.dp,
                    shadowElevation = 12.dp,
                    border = BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.72f)
                    ),
                    modifier = modifier
                        .padding(horizontal = horizontalMargin, vertical = verticalMargin)
                        .widthIn(max = size.maxWidth)
                        .fillMaxWidth()
                        .heightIn(max = maxDialogHeight)
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { /* absorb card-body taps without clickable semantics */ })
                        }
                        .testTag(cardTestTag)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        DialogHeader(
                            title = title,
                            subtitle = subtitle,
                            icon = icon,
                            isDestructiveIcon = isDestructiveIcon,
                            headerLeading = headerLeading
                        )

                        val bodyModifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .let { base ->
                                if (scrollableContent) {
                                    base.verticalScroll(rememberScrollState())
                                } else {
                                    base
                                }
                            }
                            .padding(horizontal = 24.dp)

                        Column(
                            modifier = bodyModifier,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            content = content
                        )

                        if (dismissButton != null || confirmButton != null) {
                            Spacer(Modifier.height(if (showFooterDivider) 16.dp else 18.dp))
                            if (showFooterDivider) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                )
                            }
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = 24.dp,
                                        end = 24.dp,
                                        top = if (showFooterDivider) 14.dp else 0.dp,
                                        bottom = 20.dp
                                    ),
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                dismissButton?.invoke()
                                confirmButton?.invoke()
                            }
                        } else {
                            Spacer(Modifier.height(22.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogHeader(
    title: String,
    subtitle: String?,
    icon: ImageVector?,
    isDestructiveIcon: Boolean,
    headerLeading: (@Composable () -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (headerLeading != null) {
            headerLeading()
            Spacer(Modifier.width(12.dp))
        } else if (icon != null) {
            val badgeBg = if (isDestructiveIcon) {
                MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
            } else {
                MaterialTheme.colorScheme.primaryContainer
            }
            val badgeFg = if (isDestructiveIcon) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onPrimaryContainer
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = badgeBg,
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = badgeFg,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun DialogPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isDestructive: Boolean = false,
    colors: ButtonColors? = null,
    leadingIcon: ImageVector? = null
) {
    val resolvedColors = colors ?: if (isDestructive) {
        ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError
        )
    } else {
        ButtonDefaults.buttonColors()
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = resolvedColors,
        shape = RoundedCornerShape(18.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(text = text)
    }
}

@Composable
fun DialogSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        Text(text = text)
    }
}

/**
 * Standardized responsive modal bottom sheet for MemoryFlow.
 *
 * Fills the viewport width on compact phones, caps cleanly at [sheetMaxWidth] (600dp) on foldables
 * and tablets, applies consistent top corner radii and drag handle styling, and acts as the single
 * owner of IME + navigation bar safe insets so inputs and lists never double-pad or clip.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryFlowModalSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    showDragHandle: Boolean = true,
    sheetMaxWidth: Dp = 600.dp,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentTestTag: String = "memoryflow_sheet_content",
    content: @Composable ColumnScope.() -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        sheetMaxWidth = sheetMaxWidth,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = containerColor,
        tonalElevation = 2.dp,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        dragHandle = if (showDragHandle) {
            {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f),
                        modifier = Modifier.size(width = 38.dp, height = 4.dp)
                    ) {}
                }
            }
        } else {
            null
        },
        modifier = modifier
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
        ) {
            val cappedHeight = if (maxHeight.isFinite) {
                (maxHeight * 0.88f).coerceAtLeast(240.dp)
            } else {
                560.dp
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = cappedHeight)
                    .testTag(contentTestTag),
                content = content
            )
        }
    }
}
