package com.example.ui.components.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.CaptureType
import com.example.ui.theme.LocalMemoryFlowColors

@Composable
internal fun CaptureModeSelectorRow(
    mode: CaptureType,
    imageSourceLabel: String,
    showVoice: Boolean,
    showDocument: Boolean,
    onSelectCamera: () -> Unit,
    onSelectGallery: () -> Unit,
    onSelectLink: () -> Unit,
    onSelectText: () -> Unit,
    onSelectVoice: () -> Unit,
    onSelectDocument: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        CaptureModeChip(
            label = "Camera",
            selected = mode == CaptureType.IMAGE && imageSourceLabel == "Camera",
            icon = Icons.Outlined.PhotoCamera,
            tag = "capture_mode_camera",
            onClick = onSelectCamera
        )
        CaptureModeChip(
            label = "Gallery",
            selected = mode == CaptureType.IMAGE && imageSourceLabel != "Camera",
            icon = Icons.Outlined.Image,
            tag = "capture_mode_image",
            onClick = onSelectGallery
        )
        CaptureModeChip(
            label = "Link",
            selected = mode == CaptureType.URL,
            icon = Icons.Outlined.Link,
            tag = "capture_mode_link",
            onClick = onSelectLink
        )
        CaptureModeChip(
            label = "Text",
            selected = mode == CaptureType.TEXT,
            icon = Icons.Outlined.Description,
            tag = "capture_mode_text",
            onClick = onSelectText
        )
        if (showVoice) {
            CaptureModeChip(
                label = "Voice",
                selected = mode == CaptureType.AUDIO,
                icon = Icons.Outlined.GraphicEq,
                tag = "capture_mode_voice",
                onClick = onSelectVoice
            )
        }
        if (showDocument) {
            CaptureModeChip(
                label = "Doc",
                selected = mode == CaptureType.DOCUMENT,
                icon = Icons.Outlined.PictureAsPdf,
                tag = "capture_mode_document",
                onClick = onSelectDocument
            )
        }
    }
}

@Composable
internal fun CaptureWhyWhisperRow(
    whisper: String,
    onWhisperChange: (String) -> Unit,
    onVoiceDictate: () -> Unit
) {
    val extColors = LocalMemoryFlowColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(extColors.softSurface)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                shape = RoundedCornerShape(18.dp)
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.Lightbulb,
            contentDescription = null,
            tint = extColors.amberAccent,
            modifier = Modifier.padding(start = 10.dp).size(22.dp)
        )
        OutlinedTextField(
            value = whisper,
            onValueChange = onWhisperChange,
            modifier = Modifier
                .weight(1f)
                .testTag("capture_whisper_input"),
            placeholder = {
                Text(
                    text = "Why save this? (e.g. love this palette...)",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent
            )
        )
        IconButton(
            onClick = onVoiceDictate,
            modifier = Modifier.testTag("capture_voice_whisper_button")
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Mic,
                    contentDescription = "Speak your Why whisper",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
internal fun CapturePrimarySaveButton(
    enabled: Boolean,
    isSaving: Boolean,
    label: String,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(28.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .testTag("capture_save_button")
    ) {
        if (isSaving) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = MaterialTheme.colorScheme.onPrimary,
                strokeWidth = 2.dp
            )
        } else {
            Text(text = label, style = MaterialTheme.typography.titleMedium)
        }
    }
}
