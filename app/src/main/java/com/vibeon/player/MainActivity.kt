package com.vibeon.player

import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.media3.common.util.UnstableApi
import com.vibeon.player.data.AppSettings
import com.vibeon.player.data.BackgroundMode
import com.vibeon.player.data.SettingsRepository
import com.vibeon.player.player.PlayerPipState
import com.vibeon.player.player.RemoteKeyRouter
import com.vibeon.player.ui.VibeOnNavHost
import com.vibeon.player.ui.permission.StoragePermissionGate
import com.vibeon.player.ui.theme.VibeOnTheme
import com.vibeon.player.ui.theme.isDark

@UnstableApi
class MainActivity : FragmentActivity() {

    private val settingsRepo by lazy { SettingsRepository(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by settingsRepo.settings.collectAsState(initial = AppSettings())
            val darkTheme = settings.themeMode.isDark()

            // Keep the system bar icon contrast in step with the active theme.
            val view = LocalView.current
            SideEffect {
                WindowCompat.getInsetsController(window, view)
                    .isAppearanceLightStatusBars = !darkTheme
            }

            VibeOnTheme(themeMode = settings.themeMode, accent = settings.accent) {
                // Gate the whole app behind All-Files-Access; tabs render once granted.
                StoragePermissionGate {
                    VibeOnNavHost(modifier = Modifier.fillMaxSize())
                }
            }
        }
    }

    /** Enter Picture-in-Picture when leaving the app while a video is playing and PIP mode is set. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (settingsRepo.current().backgroundMode == BackgroundMode.PIP &&
            PlayerPipState.active && PlayerPipState.playing && !PlayerPipState.isCasting
        ) {
            runCatching { enterPictureInPictureMode(pipParams()) }
        }
    }

    /** Offers hardware keys (e.g. a Bluetooth remote) to the open player first; see [RemoteKeyRouter]. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        RemoteKeyRouter.handler?.invoke(event) == true || super.dispatchKeyEvent(event)

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        PlayerPipState.inPip.value = isInPictureInPictureMode
    }

    private fun pipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        val w = PlayerPipState.videoWidth
        val h = PlayerPipState.videoHeight
        if (w > 0 && h > 0) {
            // PIP only accepts ratios within ~0.418..2.39; clamp so extreme videos still qualify.
            val ratio = (w.toFloat() / h.toFloat()).coerceIn(0.42f, 2.38f)
            builder.setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
        }
        return builder.build()
    }
}
