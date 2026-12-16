package io.github.kkwans.nasfilebrowser

import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import io.github.kkwans.nasfilebrowser.ui.LocalPlayerPictureInPicture
import io.github.kkwans.nasfilebrowser.ui.PlayerPictureInPicture
import androidx.compose.foundation.layout.fillMaxSize
import android.graphics.Color
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.core.view.WindowCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kkwans.nasfilebrowser.data.AppTheme
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import io.github.kkwans.nasfilebrowser.app.ClientModel
import io.github.kkwans.nasfilebrowser.app.mediaKey
import io.github.kkwans.nasfilebrowser.ui.ClientApp
import io.github.kkwans.nasfilebrowser.ui.ClientTheme
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayDarkCanvasOwner
import io.github.kkwans.nasfilebrowser.ui.LocalFilewayLightStatusIconsOwner
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayDetailFullscreenOwner
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalFilewayWindowLayout
import io.github.kkwans.nasfilebrowser.ui.adaptive.LocalTabletLayoutConfig
import io.github.kkwans.nasfilebrowser.ui.adaptive.TabletLayoutPreferences
import io.github.kkwans.nasfilebrowser.ui.adaptive.rememberFilewayWindowLayout

class MainActivity : ComponentActivity() {
    internal val transientFeedback = io.github.kkwans.nasfilebrowser.ui.FilewayFeedback()
    private val model: ClientModel by viewModels()
    private lateinit var pictureInPicture: PlayerPictureInPicture
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pictureInPicture = PlayerPictureInPicture(this, model)
        lifecycleScope.launch {
            combine(model.player.state, model.state, model.playbackPreferences.autoPictureInPicture) { player, client, auto ->
                listOf(client.selected?.mediaKey, player.mediaGeneration, player.playing, player.width, player.height,
                    player.firstFrameRendered, player.error, player.seekable, auto)
            }.distinctUntilChanged().collect { pictureInPicture.update() }
        }
        enableEdgeToEdge()
        openIntent(intent)
        setContent {
            val appearance by model.appearance.state.collectAsStateWithLifecycle()
            val client by model.state.collectAsStateWithLifecycle()
            val windowLayout = rememberFilewayWindowLayout()
            val tabletConfig by TabletLayoutPreferences.observe(applicationContext).collectAsStateWithLifecycle()
            // Local viewers need dark bars without turning their parent page dark.
            // Owner tokens also make nested/overlapping lifetimes safe on disposal.
            val darkCanvasOwners = remember { mutableStateMapOf<Any, Unit>() }
            val registerDarkCanvas = remember {
                { owner: Any, active: Boolean ->
                    if (active) darkCanvasOwners[owner] = Unit else darkCanvasOwners.remove(owner)
                    Unit
                }
            }
            val detailFullscreenOwners = remember { mutableStateMapOf<Any, Unit>() }
            val registerDetailFullscreen = remember {
                { owner: Any, active: Boolean ->
                    if (active) detailFullscreenOwners[owner] = Unit else detailFullscreenOwners.remove(owner)
                    Unit
                }
            }
            val darkCanvas = darkCanvasOwners.isNotEmpty()
            val statusIconOwners = remember { mutableStateMapOf<Any, Boolean>() }
            val registerStatusIcons = remember {
                { owner: Any, light: Boolean? ->
                    if (light == null) statusIconOwners.remove(owner) else statusIconOwners[owner] = light
                    Unit
                }
            }
            val detailFullscreen = detailFullscreenOwners.isNotEmpty()
            val dark = when (appearance.theme) {
                AppTheme.SYSTEM -> isSystemInDarkTheme()
                AppTheme.LIGHT -> false
                AppTheme.DARK -> true
            }
            // On compact phones, or in tablet fullscreen immersive mode, the viewer owns the global system bars;
            // non-fullscreen tablet viewers follow host background / LocalFilewayDarkCanvasOwner.
            val viewerOwnsGlobalBars = (windowLayout.isCompact || detailFullscreen) &&
                (client.selected != null || client.image != null)
            // Read media state during composition, not only inside an effect;
            // otherwise entering the viewer does not invalidate this scope.
            val lightBars = !dark && !viewerOwnsGlobalBars && !darkCanvas
            val lightStatusBars = if (viewerOwnsGlobalBars || darkCanvas) false
                else statusIconOwners.values.lastOrNull()?.let { !it } ?: lightBars
            DisposableEffect(lightBars, lightStatusBars) {
                val navigationStyle = if (lightBars) SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    else SystemBarStyle.dark(Color.TRANSPARENT)
                val statusStyle = if (lightStatusBars) SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    else SystemBarStyle.dark(Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = statusStyle, navigationBarStyle = navigationStyle)
                // Compose paints the surface behind the gesture area. Do not
                // let a separate system contrast scrim turn it into a gray strip.
                window.isNavigationBarContrastEnforced = false
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = lightStatusBars
                bars.isAppearanceLightNavigationBars = lightBars
                onDispose { }
            }
            androidx.compose.runtime.SideEffect {
                window.isNavigationBarContrastEnforced = false
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = lightStatusBars
                bars.isAppearanceLightNavigationBars = lightBars
            }
            CompositionLocalProvider(
                LocalFilewayWindowLayout provides windowLayout,
                LocalTabletLayoutConfig provides tabletConfig,
                LocalFilewayDarkCanvasOwner provides registerDarkCanvas,
                LocalFilewayLightStatusIconsOwner provides registerStatusIcons,
                LocalFilewayDetailFullscreenOwner provides registerDetailFullscreen,
                LocalPlayerPictureInPicture provides pictureInPicture,
            ) {
                ClientTheme(darkTheme = dark) {
                    androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        io.github.kkwans.nasfilebrowser.ui.FilewayTvHost(model) { ClientApp(model) }
                    }
                }
            }
        }
        // Theme.Material's native content parent consumes Insets via fitsSystemWindows.
        // Compose owns those Insets; prevent duplicate native padding after recreation.
        (findViewById<android.view.View>(android.R.id.content).parent as? android.view.View)
            ?.fitsSystemWindows = false
    }
    override fun onStart() { super.onStart(); model.foreground(true) }
    private fun openIntent(intent: android.content.Intent) {
        if (intent.getBooleanExtra("open_downloads", false)) { intent.removeExtra("open_downloads"); model.openDownloads() }
        if (intent.getBooleanExtra("open_uploads", false)) { intent.removeExtra("open_uploads"); model.openUploads() }
    }
    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); setIntent(intent); openIntent(intent) }
    override fun onResume() { super.onResume(); pictureInPicture.resumed() }
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (android.os.Build.VERSION.SDK_INT < 31 && model.playbackPreferences.autoPictureInPicture.value && model.player.state.value.playing)
            pictureInPicture.enter()
    }
    override fun onPictureInPictureModeChanged(value: Boolean, configuration: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(value, configuration)
        pictureInPicture.modeChanged(value)
    }
    @androidx.annotation.RequiresApi(31)
    override fun onPictureInPictureUiStateChanged(state: android.app.PictureInPictureUiState) {
        super.onPictureInPictureUiStateChanged(state)
        if (android.os.Build.VERSION.SDK_INT >= 35) pictureInPicture.transition(state.isTransitioningToPip)
    }
    override fun onDestroy() { pictureInPicture.dispose(); super.onDestroy() }
    override fun onStop() { model.foreground(false); model.pausePlayback(); super.onStop() }
}
