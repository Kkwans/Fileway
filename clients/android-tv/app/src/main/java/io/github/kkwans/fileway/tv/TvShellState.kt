package io.github.kkwans.fileway.tv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class TvDestination(val title: String, val route: TvRoute? = null) {
    HOME("影视"), LIBRARY("片库"), FILES("文件", TvRoute.FILES), PHOTOS("图片", TvRoute.IMAGES),
    FAVORITES("收藏", TvRoute.FAVORITES), SEARCH("搜索"), HISTORY("历史记录", TvRoute.RECENT),
    SETTINGS("设置", TvRoute.SETTINGS)
}

internal fun TvRoute.ribbonDestination(): TvDestination? = when (this) {
    TvRoute.HOME, TvRoute.FILES, TvRoute.VIDEO -> TvDestination.FILES
    TvRoute.IMAGES -> TvDestination.PHOTOS
    TvRoute.FAVORITES -> TvDestination.FAVORITES
    TvRoute.RECENT, TvRoute.RECENT_ACCESS -> TvDestination.HISTORY
    TvRoute.SETTINGS -> TvDestination.SETTINGS
    TvRoute.MUSIC, TvRoute.DOWNLOADS -> null
}

/** The model owns file transactions. Only explicit navigation changes the visible body. */
internal class TvShellState {
    var sessionRevision by mutableLongStateOf(0L)
        private set
    var selected by mutableStateOf<TvDestination?>(TvDestination.HOME)
        private set
    var mediaDestination by mutableStateOf<TvDestination?>(TvDestination.HOME)
        private set
    var ribbonFocused by mutableStateOf(true)
        private set
    var enterRevision by mutableLongStateOf(0L)
        private set
    var topRevision by mutableLongStateOf(0L)
        private set
    var topTarget by mutableStateOf<TvDestination?>(null)

    private var cold = true
    private var awaitingBody = false

    fun reset() {
        sessionRevision++
        selected = TvDestination.HOME
        mediaDestination = TvDestination.HOME
        enterRevision = 0L
        focusRibbon()
        cold = true
    }

    fun showFiles(route: TvRoute) = show(route.ribbonDestination(), media = false)
    fun showSearch() = show(TvDestination.SEARCH, media = false)

    fun showMedia(destination: TvDestination) {
        require(destination.route == null || destination == TvDestination.HISTORY || destination == TvDestination.FAVORITES)
        show(destination, media = true)
    }

    private fun show(destination: TvDestination?, media: Boolean) {
        selected = destination
        mediaDestination = destination.takeIf { media }
        enterBody()
    }

    fun focusRibbon() {
        awaitingBody = false
        cold = false
        topTarget = null
        ribbonFocused = true
        topRevision++
    }

    fun focusRibbonAt(ratio: Float) {
        val clamped = ratio.coerceIn(0f, 1f)
        val destination = when {
            clamped >= 0.90f -> TvDestination.SETTINGS
            clamped >= 0.80f -> TvDestination.HISTORY
            clamped >= 0.68f -> TvDestination.SEARCH
            else -> {
                val primary = listOf(
                    TvDestination.HOME,
                    TvDestination.LIBRARY,
                    TvDestination.FILES,
                    TvDestination.PHOTOS,
                    TvDestination.FAVORITES,
                )
                val idx = ((clamped / 0.68f) * primary.size).toInt().coerceIn(0, primary.lastIndex)
                primary[idx]
            }
        }
        awaitingBody = false
        cold = false
        topTarget = destination
        ribbonFocused = true
        topRevision++
    }

    fun onRibbonFocus(destination: TvDestination, manual: Boolean = false) {
        // During a directory transition the old focused node is disposed before the
        // response arrives. TV may temporarily pick the first focusable tab.
        if (awaitingBody && !manual) return
        awaitingBody = false
        if (manual || destination != selected) cold = false
        ribbonFocused = true
    }

    fun firstContentReady() {
        if (cold && ribbonFocused && mediaDestination == TvDestination.HOME) enterBody()
    }

    fun onBodyFocus() {
        awaitingBody = false
        cold = false
        ribbonFocused = false
    }

    fun enterBody() {
        cold = false
        awaitingBody = true
        ribbonFocused = false
        enterRevision++
    }

    fun onDirectoryChanged() {
        // The old LazyGrid is about to leave composition. Its last focused item
        // belongs to the old page, not to the incoming directory's focus request.
        if (mediaDestination == null && !ribbonFocused) enterBody()
    }
}
