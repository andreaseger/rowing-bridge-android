package io.a6.rowingbridge

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.a6.rowingbridge.ui.FinishScreen
import io.a6.rowingbridge.ui.LiveScreen
import io.a6.rowingbridge.ui.RowingBridgeTheme
import io.a6.rowingbridge.ui.SetupScreen
import io.a6.rowingbridge.ui.palette

class MainActivity : ComponentActivity() {
    private val app get() = application as App

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Content() }
    }

    /** Also runs when plugging in the stick opened the app. */
    override fun onResume() {
        super.onResume()
        app.usb.refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        app.usb.refresh()
    }

    @Composable
    private fun Content() {
        val bridge = app.bridge
        val settings by app.settings.settings.collectAsStateWithLifecycle()
        val phase by bridge.phase.collectAsStateWithLifecycle()
        val ant by bridge.ant.collectAsStateWithLifecycle()

        RowingBridgeTheme(settings.theme) {
            SystemBars(dark = palette.dark, hidden = phase is Phase.Live)
            when (val current = phase) {
                is Phase.Setup, is Phase.Connecting -> {
                    SetupScreen(
                        phase = current,
                        settings = settings,
                        ant = ant,
                        bluetooth = app.bluetooth,
                        nearbyRowers = bridge::nearbyRowers,
                        onSettings = app.settings::update,
                        onAllowStick = app.usb::requestPermission,
                        onStart = bridge::start,
                        onCancel = bridge::stop,
                    )
                }

                Phase.Live -> {
                    val view by bridge.live.collectAsStateWithLifecycle()
                    val rowerConnected by bridge.rowerConnected.collectAsStateWithLifecycle()
                    LiveScreen(view, settings, rowerConnected, ant, onStop = bridge::stop)
                }

                is Phase.Finished -> {
                    FinishScreen(current, settings.lapMeters, onNewSession = bridge::newSession)
                }
            }
        }
    }

    /** While rowing, the app takes the whole screen and keeps it on. */
    @Composable
    private fun SystemBars(
        dark: Boolean,
        hidden: Boolean,
    ) {
        val view = LocalView.current
        DisposableEffect(dark, hidden) {
            val controller = WindowInsetsControllerCompat(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            val bars = WindowInsetsCompat.Type.systemBars()
            if (hidden) controller.hide(bars) else controller.show(bars)
            view.keepScreenOn = hidden
            onDispose { view.keepScreenOn = false }
        }
    }
}
