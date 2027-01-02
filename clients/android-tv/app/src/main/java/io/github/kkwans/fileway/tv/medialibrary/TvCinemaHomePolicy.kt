package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.kkwans.fileway.tv.TvLayout
import kotlin.math.ceil

/** All home rows share the same poster and title slots, including continue-watching. */
internal data class CinemaHomeLayout(
    val columns: Int, val posterWidth: Dp, val titleHeight: Dp, val showMetadata: Boolean,
    val showPlot: Boolean, val actionGap: Dp, val shelfGap: Dp,
) {
    companion object {
        val navigation = 49.dp
        val posterGap = 15.dp
        val headingGap = 13.dp
    }
}

internal fun cinemaHomeLayout(layout: TvLayout, fontScale: Float, homeColumnsOverride: Int = 0): CinemaHomeLayout {
    val scale = fontScale.coerceAtLeast(.9f)
    val width = layout.contentWidth
    val available = layout.height - layout.vertical * 2 - CinemaHomeLayout.navigation
    val short = available < 425.dp * scale
    val actionGap = if (short) 6.dp else 12.dp
    val shelfGap = if (short) 8.dp else 16.dp
    // Actions, shelf heading (34dp actual tab bar), focus-ring clearance, poster label and inter-group spacing.
    val space = available - 48.dp - shelfGap - 34.dp * scale - CinemaHomeLayout.headingGap -
        8.dp - 22.dp * scale - actionGap
    val minimumTitle = 40.dp * scale
    val maxPoster = ((space - minimumTitle) * (2f / 3f)).coerceAtLeast(32.dp)
    val gap = CinemaHomeLayout.posterGap
    val fitting = ((width + gap) / (107.dp * scale.coerceAtLeast(1f) + gap)).toInt().coerceIn(1, 8)
    val columns = if (homeColumnsOverride in 5..9) homeColumnsOverride
        else maxOf(fitting, ceil((width + gap) / (maxPoster + gap)).toInt()).coerceAtMost(12)
    val posterWidth = minOf(maxPoster, (width - gap * (columns - 1)) / columns).coerceAtLeast(1.dp)
    val summary = space - posterWidth * 1.5f
    val metadata = 21.dp * scale
    val plot = 24.dp * scale + 4.dp
    val showMetadata = summary >= minimumTitle + metadata
    val showPlot = summary >= minimumTitle + metadata + plot
    val title = summary - (if (showMetadata) metadata else 0.dp) - (if (showPlot) plot else 0.dp)
    return CinemaHomeLayout(columns, posterWidth, title.coerceIn(1.dp, 72.dp), showMetadata, showPlot, actionGap, shelfGap)
}

internal enum class CinemaHomeZone { ACTIONS, TABS, CARD }
internal enum class CinemaHomeMove { RIBBON, ACTIONS, TABS, CARD, STAY }

internal fun cinemaHomeVertical(up: Boolean, zone: CinemaHomeZone, hasTabs: Boolean): CinemaHomeMove = when {
    up && zone == CinemaHomeZone.ACTIONS -> CinemaHomeMove.RIBBON
    up && zone == CinemaHomeZone.TABS -> CinemaHomeMove.ACTIONS
    up && zone == CinemaHomeZone.CARD -> if (hasTabs) CinemaHomeMove.TABS else CinemaHomeMove.ACTIONS
    !up && zone == CinemaHomeZone.ACTIONS -> if (hasTabs) CinemaHomeMove.TABS else CinemaHomeMove.CARD
    !up && zone == CinemaHomeZone.TABS -> CinemaHomeMove.CARD
    else -> CinemaHomeMove.STAY
}

/** A known item wins over its former index. A new band starts in the nearest visible column. */
internal fun CinemaBand.restoreIndex(savedId: String?, savedPosition: Int?, column: Int): Int =
    find(savedId).takeIf { it >= 0 } ?: (savedPosition ?: column).coerceIn(shelf.items.indices)
