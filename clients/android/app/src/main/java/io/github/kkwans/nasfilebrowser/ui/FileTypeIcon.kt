package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
            tint = folderTint ?: MaterialTheme.colorScheme.primary,
            modifier = modifier,
        )
    } else {
        FilewayDocumentGraphic(
            category = category,
            badge = fileArtworkBadge(name, category),
            modifier = modifier,
        )
    }
}

@Composable
private fun FilewayFolderGraphic(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val backColor = lerp(tint, Color.Black, 0.18f)
    val frontTop = lerp(tint, Color.White, 0.16f)
    val frontBottom = lerp(tint, Color.Black, 0.04f)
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
            drawLine(
                color = Color.Black.copy(alpha = 0.12f),
                start = Offset(padX + r * 0.5f, frontTopY - 0.5.dp.toPx()),
                end = Offset(w - padX - r * 0.5f, frontTopY - 0.5.dp.toPx()),
                strokeWidth = 1.dp.toPx(),
            )
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(frontTop, frontBottom),
                    startY = frontTopY,
                    endY = bottom,
                ),
                topLeft = Offset(padX, frontTopY),
                size = Size(w - padX * 2f, bottom - frontTopY),
                cornerRadius = CornerRadius(r, r),
            )
            drawLine(
                color = Color.White.copy(alpha = 0.28f),
                start = Offset(padX + r * 0.85f, frontTopY + 0.75.dp.toPx()),
                end = Offset(w - padX - r * 0.85f, frontTopY + 0.75.dp.toPx()),
                strokeWidth = 0.75.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

private fun documentGradient(category: FileArtworkCategory): Pair<Color, Color> = when (category) {
    FileArtworkCategory.VIDEO -> Color(0xFF6366F1) to Color(0xFF4F46E5)
    FileArtworkCategory.IMAGE -> Color(0xFF10B981) to Color(0xFF059669)
    FileArtworkCategory.AUDIO -> Color(0xFF8B5CF6) to Color(0xFF7C3AED)
    FileArtworkCategory.SUBTITLE -> Color(0xFF0EA5E9) to Color(0xFF0284C7)
    FileArtworkCategory.ARCHIVE -> Color(0xFFF59E0B) to Color(0xFFD97706)
    FileArtworkCategory.PDF -> Color(0xFFEF4444) to Color(0xFFDC2626)
    FileArtworkCategory.DOC -> Color(0xFF3B82F6) to Color(0xFF1D4ED8)
    FileArtworkCategory.SHEET -> Color(0xFF22C55E) to Color(0xFF15803D)
    FileArtworkCategory.SLIDE -> Color(0xFFF97316) to Color(0xFFC2410C)
    FileArtworkCategory.MARKDOWN -> Color(0xFF475569) to Color(0xFF334155)
    FileArtworkCategory.CODE -> Color(0xFF14B8A6) to Color(0xFF0F766E)
    FileArtworkCategory.APK -> Color(0xFF84CC16) to Color(0xFF4D7C0F)
    FileArtworkCategory.TEXT -> Color(0xFF64748B) to Color(0xFF475569)
    FileArtworkCategory.OTHER, FileArtworkCategory.FOLDER -> Color(0xFF94A3B8) to Color(0xFF64748B)
}

@Composable
private fun FilewayDocumentGraphic(
    category: FileArtworkCategory,
    badge: String,
    modifier: Modifier = Modifier,
) {
    val (topColor, bottomColor) = documentGradient(category)
    val usesBadge = when (category) {
        FileArtworkCategory.SUBTITLE,
        FileArtworkCategory.PDF,
        FileArtworkCategory.DOC,
        FileArtworkCategory.SHEET,
        FileArtworkCategory.SLIDE,
        FileArtworkCategory.MARKDOWN,
        FileArtworkCategory.TEXT -> badge.isNotEmpty()
        FileArtworkCategory.OTHER -> badge.isNotEmpty()
        else -> false
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .aspectRatio(0.82f),
            contentAlignment = Alignment.Center,
        ) {
            val cardWidth = maxWidth
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val fold = w * 0.26f
                val r = w * 0.13f

                val bodyPath = Path().apply {
                    moveTo(r, 0f)
                    lineTo(w - fold, 0f)
                    lineTo(w, fold)
                    lineTo(w, h - r)
                    quadraticTo(w, h, w - r, h)
                    lineTo(r, h)
                    quadraticTo(0f, h, 0f, h - r)
                    lineTo(0f, r)
                    quadraticTo(0f, 0f, r, 0f)
                    close()
                }
                drawPath(
                    path = bodyPath,
                    brush = Brush.verticalGradient(listOf(topColor, bottomColor)),
                )

                val shadowPath = Path().apply {
                    moveTo(w - fold, fold)
                    lineTo(w, fold)
                    lineTo(w, fold + fold * 0.42f)
                    close()
                }
                drawPath(shadowPath, color = Color.Black.copy(alpha = 0.14f))

                val earCorner = r * 0.45f
                val earPath = Path().apply {
                    moveTo(w - fold, 0f)
                    lineTo(w, fold)
                    lineTo(w - fold + earCorner, fold)
                    quadraticTo(w - fold, fold, w - fold, fold - earCorner)
                    close()
                }
                drawPath(earPath, color = Color.White.copy(alpha = 0.34f))

                when {
                    category == FileArtworkCategory.VIDEO -> drawPlayGlyph(
                        center = Offset(w * 0.52f, h * 0.58f),
                        radius = w * 0.23f,
                        color = Color.White.copy(alpha = 0.96f),
                    )
                    category == FileArtworkCategory.AUDIO -> drawAudioNotesGlyph(w, h)
                    category == FileArtworkCategory.IMAGE -> drawImageLandscapeGlyph(w, h)
                    category == FileArtworkCategory.ARCHIVE -> drawZipperGlyph(w, h)
                    category == FileArtworkCategory.CODE -> drawCodeBracketsGlyph(w, h)
                    category == FileArtworkCategory.APK -> drawApkCubeGlyph(w, h)
                    usesBadge -> drawTopAccentLines(w, h)
                    else -> drawDocumentLinesGlyph(w, h)
                }
            }

            if (usesBadge) {
                val fontSizeSp = with(LocalDensity.current) {
                    val base = when (badge.length) {
                        1, 2 -> cardWidth.toPx() * 0.30f
                        3 -> cardWidth.toPx() * 0.25f
                        else -> cardWidth.toPx() * 0.21f
                    }
                    (base / fontScale).coerceIn(7f, 18f).sp
                }
                Text(
                    text = badge,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 3.dp, vertical = cardWidth * 0.18f),
                    color = Color.White,
                    fontSize = fontSizeSp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.2.sp,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun DrawScope.drawPlayGlyph(center: Offset, radius: Float, color: Color) {
    val path = Path().apply {
        moveTo(center.x - radius * 0.55f, center.y - radius * 0.85f)
        lineTo(center.x + radius * 0.95f, center.y)
        lineTo(center.x - radius * 0.55f, center.y + radius * 0.85f)
        close()
    }
    drawPath(path, color = color, style = Fill)
    drawPath(
        path,
        color = color,
        style = Stroke(width = radius * 0.26f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private fun DrawScope.drawAudioNotesGlyph(w: Float, h: Float) {
    val ink = Color.White.copy(alpha = 0.95f)
    val stroke = (w * 0.085f).coerceAtLeast(1.4.dp.toPx())
    val leftX = w * 0.36f
    val rightX = w * 0.68f
    val topY = h * 0.42f
    val bottomLeftY = h * 0.72f
    val bottomRightY = h * 0.68f
    drawLine(ink, Offset(leftX, topY + stroke * 0.3f), Offset(leftX, bottomLeftY), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(ink, Offset(rightX, topY - h * 0.04f), Offset(rightX, bottomRightY), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(ink, Offset(leftX, topY + stroke * 0.3f), Offset(rightX, topY - h * 0.04f), strokeWidth = stroke * 1.15f, cap = StrokeCap.Round)
    drawOval(ink, topLeft = Offset(leftX - w * 0.13f, bottomLeftY - h * 0.06f), size = Size(w * 0.18f, h * 0.12f))
    drawOval(ink, topLeft = Offset(rightX - w * 0.13f, bottomRightY - h * 0.06f), size = Size(w * 0.18f, h * 0.12f))
}

private fun DrawScope.drawImageLandscapeGlyph(w: Float, h: Float) {
    val ink = Color.White.copy(alpha = 0.94f)
    drawCircle(
        color = Color(0xFFFDE68A),
        radius = w * 0.085f,
        center = Offset(w * 0.31f, h * 0.44f),
    )
    val mountain = Path().apply {
        moveTo(w * 0.18f, h * 0.78f)
        lineTo(w * 0.42f, h * 0.54f)
        lineTo(w * 0.56f, h * 0.67f)
        lineTo(w * 0.68f, h * 0.57f)
        lineTo(w * 0.84f, h * 0.78f)
        close()
    }
    drawPath(mountain, color = ink)
}

private fun DrawScope.drawZipperGlyph(w: Float, h: Float) {
    val ink = Color.White.copy(alpha = 0.94f)
    val toothW = w * 0.13f
    val toothH = h * 0.065f
    val cx = w * 0.50f
    for (i in 0..3) {
        val y = h * 0.24f + i * h * 0.105f
        val left = if (i % 2 == 0) cx - toothW else cx
        drawRoundRect(
            color = ink,
            topLeft = Offset(left, y),
            size = Size(toothW, toothH),
            cornerRadius = CornerRadius(toothH * 0.4f, toothH * 0.4f),
        )
    }
    drawRoundRect(
        color = ink,
        topLeft = Offset(cx - w * 0.11f, h * 0.68f),
        size = Size(w * 0.22f, h * 0.17f),
        cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
    )
}

private fun DrawScope.drawCodeBracketsGlyph(w: Float, h: Float) {
    val ink = Color.White.copy(alpha = 0.95f)
    val stroke = (w * 0.085f).coerceAtLeast(1.4.dp.toPx())
    val cy = h * 0.58f
    val leftPath = Path().apply {
        moveTo(w * 0.34f, cy - h * 0.12f)
        lineTo(w * 0.20f, cy)
        lineTo(w * 0.34f, cy + h * 0.12f)
    }
    val rightPath = Path().apply {
        moveTo(w * 0.66f, cy - h * 0.12f)
        lineTo(w * 0.80f, cy)
        lineTo(w * 0.66f, cy + h * 0.12f)
    }
    drawPath(leftPath, color = ink, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(rightPath, color = ink, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawLine(
        color = ink,
        start = Offset(w * 0.55f, cy - h * 0.15f),
        end = Offset(w * 0.45f, cy + h * 0.15f),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
    )
}

private fun DrawScope.drawApkCubeGlyph(w: Float, h: Float) {
    val ink = Color.White.copy(alpha = 0.95f)
    val stroke = (w * 0.08f).coerceAtLeast(1.3.dp.toPx())
    val cx = w * 0.50f
    val cy = h * 0.60f
    val rx = w * 0.27f
    val ry = h * 0.12f
    val topY = cy - h * 0.20f
    val botY = cy + h * 0.20f
    val hex = Path().apply {
        moveTo(cx, topY)
        lineTo(cx + rx, cy - ry * 0.4f)
        lineTo(cx + rx, cy + ry * 0.9f)
        lineTo(cx, botY)
        lineTo(cx - rx, cy + ry * 0.9f)
        lineTo(cx - rx, cy - ry * 0.4f)
        close()
    }
    drawPath(hex, color = ink, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawLine(ink, Offset(cx - rx, cy - ry * 0.4f), Offset(cx, cy + ry * 0.2f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(ink, Offset(cx + rx, cy - ry * 0.4f), Offset(cx, cy + ry * 0.2f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(ink, Offset(cx, cy + ry * 0.2f), Offset(cx, botY), strokeWidth = stroke, cap = StrokeCap.Round)
}

private fun DrawScope.drawTopAccentLines(w: Float, h: Float) {
    val lineInk = Color.White.copy(alpha = 0.42f)
    val stroke = (h * 0.048f).coerceAtLeast(1.2.dp.toPx())
    drawLine(lineInk, Offset(w * 0.22f, h * 0.30f), Offset(w * 0.54f, h * 0.30f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(lineInk, Offset(w * 0.22f, h * 0.41f), Offset(w * 0.72f, h * 0.41f), strokeWidth = stroke, cap = StrokeCap.Round)
}

private fun DrawScope.drawDocumentLinesGlyph(w: Float, h: Float) {
    val lineInk = Color.White.copy(alpha = 0.60f)
    val stroke = (h * 0.055f).coerceAtLeast(1.4.dp.toPx())
    drawLine(lineInk, Offset(w * 0.24f, h * 0.42f), Offset(w * 0.76f, h * 0.42f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(lineInk, Offset(w * 0.24f, h * 0.56f), Offset(w * 0.76f, h * 0.56f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(lineInk, Offset(w * 0.24f, h * 0.70f), Offset(w * 0.58f, h * 0.70f), strokeWidth = stroke, cap = StrokeCap.Round)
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
                modifier = Modifier.size(34.dp),
            )
        }
    } else {
        Box(
            modifier = modifier.background(
                Brush.linearGradient(
                    listOf(
                        Color(0xFF1D2235),
                        Color(0xFF141826),
                        Color(0xFF1A1F31),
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
            if (showPlayGlyph) {
                Canvas(modifier = Modifier.size(32.dp)) {
                    val radius = size.minDimension * 0.42f
                    drawPlayGlyph(
                        center = Offset(size.width * 0.52f, size.height * 0.5f),
                        radius = radius,
                        color = Color.White.copy(alpha = 0.88f),
                    )
                }
            }
        }
    }
}
