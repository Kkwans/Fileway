package io.github.kkwans.nasfilebrowser.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.data.AppSkinPreference
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayAppTheme

/** The application and its ordinary overlays share one Fileway design system. */
@Composable fun ClientTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    val skin by remember(context) { AppSkinPreference.observe(context) }.collectAsStateWithLifecycle()
    FilewayAppTheme(darkTheme, skin, content)
}
