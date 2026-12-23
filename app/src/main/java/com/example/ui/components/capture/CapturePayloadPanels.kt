package com.example.ui.components.capture

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureAsPdf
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.CaptureType
import com.example.data.UrlMetadataExtractor
import com.example.ui.theme.LocalMemoryFlowColors

@Composable
internal fun CaptureModeChip(
    label: String,
    selected: Boolean,
    icon: ImageVector,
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

@Composable
internal fun CaptureImagePanel(
    selectedImageUris: List<Uri>,
    imageSourceLabel: String,
    cameraPermissionDenied: Boolean,
    onRemoveImageAt: (Int) -> Unit,
    onTakePhoto: () -> Unit,
    onChooseGallery: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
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
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                    onClick = { onRemoveImageAt(idx) },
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
                onClick = onTakePhoto,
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
                onClick = onChooseGallery,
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

@Composable
internal fun CaptureDocumentPanel(
    selectedDocumentName: String?,
    selectedDocumentUri: Uri?,
    onChooseDocument: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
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
            onClick = onChooseDocument,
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

@Composable
internal fun CaptureTextOrLinkPanel(
    mode: CaptureType,
    rawInput: String,
    onRawInputChange: (String) -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    val detectedDomain = remember(rawInput) {
        UrlMetadataExtractor.extractFirstUrl(rawInput)?.let { UrlMetadataExtractor.extractDomain(it) }
    }
    OutlinedTextField(
        value = rawInput,
        onValueChange = onRawInputChange,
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

internal fun resolveDocumentDisplayName(context: Context, uri: Uri): String {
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
