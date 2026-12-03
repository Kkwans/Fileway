package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.runtime.staticCompositionLocalOf

/** A foreground surface can request light status icons without changing navigation-bar contrast.
 * Null releases its ownership and restores the host theme. */
internal val LocalFilewayLightStatusIconsOwner = staticCompositionLocalOf<(Any, Boolean?) -> Unit> { { _, _ -> } }
