package io.github.kkwans.fileway.tv.medialibrary

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.ImageLoader

internal data class TvMediaFileResult(val id: String, val fileName: String, val card: TvMediaCard)

/** Catalog permission grants a file name and a work reference, never a directory path. */
@Composable
internal fun TvMediaFileHit(file: TvMediaFileResult, imageLoader: ImageLoader, onItem: (String) -> Unit) {
    TvSearchHit("file:${file.id}", "file-result", file.fileName, file.card.title,
        { MediaArtwork(file.card.backdrop ?: file.card.poster, imageLoader, Modifier.fillMaxSize()) },
        { onItem(file.card.id) })
}

@Composable
internal fun TvSearchHit(
    id: String, origin: String, title: String, subtitle: String, image: @Composable () -> Unit, onClick: () -> Unit,
) {
    val binding = LocalTvMediaFocusBinding.current
    val colors = LocalMediaColors.current
    MediaSurface({
        binding?.onOpen?.invoke(id, origin)
        onClick()
    }, Modifier.fillMaxWidth().tvMediaReturnFocus(id, origin), artworkStyle = MediaArtworkStyle.Library) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(94.dp).height(60.dp)) { image() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontSize = 15.sp, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, fontSize = 13.sp, color = colors.secondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
