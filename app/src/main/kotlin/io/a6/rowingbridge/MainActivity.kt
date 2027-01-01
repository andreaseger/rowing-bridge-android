package io.a6.rowingbridge

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.a6.rowingbridge.ui.BenchmarkScreen
import io.a6.rowingbridge.ui.FinishScreen
import io.a6.rowingbridge.ui.GuidedScreen
import io.a6.rowingbridge.ui.LiveScreen
import io.a6.rowingbridge.ui.PlanScreen
import io.a6.rowingbridge.ui.RowingBridgeTheme
import io.a6.rowingbridge.ui.SetupScreen
import io.a6.rowingbridge.ui.palette
import io.a6.rowingbridge.workout.WorkoutType
import io.a6.rowingbridge.workout.maxHeartRate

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
        val coach by app.coach.collectAsStateWithLifecycle()
        val benchmarks by app.benchmarks.collectAsStateWithLifecycle()
        var planning by rememberSaveable { mutableStateOf(false) }
        var benchmark by rememberSaveable { mutableStateOf<WorkoutType?>(null) }
        LaunchedEffect(phase) {
            if (phase is Phase.Live) {
                planning = false
                benchmark = null
            }
        }

        RowingBridgeTheme(settings.theme) {
            SystemBars(
                dark = palette.dark,
                hidden = phase is Phase.Live,
                keepScreenOn = phase is Phase.Live || phase is Phase.Connecting,
            )
            when (val current = phase) {
                is Phase.Setup, is Phase.Connecting -> {
                    val selectedBenchmark = benchmark
                    if (selectedBenchmark != null) {
                        BenchmarkScreen(
                            type = selectedBenchmark,
                            phase = current,
                            settings = settings,
                            coach = coach,
                            benchmarks = benchmarks,
                            bluetooth = app.bluetooth,
                            nearbyRowers = bridge::nearbyRowers,
                            onStart = bridge::start,
                            onCancel = bridge::stop,
                            onBack = { benchmark = null },
                        )
                    } else if (planning) {
                        PlanScreen(
                            phase = current,
                            settings = settings,
                            coach = coach,
                            benchmarks = benchmarks,
                            bluetooth = app.bluetooth,
                            nearbyRowers = bridge::nearbyRowers,
                            onSettings = app.settings::update,
                            onBenchmark = { benchmark = it },
                            onStart = bridge::start,
                            onCancel = bridge::stop,
                            onBack = { planning = false },
                        )
                    } else {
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
                            onPlan = { planning = true },
                        )
                    }
                }

                Phase.Live -> {
                    val view by bridge.live.collectAsStateWithLifecycle()
                    val guide by bridge.guide.collectAsStateWithLifecycle()
                    val rowerConnected by bridge.rowerConnected.collectAsStateWithLifecycle()
                    val guided = guide
                    if (guided != null) {
                        GuidedScreen(
                            guided,
                            view,
                            settings,
                            rowerConnected,
                            ant,
                            onAllowStick = app.usb::requestPermission,
                            onStop = bridge::stop,
                            onSkip = bridge::skipToCooldown,
                        )
                    } else {
                        LiveScreen(
                            view,
                            settings,
                            rowerConnected,
                            ant,
                            onAllowStick = app.usb::requestPermission,
                            onStop = bridge::stop,
                        )
                    }
                }

                is Phase.Finished -> {
                    FinishScreen(
                        current,
                        settings.lapMeters,
                        settings.guideBy,
                        benchmarks,
                        knownMaxHeartRate = maxHeartRate(coach, benchmarks)?.bpm,
                        onNewSession = bridge::newSession,
                        onEffort = { effort -> app.setEffort(current.result.startedAtMs, effort) },
                    )
                }
            }
        }
    }

    /** Rowing takes the whole screen. It stays on, also because Android pauses the search when it is off. */
    @Composable
    private fun SystemBars(
        dark: Boolean,
        hidden: Boolean,
        keepScreenOn: Boolean,
    ) {
        val view = LocalView.current
        LaunchedEffect(dark, hidden, keepScreenOn) {
            val controller = WindowInsetsControllerCompat(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            val bars = WindowInsetsCompat.Type.systemBars()
            if (hidden) controller.hide(bars) else controller.show(bars)
            // Not View.keepScreenOn: after returning to the app, turning that off has no effect.
            val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            if (keepScreenOn) window.addFlags(flag) else window.clearFlags(flag)
        }
    }
}
