package io.a6.rowingbridge.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.a6.rowingbridge.GuideBy
import io.a6.rowingbridge.Phase
import io.a6.rowingbridge.Settings
import io.a6.rowingbridge.Targets
import io.a6.rowingbridge.rower.BluetoothFinder
import io.a6.rowingbridge.rower.FoundRower
import io.a6.rowingbridge.session.formatInt
import io.a6.rowingbridge.session.formatMeters
import io.a6.rowingbridge.session.formatPaceShort
import io.a6.rowingbridge.workout.Attempt
import io.a6.rowingbridge.workout.AttemptDetail
import io.a6.rowingbridge.workout.Benchmarks
import io.a6.rowingbridge.workout.Coach
import io.a6.rowingbridge.workout.Workout
import io.a6.rowingbridge.workout.WorkoutType
import io.a6.rowingbridge.workout.abilities
import io.a6.rowingbridge.workout.attempts
import io.a6.rowingbridge.workout.bestAttempt
import io.a6.rowingbridge.workout.changeFrom
import io.a6.rowingbridge.workout.cooperTest
import io.a6.rowingbridge.workout.cooperWatts
import io.a6.rowingbridge.workout.newStepWatts
import io.a6.rowingbridge.workout.paceToWatts
import io.a6.rowingbridge.workout.stepTest
import io.a6.rowingbridge.workout.stepWatts
import io.a6.rowingbridge.workout.wattsToPace
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private val TABLET_MIN_WIDTH = 600.dp
private const val PACE_STEP_SEC = 1

@Composable
fun BenchmarkScreen(
    type: WorkoutType,
    phase: Phase,
    settings: Settings,
    coach: Coach,
    benchmarks: Benchmarks,
    bluetooth: BluetoothFinder,
    nearbyRowers: () -> Flow<List<FoundRower>>,
    onStart: (FoundRower?, Workout?) -> Unit,
    onCancel: () -> Unit,
    onBack: () -> Unit,
) {
    val connecting = phase as? Phase.Connecting
    val error = (phase as? Phase.Setup)?.error
    val abilities =
        remember(coach.profile, settings.targets.paceSec) { coach.profile.abilities(settings.targets.paceSec) }
    val suggestedCooper = remember(benchmarks, abilities) { cooperWatts(benchmarks, abilities) }
    val suggestedPace =
        remember(suggestedCooper) {
            wattsToPace(suggestedCooper).roundToInt().coerceIn(Targets.PACE_RANGE.first, Targets.PACE_RANGE.last)
        }
    var cooperPace by rememberSaveable(type) { mutableStateOf(0) }
    val pace = if (cooperPace == 0) suggestedPace else cooperPace
    var newSteps by rememberSaveable(type) { mutableStateOf(false) }
    val recalculated =
        remember(benchmarks, coach.profile, abilities) { newStepWatts(benchmarks, coach.profile, abilities) }
    val targets =
        remember(benchmarks, abilities, recalculated, newSteps) {
            recalculated?.takeIf { newSteps } ?: stepWatts(benchmarks, abilities)
        }
    val workout =
        remember(type, suggestedCooper, cooperPace, targets) {
            when (type) {
                WorkoutType.COOPER -> {
                    cooperTest(if (cooperPace == 0) suggestedCooper else paceToWatts(cooperPace.toDouble()), abilities)
                }

                else -> {
                    stepTest(targets, abilities)
                }
            }
        }
    val starter = rememberStartAction(bluetooth, settings.rower, nearbyRowers, workout, onStart)

    fun stepPace(delta: Int) {
        cooperPace =
            (pace + delta).coerceIn(Targets.PACE_RANGE.first, Targets.PACE_RANGE.last)
    }

    BackHandler(enabled = connecting != null, onBack = onCancel)
    BackHandler(enabled = connecting == null, onBack = onBack)

    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
            if (maxWidth >= TABLET_MIN_WIDTH) {
                Column(
                    Modifier.fillMaxSize().padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BenchmarkHeader(type.title, onBack)
                    Row(
                        Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        Column(
                            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            PlanCard(workout)
                            BenchmarkInstructions(
                                type,
                                pace,
                                targets,
                                settings,
                                newSteps,
                                onNewSteps = recalculated?.let { { on -> newSteps = on } },
                                onStep = ::stepPace,
                            )
                        }
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            Column(
                                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                ResultsCard(type, benchmarks.attempts(type))
                            }
                            StartArea(
                                connecting,
                                error,
                                onStart = starter.start,
                                onCancel = onCancel,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    BenchmarkHeader(type.title, onBack)
                    PlanCard(workout)
                    BenchmarkInstructions(
                        type,
                        pace,
                        targets,
                        settings,
                        newSteps,
                        onNewSteps = recalculated?.let { { on -> newSteps = on } },
                        onStep = ::stepPace,
                    )
                    ResultsCard(type, benchmarks.attempts(type))
                    StartArea(
                        connecting,
                        error,
                        onStart = starter.start,
                        onCancel = onCancel,
                    )
                }
            }
        }
    }
}

@Composable
private fun BenchmarkHeader(
    title: String,
    onBack: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onBack) { Text("Back") }
        Text(
            title,
            Modifier.padding(start = 4.dp),
            style = MaterialTheme.typography.titleLarge,
            color = palette.ink,
        )
    }
}

@Composable
private fun BenchmarkInstructions(
    type: WorkoutType,
    pace: Int,
    targets: List<Double>,
    settings: Settings,
    newSteps: Boolean,
    onNewSteps: ((Boolean) -> Unit)?,
    onStep: (Int) -> Unit,
) {
    val palette = palette
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = palette.panel),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                when (type) {
                    WorkoutType.COOPER -> {
                        "Warm up, then row 12 minutes as far as you can, then cool down. " +
                            "Start a little slower than you think."
                    }

                    else -> {
                        "Every 2 minutes the target goes up. When you can't hold it any more, " +
                            "tap \"That's my limit\". " +
                            "The steps stay the same every time, so you can compare."
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.muted,
            )
            if (type == WorkoutType.COOPER) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Plus raises the number shown first, so more seconds or more power.
                    val byPower = settings.guideBy == GuideBy.POWER
                    val plus = if (byPower) -PACE_STEP_SEC else PACE_STEP_SEC
                    val paceText = formatPaceShort(pace.toDouble())
                    val wattsText = "${formatInt(paceToWatts(pace.toDouble()))} W"
                    RepeatButton(
                        label = "−",
                        description = if (byPower) "Less power" else "Faster",
                        enabled = pace - plus in Targets.PACE_RANGE,
                        onStep = { onStep(-plus) },
                    )
                    Text(
                        if (byPower) "$wattsText · $paceText" else "$paceText · $wattsText",
                        Modifier.weight(1f),
                        style = NumberStyle.copy(fontSize = 22.sp, color = palette.ink),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                    RepeatButton(
                        label = "+",
                        description = if (byPower) "More power" else "Slower",
                        enabled = pace + plus in Targets.PACE_RANGE,
                        onStep = { onStep(plus) },
                    )
                }
            } else {
                val text =
                    when (settings.guideBy) {
                        GuideBy.POWER -> {
                            targets.joinToString(" · ") { "${formatInt(it)} W" }
                        }

                        GuideBy.PACE -> {
                            targets.joinToString(" · ") { formatPaceShort(wattsToPace(it)) }
                        }
                    }
                Text(text, style = MaterialTheme.typography.bodyMedium, color = palette.ink)
                if (onNewSteps != null) {
                    SwitchRow(
                        "Recalculate the steps",
                        "Fits them to your recent sessions. Later tests then use the new steps.",
                        newSteps,
                        onNewSteps,
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultsCard(
    type: WorkoutType,
    attempts: List<Attempt>,
) {
    val palette = palette
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = palette.panel),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Your results", style = MaterialTheme.typography.titleMedium, color = palette.ink)
            if (attempts.isEmpty()) {
                Text("No results yet", style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                return@Column
            }
            if (attempts.size >= 2) {
                BenchmarkChart(attempts, Modifier.fillMaxWidth().height(130.dp))
            }
            val best = remember(attempts) { bestAttempt(attempts) }
            attempts.forEachIndexed { index, attempt ->
                if (index > 0) HorizontalDivider(color = palette.line.copy(alpha = 0.5f))
                ResultRow(
                    type,
                    attempt,
                    change = changeFrom(attempt, attempts.getOrNull(index + 1)),
                    best = attempt.startedAtMs == best?.startedAtMs,
                )
            }
        }
    }
}

@Composable
private fun ResultRow(
    type: WorkoutType,
    attempt: Attempt,
    change: Double?,
    best: Boolean,
) {
    val palette = palette
    val date =
        remember(attempt.startedAtMs) {
            DateTimeFormatter
                .ofLocalizedDate(FormatStyle.MEDIUM)
                .format(Instant.ofEpochMilli(attempt.startedAtMs).atZone(ZoneId.systemDefault()))
        }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(date, style = MaterialTheme.typography.bodyMedium, color = palette.ink)
            detailText(attempt)?.let { detail ->
                Text(detail, style = MaterialTheme.typography.bodySmall, color = palette.muted)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (best) {
                    Text("best", style = MaterialTheme.typography.labelMedium, color = palette.accent)
                }
                Text(resultText(attempt), style = NumberStyle.copy(fontSize = 20.sp, color = palette.ink))
            }
            val changeColor = if (change != null && change > 0) palette.power else palette.muted
            if (change != null) {
                Text(changeText(change, type), style = MaterialTheme.typography.bodySmall, color = changeColor)
            }
        }
    }
}

@Composable
private fun BenchmarkChart(
    attempts: List<Attempt>,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    Canvas(modifier.semantics { contentDescription = "Results over time" }) {
        val points = attempts.asReversed()
        if (points.size < 2) return@Canvas
        val values = points.map { it.value }
        val low = values.min()
        val high = values.max()
        val pad = max((high - low) * 0.2, max(1.0, high * 0.03))
        val bottom = low - pad
        val top = high + pad
        val radius = 4.dp.toPx()
        val left = radius
        val right = (size.width - radius).coerceAtLeast(left)
        val first = points.first().startedAtMs
        val last = points.last().startedAtMs

        fun x(startedAtMs: Long): Float =
            if (last > first) {
                left + (right - left) * ((startedAtMs - first).toDouble() / (last - first)).toFloat()
            } else {
                left
            }

        fun y(value: Double): Float = (size.height * (1 - (value - bottom) / (top - bottom))).toFloat()

        val offsets = points.map { Offset(x(it.startedAtMs), y(it.value)) }
        drawPath(linePath(offsets), palette.accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        val best = bestAttempt(attempts)
        points.forEachIndexed { index, attempt ->
            val color = if (attempt.startedAtMs == best?.startedAtMs) palette.power else palette.ink
            drawCircle(color, radius, offsets[index])
        }
    }
}

internal fun resultText(attempt: Attempt): String =
    when (attempt.type) {
        WorkoutType.COOPER -> "${formatMeters(attempt.value)} m"
        WorkoutType.STEP_TEST -> "${formatInt(attempt.value)} W"
        else -> formatInt(attempt.value)
    }

internal fun detailText(attempt: Attempt): String? =
    listOfNotNull(detailText(attempt.detail), attempt.maxHeartRate?.let { "max $it bpm" })
        .joinToString(" · ")
        .ifEmpty { null }

internal fun detailText(detail: AttemptDetail): String? =
    when (detail) {
        is AttemptDetail.Cooper -> null
        is AttemptDetail.StepTest -> "step ${detail.step} of ${detail.steps}"
    }

internal fun changeText(
    change: Double,
    type: WorkoutType,
): String {
    val rounded = abs(change).roundToInt()
    val sign =
        when {
            rounded == 0 -> "±"
            change < 0 -> "−"
            else -> "+"
        }
    val value =
        when (type) {
            WorkoutType.COOPER -> "${formatMeters(rounded.toDouble())} m"
            WorkoutType.STEP_TEST -> "$rounded W"
            else -> "$rounded"
        }
    return "$sign$value"
}
