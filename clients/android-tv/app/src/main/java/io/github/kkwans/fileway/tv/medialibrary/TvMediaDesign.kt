package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import io.github.kkwans.fileway.tv.LocalTvLayout
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayMediaSpace
import io.github.kkwans.fileway.tv.tvTextStyle
import kotlin.math.floor

/** TV roles are measured in window dp and user-scaled sp, never physical output pixels. */
internal object MediaLayout {
    val pageInset: Dp @Composable get() = LocalTvLayout.current.horizontal
    val sectionGap get() = FilewayMediaSpace.Tv.sectionGap
    val itemGap = 15.dp
    val focusGutter = 11.dp
    val radius = 11.dp
    val shape = RoundedCornerShape(radius)
    val rowPadding: PaddingValues @Composable get() = PaddingValues(horizontal = pageInset, vertical = focusGutter)
}

internal object MediaType {
    val workTitle = tvTextStyle(36, 44, FontWeight.Medium)
    val pageTitle = tvTextStyle(23, 32, FontWeight.Medium)
    val sectionTitle = tvTextStyle(18f, 26.5f, FontWeight.Medium)
    val itemTitle = tvTextStyle(14.5f, 21f, FontWeight.Medium)
    val body = tvTextStyle(15.5f, 24f)
    val action = tvTextStyle(15.5f, 22f, FontWeight.Medium)
    val secondary = tvTextStyle(13.5f, 19.6f)
    val badge = tvTextStyle(13, 19, FontWeight.Medium)
}

/** Keep complete cards in the viewport; large text reduces columns instead of shrinking text. */
@Composable
internal fun mediaCardWidth(viewport: Dp, minimum: Dp, maximumColumns: Int, inset: Dp = MediaLayout.pageInset): Dp {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val available = (viewport - inset * 2).coerceAtLeast(1.dp)
    val minimumWidth = minimum * scale
    val columns = floor((available + MediaLayout.itemGap) / (minimumWidth + MediaLayout.itemGap))
        .toInt().coerceIn(1, maximumColumns)
    return (available - MediaLayout.itemGap * (columns - 1)) / columns
}

/** Missing backdrops never borrow an old work's image or stretch a portrait into scenery. */
@Composable
internal fun MediaHeroCanvas(item: TvMediaCard, imageLoader: ImageLoader, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        MediaBackdrop(item.backdrop, imageLoader, Modifier.matchParentSize())
        if (item.backdrop == null && item.poster != null && maxWidth >= 760.dp) {
            MediaArtwork(item.poster, imageLoader, Modifier.align(Alignment.CenterEnd)
                .padding(end = MediaLayout.pageInset, top = 80.dp, bottom = 32.dp)
                .width(176.dp).aspectRatio(2f / 3f).clip(MediaLayout.shape))
        }
    }
}
