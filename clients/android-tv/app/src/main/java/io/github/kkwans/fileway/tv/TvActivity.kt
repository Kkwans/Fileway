package io.github.kkwans.fileway.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import android.os.SystemClock
import android.view.KeyEvent
import android.view.Window
import android.view.inputmethod.InputMethodManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import kotlinx.coroutines.launch

class TvActivity : ComponentActivity() {
    private lateinit var model: TvModel
    private lateinit var subtitlePicker: TvLocalSubtitlePicker
    private val confirmKeyGuard = TvConfirmKeyGuard()
    private var previousWindowCallback: Window.Callback? = null
    private var guardedWindowCallback: Window.Callback? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.callback?.let { previous ->
            previousWindowCallback = previous
            val guarded = object : Window.Callback by previous {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                    confirmKeyGuard.intercept(event) || previous.dispatchKeyEvent(event)
            }
            guardedWindowCallback = guarded
            window.callback = guarded
        }
        window.decorView.systemUiVisibility = 5894
        model = ViewModelProvider(this)[TvModel::class.java]
        subtitlePicker = TvLocalSubtitlePicker(this, model.media)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                subtitlePicker.afterResume()
                model.updates.reconcileInstall()
            }
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.updates.installerPrompt.collect { if (it != null) model.updates.openInstaller(this@TvActivity) }
            }
        }
        model.remoteGateway.key={code->
            val time=SystemClock.uptimeMillis()
            window.decorView.rootView.dispatchKeyEvent(KeyEvent(time,time,KeyEvent.ACTION_DOWN,code,0))
            window.decorView.rootView.dispatchKeyEvent(KeyEvent(time,time,KeyEvent.ACTION_UP,code,0))
        }
        model.remoteGateway.back={
            val active = model.remoteGateway.activeInput
            val view = window.decorView
            val imm = getSystemService(InputMethodManager::class.java)
            val focusToken = currentFocus?.windowToken ?: view.windowToken
            val imeVisible = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
            when {
                active?.editing == true -> {
                    active.onExitEdit()
                    androidx.core.view.WindowInsetsControllerCompat(window, view).hide(WindowInsetsCompat.Type.ime())
                    imm?.hideSoftInputFromWindow(focusToken, 0)
                }
                imeVisible || currentFocus is android.widget.EditText -> {
                    androidx.core.view.WindowInsetsControllerCompat(window, view).hide(WindowInsetsCompat.Type.ime())
                    imm?.hideSoftInputFromWindow(focusToken, 0)
                    currentFocus?.clearFocus()
                }
                else -> onBackPressedDispatcher.onBackPressed()
            }
        }
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val media by model.media.state.collectAsStateWithLifecycle()
            val playing = media.file != null
            val sessionRevision = model.shell.sessionRevision
            val session = model.context
            val effectiveDark = when (state.display.themeMode) {
                TvThemeMode.DARK -> true
                TvThemeMode.LIGHT -> false
                TvThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            TvDisplayEnvironment(state.display, state.safePercent, playing) {
                TvTheme(effectiveDark) {
                    CompositionLocalProvider(
                        LocalTvRemoteGateway provides model.remoteGateway,
                        LocalTvSubtitlePicker provides subtitlePicker,
                        LocalTvConfirmKeyGuard provides confirmKeyGuard,
                    ) {
                        Box(Modifier.fillMaxSize().then(if (state.connected && session != null) Modifier
                            else Modifier.background(MaterialTheme.colorScheme.background))) {
                            if (!state.connected || session == null) {
                                TvLoginScreen(model)
                            } else {
                                key(sessionRevision, session.owner, session.generation, session.api.identity.deviceSessionId) {
                                    TvSessionShell(model, session, playing, ::finish)
                                    if (playing) TvTheme(dark = true, media = true) { TvMediaScreen(model) }
                                }
                            }
                            TvPairingScreen(model)
                        }
                    }
                }
            }
        }
    }
    override fun onStart(){super.onStart();model.foreground()}
    override fun onStop() { subtitlePicker.beforeStop(); model.pause(); super.onStop() }
    override fun onDestroy(){
        guardedWindowCallback?.let { if (window.callback === it) window.callback = previousWindowCallback }
        guardedWindowCallback = null
        previousWindowCallback = null
        confirmKeyGuard.clear();model.remoteGateway.key=null;model.remoteGateway.back=null;super.onDestroy()
    }
}
