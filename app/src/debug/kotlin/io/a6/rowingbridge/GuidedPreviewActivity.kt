package io.a6.rowingbridge

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.a6.rowingbridge.rower.Telemetry
import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.session.SessionTracker
import io.a6.rowingbridge.ui.FinishScreen
import io.a6.rowingbridge.ui.GuidedScreen
import io.a6.rowingbridge.ui.LiveScreen
import io.a6.rowingbridge.ui.RowingBridgeTheme
import io.a6.rowingbridge.workout.Abilities
import io.a6.rowingbridge.workout.Benchmarks
import io.a6.rowingbridge.workout.Cue
import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.MaxHeartRate
import io.a6.rowingbridge.workout.Reading
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.Workout
import io.a6.rowingbridge.workout.WorkoutEngine
import io.a6.rowingbridge.workout.WorkoutType
import io.a6.rowingbridge.workout.cooperTest
import io.a6.rowingbridge.workout.plan
import io.a6.rowingbridge.workout.stepTest
import io.a6.rowingbridge.workout.stepTestWatts
import io.a6.rowingbridge.workout.wattsToPace
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.exp
import kotlin.math.roundToInt

/** Debug-only preview of a [PreviewScreen] at any moment of a simulated 5,000 m workout. */
class GuidedPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val screen = enumExtra("screen", PreviewScreen.GUIDED)
        if (screen != PreviewScreen.FINISH) {
            WindowCompat.getInsetsController(window, window.decorView).run {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        val startAt = intent.getIntExtra("at", 0).coerceAtLeast(0).toDouble()
        val guideBy = enumExtra("by", GuideBy.POWER)
        val guideView = enumExtra("view", GuideView.TRACK)
        val type = enumExtra("type", WorkoutType.REPEATS_500)
        val light = intent.getBooleanExtra("light", false)
        val slow = intent.getBooleanExtra("slow", false)
        val settings =
            Settings(
                guideBy = guideBy,
                guideView = guideView,
                beeps = false,
                theme = if (light) ThemeMode.LIGHT else ThemeMode.DARK,
            )
        val abilities = Abilities(112.0, 150.0)
        val workout =
            when (type) {
                WorkoutType.COOPER -> {
                    cooperTest(150.0, abilities)
                }

                WorkoutType.STEP_TEST -> {
                    stepTest(stepTestWatts(abilities), abilities)
                }

                else -> {
                    plan(type, Goal.Distance(5000), abilities)
                }
            }
        setContent {
            RowingBridgeTheme(settings.theme) {
                val simulation = remember { PreviewSimulation(workout, slow) }
                if (screen == PreviewScreen.FINISH) {
                    val finished = remember { simulation.finish() }
                    Surface {
                        FinishScreen(
                            finished,
                            settings.lapMeters,
                            settings.guideBy,
                            Benchmarks(),
                            onNewSession = {},
                            onEffort = {},
                        )
                    }
                    return@RowingBridgeTheme
                }
                var snapshot by remember { mutableStateOf<Pair<GuideState, LiveView>?>(null) }
                LaunchedEffect(Unit) {
                    snapshot = simulation.runTo(startAt)
                    while (isActive) {
                        delay(STEP_MS)
                        snapshot = simulation.step(STEP_SEC)
                    }
                }
                snapshot?.let { (state, view) ->
                    if (screen == PreviewScreen.LIVE) {
                        LiveScreen(view, settings, true, AntStatus.ON_AIR, onAllowStick = {}, onStop = {})
                        return@let
                    }
                    GuidedScreen(
                        state = state,
                        view = view,
                        settings = settings,
                        rowerConnected = true,
                        ant = AntStatus.ON_AIR,
                        onAllowStick = {},
                        onStop = {},
                        onSkip = { snapshot = simulation.skip() },
                    )
                }
            }
        }
    }

    private inline fun <reified T : Enum<T>> enumExtra(
        name: String,
        default: T,
    ): T =
        intent
            .getStringExtra(name)
            ?.let { value -> enumValues<T>().firstOrNull { it.name.equals(value, ignoreCase = true) } }
            ?: default

    private companion object {
        const val STEP_SEC = 0.25
        const val STEP_MS = 250L
    }
}

private enum class PreviewScreen { GUIDED, LIVE, FINISH }

private class PreviewSimulation(
    workout: Workout,
    private val slow: Boolean,
) {
    private val tracker = SessionTracker().apply { heartRate = 140 }
    private val engine = WorkoutEngine(workout, maxHeartRate = MaxHeartRate(185, tested = true))
    private var heartRate = 140.0
    private var guide = engine.update(Reading(0.0, 0.0, 0, 0.0, 0.0))
    private var timeSec = 0.0
    private var distanceM = 0.0
    private var strokes = 0
    private var strokeClock = 0.0
    private var watts =
        workout.steps
            .first()
            .target.watts
    private var spm =
        workout.steps
            .first()
            .target.spm
            .toDouble()

    fun runTo(seconds: Double): Pair<GuideState, LiveView> {
        var snapshot = guide to tracker.live()
        while (guide.timeSec < seconds && tracker.elapsedSec < seconds + 5.0) {
            snapshot = step(PREVIEW_STEP_SEC)
        }
        return snapshot
    }

    fun finish(): Phase.Finished {
        while (guide.cue != Cue.DONE && timeSec < MAX_SEC) step(PREVIEW_STEP_SEC)
        return Phase.Finished(tracker.finish(), recording = null, workout = engine.record())
    }

    fun skip(): Pair<GuideState, LiveView> {
        engine.skipToCooldown()?.let { guide = it }
        return guide to tracker.live()
    }

    fun step(dt: Double): Pair<GuideState, LiveView> {
        val step = guide.step
        val target = step.target
        val fading = slow && step.kind == StepKind.WORK && guide.progress > 0.5
        val goalWatts = if (fading) target.watts * 0.85 else target.watts
        val blend = minOf(1.0, dt * 0.8)
        watts += (goalWatts - watts) * blend
        spm += (target.spm - spm) * blend
        timeSec += dt
        val pace = if (watts > 0) wattsToPace(watts) else 0.0
        val speed = if (pace > 0 && pace.isFinite()) 500.0 / pace else 0.0
        distanceM += speed * dt
        strokeClock += spm * dt / 60.0
        if (strokeClock >= 1.0) {
            strokeClock -= 1.0
            strokes++
        }
        val heartTarget =
            when (step.kind) {
                StepKind.WORK -> 170.0
                StepKind.EASY -> 115.0
                else -> 140.0
            }
        heartRate += (heartTarget - heartRate) * (1 - exp(-dt / HEART_RATE_TAU_SEC))
        tracker.heartRate = heartRate.roundToInt()
        tracker.add(
            Telemetry(
                timeMs = (timeSec * 1000).toLong(),
                strokeRate = spm,
                strokes = strokes,
                distanceM = distanceM,
                paceSec = pace,
                watts = watts,
            ),
        )
        if (tracker.started) {
            guide =
                engine.update(
                    Reading(
                        timeSec = tracker.elapsedSec,
                        distanceM = tracker.distanceM,
                        strokes = tracker.strokes,
                        watts = tracker.watts,
                        spm = tracker.spm,
                        heartRate = tracker.heartRate,
                    ),
                )
        }
        return guide to tracker.live()
    }

    private companion object {
        const val PREVIEW_STEP_SEC = 0.25
        const val MAX_SEC = 7200.0
        const val HEART_RATE_TAU_SEC = 30.0
    }
}
