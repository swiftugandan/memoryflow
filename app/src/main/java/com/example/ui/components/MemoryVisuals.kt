package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.app.appContainer
import com.example.data.CaptureType
import com.example.data.CoverStyle
import com.example.data.HighResImageStore
import com.example.data.MemoryItem
import com.example.ui.theme.AmberFlame
import com.example.ui.theme.ForestPrimary
import com.example.ui.theme.ForestSoft
import com.example.ui.theme.LocalMemoryFlowColors
import com.google.firebase.Timestamp
import kotlin.math.abs

@Composable
fun BrandInfinityEmblem(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w * 0.50f
        val cy = h * 0.50f
        val rx = w * 0.37f
        val ctrlX = w * 0.12f
        val ctrlY = h * 0.25f
        val strokeW = w * 0.135f

        val infinityPath = Path().apply {
            moveTo(cx, cy)
            // Center -> top-right -> right apex
            cubicTo(cx + ctrlX, cy - ctrlY, cx + rx, cy - ctrlY, cx + rx, cy)
            // Right apex -> bottom-right -> center
            cubicTo(cx + rx, cy + ctrlY, cx + ctrlX, cy + ctrlY, cx, cy)
            // Center -> top-left -> left apex (collinear tangent across center)
            cubicTo(cx - ctrlX, cy - ctrlY, cx - rx, cy - ctrlY, cx - rx, cy)
            // Left apex -> bottom-left -> center (collinear tangent back into start)
            cubicTo(cx - rx, cy + ctrlY, cx - ctrlX, cy + ctrlY, cx, cy)
            close()
        }

        val ribbonGradient = Brush.horizontalGradient(
            colorStops = arrayOf(
                0.0f to ForestPrimary,
                0.48f to ForestSoft,
                1.0f to AmberFlame
            ),
            startX = cx - rx,
            endX = cx + rx
        )

        drawPath(
            path = infinityPath,
            brush = ribbonGradient,
            style = Stroke(
                width = strokeW,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

@Composable
fun HorizonBackdrop(
    modifier: Modifier = Modifier
) {
    val bgColor = MaterialTheme.colorScheme.background
    val ext = LocalMemoryFlowColors.current
    val skyColors = ext.horizonSkyColors
    val farRidgeColor = ext.horizonFarRidge
    val midRidgeColor = ext.horizonMidRidge

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        drawRect(
            brush = Brush.verticalGradient(colors = skyColors)
        )

        val farRidge = Path().apply {
            moveTo(0f, h * 0.58f)
            cubicTo(w * 0.22f, h * 0.30f, w * 0.42f, h * 0.46f, w * 0.65f, h * 0.28f)
            cubicTo(w * 0.82f, h * 0.16f, w * 0.94f, h * 0.38f, w, h * 0.44f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(farRidge, color = farRidgeColor)

        val midRidge = Path().apply {
            moveTo(0f, h * 0.72f)
            cubicTo(w * 0.18f, h * 0.48f, w * 0.45f, h * 0.68f, w * 0.74f, h * 0.46f)
            cubicTo(w * 0.88f, h * 0.36f, w * 0.96f, h * 0.55f, w, h * 0.62f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(midRidge, color = midRidgeColor)

        val mist = Brush.verticalGradient(
            colors = listOf(Color.Transparent, bgColor),
            startY = h * 0.62f,
            endY = h
        )
        drawRect(brush = mist)
    }
}

@Composable
fun MemoryItemThumb(
    item: MemoryItem,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
    preferHighRes: Boolean = false
) {
    val context = LocalContext.current
    val container = remember(context) { context.appContainer }
    val highResFile = remember(item.id, item.userId, preferHighRes) {
        if (preferHighRes && item.userId.isNotBlank() && item.id.isNotBlank()) {
            HighResImageStore.getExistingImageFile(context, item.userId, item.id)
        } else {
            null
        }
    }
    val initialMemBitmap = remember(item.id, item.userId, highResFile) {
        if (highResFile == null) {
            container.thumbnailDiskCache.getCachedInMemory(item.userId, item.id)
        } else {
            null
        }
    }
    val shouldCheckRemoteMedia = remember(item.type, item.imageUrl, item.imageBase64Thumbnail) {
        val type = item.captureTypeEnum()
        item.imageUrl.isNullOrBlank() &&
            item.imageBase64Thumbnail.isNullOrBlank() &&
            (type == CaptureType.IMAGE || type == CaptureType.DOCUMENT || type == CaptureType.KEEP)
    }
    val decodedBitmap: Bitmap? by produceState(
        initialValue = initialMemBitmap,
        key1 = item.id,
        key2 = item.imageBase64Thumbnail,
        key3 = highResFile
    ) {
        if (highResFile != null) {
            value = null
            return@produceState
        }
        val needsLookup = !item.imageBase64Thumbnail.isNullOrBlank() || shouldCheckRemoteMedia
        if (!needsLookup) {
            value = null
            return@produceState
        }
        value = container.thumbnailDiskCache.loadThumbnail(
            context = context,
            userId = item.userId,
            itemId = item.id,
            inlineBase64 = item.imageBase64Thumbnail,
            fetchRemoteMedia = {
                if (shouldCheckRemoteMedia && item.id.isNotBlank()) {
                    container.memoryRepository.fetchItemMediaThumbnail(item.id)
                } else {
                    null
                }
            }
        )
    }

    val thumbBrush = thumbBrushFor(item)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(thumbBrush),
        contentAlignment = Alignment.Center
    ) {
        val bmp = decodedBitmap
        when {
            highResFile != null -> {
                AsyncImage(
                    model = highResFile,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            bmp != null -> {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            !item.imageUrl.isNullOrBlank() -> {
                AsyncImage(
                    model = item.imageUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                val icon = when (item.captureTypeEnum()) {
                    CaptureType.URL -> Icons.Outlined.Language
                    CaptureType.IMAGE -> Icons.Outlined.Image
                    CaptureType.KEEP -> Icons.Outlined.StickyNote2
                    CaptureType.DOCUMENT -> Icons.Outlined.PictureAsPdf
                    CaptureType.AUDIO -> Icons.Outlined.GraphicEq
                    CaptureType.TEXT -> Icons.Outlined.Description
                }
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@Composable
fun ProjectCoverGraphic(
    coverStyle: CoverStyle,
    modifier: Modifier = Modifier
) {
    val palette = LocalMemoryFlowColors.current.projectCoverStops(coverStyle)

    Canvas(modifier = modifier) {
        drawRect(
            brush = Brush.linearGradient(
                colors = palette,
                start = Offset(0f, 0f),
                end = Offset(size.width, size.height)
            )
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.14f),
            radius = size.minDimension * 0.55f,
            center = Offset(size.width * 0.82f, size.height * 0.22f)
        )
        val arch = Path().apply {
            moveTo(0f, size.height * 0.78f)
            cubicTo(
                size.width * 0.30f, size.height * 0.50f,
                size.width * 0.65f, size.height * 0.92f,
                size.width, size.height * 0.62f
            )
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(arch, color = Color.Black.copy(alpha = 0.18f))
    }
}

@Composable
private fun thumbBrushFor(item: MemoryItem): Brush {
    val seed = abs((item.title + item.type).hashCode()) % 4
    val colors = LocalMemoryFlowColors.current.thumbnailStops(seed)
    return Brush.linearGradient(colors)
}

fun formatRelativeEra(timestamp: Timestamp?): String {
    val millis = timestamp?.toDate()?.time ?: return "Just now"
    val diffSec = ((System.currentTimeMillis() - millis) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "Just now"
        diffSec < 3600L -> "${diffSec / 60L}m ago"
        diffSec < 86_400L -> "${diffSec / 3600L}h ago"
        diffSec < 604_800L -> "${diffSec / 86_400L}d ago"
        diffSec < 2_592_000L -> "${diffSec / 604_800L}w ago"
        diffSec < 31_536_000L -> "${diffSec / 2_592_000L}mo ago"
        else -> "${diffSec / 31_536_000L}y ago"
    }
}
