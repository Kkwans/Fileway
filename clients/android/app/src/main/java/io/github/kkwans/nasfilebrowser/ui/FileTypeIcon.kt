package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.kkwans.nasfilebrowser.R

@Composable
internal fun FileTypeIcon(
    name: String,
    directory: Boolean,
    type: String = "",
    modifier: Modifier = Modifier.size(40.dp),
    folderTint: Color? = null,
) {
    val category = classifyFileArtwork(name, directory, type)
    if (category == FileArtworkCategory.FOLDER) {
        FilewayFolderGraphic(
            tint = folderTint,
            modifier = modifier,
        )
    } else {
        FilewayDocumentGraphic(
            category = category,
            modifier = modifier,
        )
    }
}

@Composable
private fun FilewayFolderGraphic(
    tint: Color?,
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val frontColor: Color
    val backColor: Color
    if (tint == null) {
        frontColor = if (isDark) Color(0xFF8FB5FF) else Color(0xFF3B82F6)
        backColor = if (isDark) Color(0xFF6B99F5) else Color(0xFF2563EB)
    } else {
        frontColor = if (isDark) lerp(tint, Color.White, 0.25f) else tint
        backColor = if (isDark) lerp(tint, Color.Black, 0.14f) else lerp(tint, Color.Black, 0.22f)
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val padX = w * 0.04f
            val r = w * 0.10f
            val backTop = h * 0.12f
            val backMid = h * 0.22f
            val bottom = h * 0.88f
            val tabRight = w * 0.42f
            val slopeEnd = w * 0.50f

            val backPath = Path().apply {
                moveTo(padX + r, backTop)
                lineTo(tabRight - r * 0.4f, backTop)
                quadraticTo(tabRight, backTop, tabRight + (slopeEnd - tabRight) * 0.5f, (backTop + backMid) * 0.5f)
                quadraticTo(slopeEnd - r * 0.2f, backMid, slopeEnd + r * 0.3f, backMid)
                lineTo(w - padX - r, backMid)
                quadraticTo(w - padX, backMid, w - padX, backMid + r)
                lineTo(w - padX, bottom - r)
                quadraticTo(w - padX, bottom, w - padX - r, bottom)
                lineTo(padX + r, bottom)
                quadraticTo(padX, bottom, padX, bottom - r)
                lineTo(padX, backTop + r)
                quadraticTo(padX, backTop, padX + r, backTop)
                close()
            }
            drawPath(backPath, color = backColor)

            val frontTopY = h * 0.29f
            drawRoundRect(
                color = frontColor,
                topLeft = Offset(padX, frontTopY),
                size = Size(w - padX * 2f, bottom - frontTopY),
                cornerRadius = CornerRadius(r, r),
            )
        }
    }
}

@Composable
private fun FilewayDocumentGraphic(
    category: FileArtworkCategory,
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val containerColor = category.tint.copy(alpha = if (isDark) 0.17f else 0.11f)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(category.icon),
            contentDescription = null,
            tint = category.tint,
            modifier = Modifier.fillMaxSize(0.56f),
        )
    }
}

@Composable
internal fun VideoPlaceholderFrame(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    loading: Boolean = false,
    showPlayGlyph: Boolean = true,
) {
    val shimmerAlpha = if (loading) {
        val transition = rememberInfiniteTransition(label = "video_placeholder_shimmer")
        transition.animateFloat(
            initialValue = 0.03f,
            targetValue = 0.11f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "video_placeholder_shimmer_alpha",
        ).value
    } else {
        0f
    }

    if (compact) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            if (shimmerAlpha > 0f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color.White.copy(alpha = shimmerAlpha * 0.3f),
                                    Color.White.copy(alpha = shimmerAlpha),
                                    Color.White.copy(alpha = shimmerAlpha * 0.3f),
                                ),
                            ),
                        ),
                )
            }
            FileTypeIcon(
                name = "video.mp4",
                directory = false,
                type = "video",
                modifier = Modifier.size(40.dp),
            )
        }
    } else if (!showPlayGlyph) {
        Box(
            modifier = modifier.background(
                Brush.linearGradient(
                    listOf(
                        Color(0xFF202938),
                        Color(0xFF151C28),
                    ),
                ),
            ),
            contentAlignment = Alignment.Center,
        ) {
            if (shimmerAlpha > 0f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color.White.copy(alpha = shimmerAlpha * 0.35f),
                                    Color.White.copy(alpha = shimmerAlpha),
                                    Color.White.copy(alpha = shimmerAlpha * 0.35f),
                                ),
                            ),
                        ),
                )
            }
        }
    } else {
        val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        val bgColor = if (isDark) Color(0xFF19212E) else Color(0xFFEDF1F7)
        val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.25f else 0.40f)
        Box(
            modifier = modifier
                .background(bgColor)
                .border(0.5.dp, borderColor),
            contentAlignment = Alignment.Center,
        ) {
            if (shimmerAlpha > 0f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color.White.copy(alpha = shimmerAlpha * 0.35f),
                                    Color.White.copy(alpha = shimmerAlpha),
                                    Color.White.copy(alpha = shimmerAlpha * 0.35f),
                                ),
                            ),
                        ),
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_video),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = Color(0xFF637096).copy(alpha = 0.45f),
            )
        }
    }
}
