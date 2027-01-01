package io.a6.rowingbridge.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.a6.rowingbridge.GoalKind
import io.a6.rowingbridge.GuideBy
import io.a6.rowingbridge.GuideView
import io.a6.rowingbridge.Phase
import io.a6.rowingbridge.Planning
import io.a6.rowingbridge.Settings
import io.a6.rowingbridge.rower.BluetoothFinder
import io.a6.rowingbridge.rower.FoundRower
import io.a6.rowingbridge.session.formatInt
import io.a6.rowingbridge.session.formatMeters
import io.a6.rowingbridge.session.formatPaceShort
import io.a6.rowingbridge.workout.Abilities
import io.a6.rowingbridge.workout.Attempt
import io.a6.rowingbridge.workout.AttemptDetail
import io.a6.rowingbridge.workout.Benchmarks
import io.a6.rowingbridge.workout.Coach
import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.Planner
import io.a6.rowingbridge.workout.Profile
import io.a6.rowingbridge.workout.StepEnd
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.Suggestion
import io.a6.rowingbridge.workout.Workout
import io.a6.rowingbridge.workout.WorkoutType
import io.a6.rowingbridge.workout.attempts
import io.a6.rowingbridge.workout.benchmark
import io.a6.rowingbridge.workout.changeFrom
import io.a6.rowingbridge.workout.intervals
import io.a6.rowingbridge.workout.maxHeartRate
import io.a6.rowingbridge.workout.plan
import io.a6.rowingbridge.workout.planTuningLine
import io.a6.rowingbridge.workout.previousAttempt
import io.a6.rowingbridge.workout.suggest
import io.a6.rowingbridge.workout.wattsToPace
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val TABLET_MIN_WIDTH = 600.dp
private val BAR_GAP = 1.dp
private val BAR_RADIUS = 2.dp
private const val METERS_PER_500 = 500.0
private const val ADJUST_PERCENT = 100.0
private const val DISTANCE_SUMMARY_ROUNDING_M = 100
private const val HOLD_START_MS = 400L
private const val HOLD_REPEAT_MS = 90L
private const val DASH = "–"

internal data class StepEstimate(
    val kind: StepKind,
    val durationSec: Double,
    val distanceM: Double,
    val watts: Double,
)

@Composable
fun PlanScreen(
    phase: Phase,
    settings: Settings,
    coach: Coach,
    benchmarks: Benchmarks,
    bluetooth: BluetoothFinder,
    nearbyRowers: () -> Flow<List<FoundRower>>,
    onSettings: ((Settings) -> Settings) -> Unit,
    onBenchmark: (WorkoutType) -> Unit,
    onStart: (FoundRower?, Workout?) -> Unit,
    onCancel: () -> Unit,
    onBack: () -> Unit,
) {
    val connecting = phase as? Phase.Connecting
    val error = (phase as? Phase.Setup)?.error
    val planning = settings.planning
    val goal = planning.goal()
    var surpriseSeed by rememberSaveable { mutableStateOf(0L) }
    val knownMaxHeartRate = maxHeartRate(coach, benchmarks)?.bpm
    val suggestions =
        remember(coach, settings.targets.paceSec, knownMaxHeartRate) {
            WorkoutType.entries.filterNot { it.benchmark }.associateWith { type ->
                coach.suggest(type, settings.targets.paceSec, knownMaxHeartRate)
            }
        }
    val plans =
        remember(goal, suggestions, planning.adjustments, surpriseSeed) {
            suggestions.mapValues { (type, suggestion) ->
                val base = suggestion.abilities
                val factor = 1.0 + planning.adjustment(type) / ADJUST_PERCENT
                plan(
                    type,
                    goal,
                    Abilities(base.steadyWatts * factor, base.intervalWatts * factor),
                    if (type == WorkoutType.SURPRISE) surpriseSeed else 0L,
                )
            }
        }
    val selectedType = planning.type.takeUnless { it.benchmark } ?: WorkoutType.STEADY
    val selected = plans.getValue(selectedType)
    val suggestion = suggestions.getValue(selectedType)
    val selectType: (WorkoutType) -> Unit = { type ->
        if (type == WorkoutType.SURPRISE && type == selectedType) {
            surpriseSeed++
        } else {
            onSettings { it.copy(planning = it.planning.copy(type = type)) }
        }
    }
    val starter = rememberStartAction(bluetooth, settings.rower, nearbyRowers, selected, onStart)

    BackHandler(enabled = connecting != null, onBack = onCancel)
    BackHandler(enabled = connecting == null, onBack = onBack)

    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
            if (maxWidth >= TABLET_MIN_WIDTH) {
                Column(
                    Modifier.fillMaxSize().padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlanHeader(onBack)
                    Row(
                        Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        Column(
                            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            GoalSection(planning, onSettings)
                            WorkoutChoices(
                                selectedType,
                                plans,
                                onSelect = selectType,
                            )
                            BenchmarksSection(benchmarks, onBenchmark)
                        }
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            Column(
                                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                PlanCard(selected)
                                TargetsCard(selectedType, settings, suggestion, onSettings)
                                SessionsCard(coach.profile)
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
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    PlanHeader(onBack)
                    GoalSection(planning, onSettings)
                    WorkoutChoices(
                        selectedType,
                        plans,
                        onSelect = selectType,
                    )
                    BenchmarksSection(benchmarks, onBenchmark)
                    PlanCard(selected)
                    TargetsCard(selectedType, settings, suggestion, onSettings)
                    SessionsCard(coach.profile)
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

private fun Planning.goal(): Goal =
    when (goalKind) {
        GoalKind.DISTANCE -> Goal.Distance(distanceM)
        GoalKind.TIME -> Goal.Time(timeMin * 60)
    }

@Composable
private fun PlanHeader(onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onBack) { Text("Back") }
        Text(
            "Plan a workout",
            Modifier.padding(start = 4.dp),
            style = MaterialTheme.typography.titleLarge,
            color = palette.ink,
        )
    }
}

@Composable
private fun GoalSection(
    planning: Planning,
    onSettings: ((Settings) -> Settings) -> Unit,
) {
    val palette = palette
    val distance = planning.goalKind == GoalKind.DISTANCE
    val minValue = if (distance) Planner.MIN_DISTANCE_M else Planner.MIN_TIME_SEC / 60
    val maxValue = if (distance) Planner.MAX_DISTANCE_M else Planner.MAX_TIME_SEC / 60
    val value = if (distance) planning.distanceM else planning.timeMin

    fun step(delta: Int) {
        onSettings { settings ->
            val current = settings.planning
            val updated =
                when (current.goalKind) {
                    GoalKind.DISTANCE -> {
                        current.copy(
                            distanceM =
                                (current.distanceM + delta * Planning.DISTANCE_STEP_M)
                                    .coerceIn(Planner.MIN_DISTANCE_M, Planner.MAX_DISTANCE_M),
                        )
                    }

                    GoalKind.TIME -> {
                        current.copy(
                            timeMin =
                                (current.timeMin + delta * Planning.TIME_STEP_MIN)
                                    .coerceIn(Planner.MIN_TIME_SEC / 60, Planner.MAX_TIME_SEC / 60),
                        )
                    }
                }
            settings.copy(planning = updated)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Segments(
            options = GoalKind.entries,
            selected = planning.goalKind,
            label = { if (it == GoalKind.DISTANCE) "Distance" else "Time" },
            onSelect = { kind ->
                onSettings { it.copy(planning = it.planning.copy(goalKind = kind)) }
            },
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RepeatButton(
                label = "−",
                description = if (distance) "Decrease distance" else "Decrease time",
                enabled = value > minValue,
                onStep = { step(-1) },
            )
            Text(
                if (distance) "${formatMeters(planning.distanceM.toDouble())} m" else "${planning.timeMin} min",
                Modifier.weight(1f),
                style = NumberStyle.copy(fontSize = 34.sp, color = palette.ink),
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            RepeatButton(
                label = "+",
                description = if (distance) "Increase distance" else "Increase time",
                enabled = value < maxValue,
                onStep = { step(1) },
            )
        }
    }
}

@Composable
internal fun RepeatButton(
    label: String,
    description: String,
    enabled: Boolean,
    onStep: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val step by rememberUpdatedState(onStep)
    var repeated by remember { mutableStateOf(false) }

    LaunchedEffect(pressed) {
        if (pressed) {
            repeated = false
            delay(HOLD_START_MS)
            while (true) {
                repeated = true
                step()
                delay(HOLD_REPEAT_MS)
            }
        }
    }

    Box(
        modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(if (enabled) palette.raised else palette.track)
            .border(1.dp, palette.line, CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = { if (!repeated) step() },
            ).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            Modifier.clearAndSetSemantics {},
            style = MaterialTheme.typography.titleLarge,
            color = if (enabled) palette.ink else palette.muted,
        )
    }
}

internal val WorkoutType.title: String
    get() =
        when (this) {
            WorkoutType.STEADY -> "Steady"
            WorkoutType.RATE_LADDER -> "Rate ladder"
            WorkoutType.REPEATS_500 -> "500 m repeats"
            WorkoutType.PYRAMID -> "Pyramid"
            WorkoutType.SPRINTS -> "Sprints"
            WorkoutType.SURPRISE -> "Surprise me"
            WorkoutType.COOPER -> "Cooper test"
            WorkoutType.STEP_TEST -> "Step test"
        }

internal val WorkoutType.tagline: String
    get() =
        when (this) {
            WorkoutType.STEADY -> "one even piece"
            WorkoutType.RATE_LADDER -> "20, 22, 24 spm"
            WorkoutType.REPEATS_500 -> "hard, then easy"
            WorkoutType.PYRAMID -> "longer, then shorter again"
            WorkoutType.SPRINTS -> "30 s hard, 30 s easy"
            WorkoutType.SURPRISE -> "tap again to shuffle"
            WorkoutType.COOPER -> "12 minutes, as far as you can"
            WorkoutType.STEP_TEST -> "every 2 minutes a bit harder, until you can't"
        }

@Composable
private fun WorkoutChoices(
    selected: WorkoutType,
    plans: Map<WorkoutType, Workout>,
    onSelect: (WorkoutType) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        plans.keys.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { type ->
                    WorkoutCard(
                        type,
                        type == selected,
                        plans.getValue(type),
                        onClick = { onSelect(type) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WorkoutCard(
    type: WorkoutType,
    selected: Boolean,
    workout: Workout,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val border = if (selected) BorderStroke(2.dp, palette.accent) else BorderStroke(1.dp, palette.line)
    val estimates = remember(workout) { estimateSteps(workout) }
    Card(
        modifier =
            modifier
                .heightIn(min = 116.dp)
                .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = palette.panel),
        border = border,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                type.title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.ink,
                maxLines = 1,
            )
            Text(
                type.tagline,
                style = MaterialTheme.typography.bodySmall,
                color = palette.muted,
                maxLines = 1,
            )
            WorkoutBars(
                estimates,
                Modifier.fillMaxWidth().height(32.dp).padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun BenchmarksSection(
    benchmarks: Benchmarks,
    onBenchmark: (WorkoutType) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Benchmarks",
            Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.titleMedium,
            color = palette.ink,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (type in listOf(WorkoutType.COOPER, WorkoutType.STEP_TEST)) {
                BenchmarkCard(
                    type,
                    benchmarks.attempts(type),
                    onClick = { onBenchmark(type) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun BenchmarkCard(
    type: WorkoutType,
    attempts: List<Attempt>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val last = attempts.firstOrNull()
    val result =
        if (last == null) {
            "not done yet"
        } else {
            val text = resultText(last)
            when (val detail = last.detail) {
                is AttemptDetail.Cooper -> {
                    val change = changeFrom(last, previousAttempt(attempts, last.startedAtMs))
                    if (change == null) text else "$text · ${changeText(change, type)}"
                }

                is AttemptDetail.StepTest -> {
                    "$text · ${detailText(detail)}"
                }
            }
        }
    Card(
        modifier =
            modifier
                .heightIn(min = 116.dp)
                .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = palette.panel),
        border = BorderStroke(1.dp, palette.line),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                type.title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.ink,
                maxLines = 1,
            )
            Text(
                type.tagline,
                style = MaterialTheme.typography.bodySmall,
                color = palette.muted,
                maxLines = 2,
            )
            Text(
                result,
                style = MaterialTheme.typography.bodyMedium,
                color = if (last == null) palette.muted else palette.ink,
            )
        }
    }
}

@Composable
internal fun PlanCard(
    workout: Workout,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val estimates = remember(workout) { estimateSteps(workout) }
    val totalDurationSec = estimates.sumOf { it.durationSec }
    val totalDistanceM = estimates.sumOf { it.distanceM }
    val summary =
        when (workout.goal) {
            is Goal.Distance -> "about ${(totalDurationSec / 60.0).roundToInt().coerceAtLeast(1)} min"
            is Goal.Time -> "about ${formatMeters(roundDistance(totalDistanceM))} m"
        }
    val warmUp = estimates.filter { it.kind == StepKind.WARM_UP }
    val main = estimates.filter { it.kind != StepKind.WARM_UP && it.kind != StepKind.COOLDOWN }
    val cooldown = estimates.filter { it.kind == StepKind.COOLDOWN }
    val mainText =
        when (workout.type) {
            WorkoutType.REPEATS_500 -> {
                repeatsText(main)
            }

            WorkoutType.PYRAMID -> {
                pyramidText(main)
            }

            WorkoutType.SPRINTS -> {
                sprintsText(main)
            }

            else -> {
                amountText(main, workout.goal)
            }
        }

    Card(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = palette.panel),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(workout.type.title, style = MaterialTheme.typography.titleLarge, color = palette.ink)
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
            }
            WorkoutBars(estimates, Modifier.fillMaxWidth().height(72.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Amount("Warm-up", amountText(warmUp, workout.goal))
                Amount("Main part", mainText)
                Amount("Cooldown", amountText(cooldown, workout.goal))
            }
            explanation(workout.type, main)?.let { text ->
                Text(text, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
            }
        }
    }
}

private fun roundDistance(meters: Double): Double =
    ((meters / DISTANCE_SUMMARY_ROUNDING_M).roundToInt() * DISTANCE_SUMMARY_ROUNDING_M).toDouble()

private fun amountText(
    steps: List<StepEstimate>,
    goal: Goal,
): String {
    if (steps.isEmpty()) return DASH
    return when (goal) {
        is Goal.Distance -> {
            "${formatMeters(steps.sumOf { it.distanceM }.roundToInt().toDouble())} m"
        }

        is Goal.Time -> {
            "${(steps.sumOf { it.durationSec } / 60.0).roundToInt().coerceAtLeast(1)} min"
        }
    }
}

private fun repeatsText(steps: List<StepEstimate>): String {
    val work = steps.filter { it.kind == StepKind.WORK }
    if (work.isEmpty()) return DASH
    return "${work.size} × ${formatMeters(
        work
            .first()
            .distanceM
            .roundToInt()
            .toDouble(),
    )} m"
}

private fun pyramidText(steps: List<StepEstimate>): String {
    val work = steps.filter { it.kind == StepKind.WORK }
    if (work.isEmpty()) return DASH
    val lowest = work.minOf { it.distanceM }.roundToInt()
    val highest = work.maxOf { it.distanceM }.roundToInt()
    val lowText = formatMeters(lowest.toDouble())
    val highText = formatMeters(highest.toDouble())
    return if (lowest == highest) "$lowText m" else "$lowText$DASH$highText m"
}

/** What to expect from the main part, or null for the tests, which have their own page. */
private fun explanation(
    type: WorkoutType,
    main: List<StepEstimate>,
): String? {
    val text =
        when (type) {
            WorkoutType.STEADY -> {
                "One even piece at a pace you can keep up."
            }

            WorkoutType.RATE_LADDER -> {
                "The stroke rate climbs step by step: 20, 22, then 24 spm."
            }

            WorkoutType.REPEATS_500 -> {
                "500 m hard, then easy until the next one."
            }

            WorkoutType.PYRAMID -> {
                val pieces = main.filter { it.kind == StepKind.WORK }.map { formatMeters(it.distanceM) }
                "${pieces.joinToString(", ")} m. The longer the piece, the slower you row it."
            }

            WorkoutType.SPRINTS -> {
                "Very short and very hard, with just as long to recover."
            }

            WorkoutType.SURPRISE -> {
                return "A random mix. Tap its card again for another one."
            }

            WorkoutType.COOPER, WorkoutType.STEP_TEST -> {
                return null
            }
        }
    val steadySec = main.filter { it.kind == StepKind.STEADY }.sumOf { it.durationSec }
    if (steadySec == 0.0) return text
    return "Starts with ${(steadySec / 60.0).roundToInt()} min steady to fill your goal. $text"
}

private fun sprintsText(steps: List<StepEstimate>): String {
    val work = steps.filter { it.kind == StepKind.WORK }
    if (work.isEmpty()) return DASH
    // Rounding to whole metres makes them a second longer or shorter.
    val seconds = (work.first().durationSec / 5).roundToInt() * 5
    return "${work.size} × $seconds s"
}

@Composable
private fun Amount(
    label: String,
    value: String,
) {
    Column {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = palette.ink)
    }
}

@Composable
private fun AmountRow(
    label: String,
    value: String,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = palette.ink)
    }
}

@Composable
private fun SessionsCard(
    profile: Profile,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    Card(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = palette.panel),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (profile.sessions > 1) "Your last ${profile.sessions} sessions" else "Your sessions",
                style = MaterialTheme.typography.titleMedium,
                color = palette.ink,
            )
            if (profile.sessions == 0) {
                Text(
                    "Row a few sessions and the targets adapt to you. Until then they follow your target pace.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted,
                )
            } else {
                AmountRow(
                    "Steady pace",
                    profile.steadyWatts?.let { formatPaceShort(wattsToPace(it)) } ?: DASH,
                )
                AmountRow(
                    "Best 500 m",
                    profile.best500PaceSec?.let { formatPaceShort(it) } ?: DASH,
                )
                AmountRow(
                    "Best minute",
                    profile.bestMinuteWatts?.let { "${formatInt(it)} W" } ?: DASH,
                )
                AmountRow(
                    "Usual rate",
                    profile.usualSpm?.let { "${formatInt(it)} spm" } ?: DASH,
                )
            }
        }
    }
}

@Composable
private fun TargetsCard(
    type: WorkoutType,
    settings: Settings,
    suggestion: Suggestion,
    onSettings: ((Settings) -> Settings) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val planning = settings.planning
    val factor = 1.0 + planning.adjustment(type) / ADJUST_PERCENT
    val base = suggestion.abilities
    val targetWatts =
        if (intervals(type)) {
            base.intervalWatts * factor
        } else {
            base.steadyWatts * factor
        }
    val paceText = formatPaceShort(wattsToPace(targetWatts))
    val wattsText = "${formatInt(targetWatts)} W"
    val targetText =
        when (settings.guideBy) {
            GuideBy.PACE -> "$paceText · $wattsText"
            GuideBy.POWER -> "$wattsText · $paceText"
        }
    val label = if (intervals(type)) "Intervals at" else "Steady at"
    val adjustment = planning.adjustment(type)
    // Plus raises the number shown first. A higher pace is slower, so it makes the workout easier.
    val plus = if (settings.guideBy == GuideBy.PACE) -Planning.ADJUST_STEP else Planning.ADJUST_STEP
    val range = Planning.MIN_ADJUST..Planning.MAX_ADJUST

    fun changeAdjustment(delta: Int) {
        onSettings { settings ->
            val current = settings.planning
            val next =
                (current.adjustment(type) + delta).coerceIn(Planning.MIN_ADJUST, Planning.MAX_ADJUST)
            settings.copy(
                planning = current.copy(adjustments = current.adjustments + (type to next)),
            )
        }
    }

    Card(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = palette.panel),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Targets", style = MaterialTheme.typography.titleMedium, color = palette.ink)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Guide me by", style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                Segments(
                    options = GuideBy.entries,
                    selected = settings.guideBy,
                    label = { if (it == GuideBy.PACE) "Pace" else "Power" },
                    onSelect = { guide -> onSettings { it.copy(guideBy = guide) } },
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Show", style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                Segments(
                    options = GuideView.entries,
                    selected = settings.guideView,
                    label = { if (it == GuideView.TRACK) "Lanes" else "Pace boat" },
                    onSelect = { view -> onSettings { it.copy(guideView = view) } },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.ink,
                )
                IconButton(
                    onClick = { changeAdjustment(-plus) },
                    enabled = if (plus < 0) adjustment < range.last else adjustment > range.first,
                    modifier = Modifier.semantics { contentDescription = if (plus < 0) "Faster" else "Less power" },
                ) {
                    Text(
                        "−",
                        Modifier.clearAndSetSemantics {},
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                Text(
                    targetText,
                    Modifier.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink,
                    maxLines = 1,
                )
                IconButton(
                    onClick = { changeAdjustment(plus) },
                    enabled = if (plus < 0) adjustment > range.first else adjustment < range.last,
                    modifier = Modifier.semantics { contentDescription = if (plus < 0) "Slower" else "More power" },
                ) {
                    Text(
                        "+",
                        Modifier.clearAndSetSemantics {},
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }
            suggestion.tuning?.let { line ->
                Text(
                    planTuningLine(line),
                    Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted,
                )
            }
            SwitchRow("Countdown beeps", "Before each interval starts", settings.beeps) { on ->
                onSettings { it.copy(beeps = on) }
            }
            SwitchRow(
                "Adjust while rowing",
                "Makes the next intervals easier or harder if needed",
                settings.adjustWhileRowing,
            ) { on ->
                onSettings { it.copy(adjustWhileRowing = on) }
            }
        }
    }
}

@Composable
internal fun StartArea(
    connecting: Phase.Connecting?,
    error: String?,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (connecting != null) {
            ConnectingCard(connecting, onCancel)
        } else {
            if (error != null) {
                Text(error, color = palette.alert)
            }
            Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                shape = MaterialTheme.shapes.large,
            ) {
                Text("Start workout", style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

@Composable
private fun <T> Segments(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                icon = {},
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(label(option), maxLines = 1)
            }
        }
    }
}

internal fun estimateSteps(workout: Workout): List<StepEstimate> {
    var elapsedSec = 0.0
    var elapsedM = 0.0
    return workout.steps.map { step ->
        val pace = wattsToPace(step.target.watts)
        val (duration, meters) =
            when (val end = step.end) {
                is StepEnd.Distance -> {
                    val seconds = end.meters / METERS_PER_500 * pace
                    seconds to end.meters
                }

                is StepEnd.Time -> {
                    val seconds = end.seconds
                    seconds to seconds / pace * METERS_PER_500
                }

                is StepEnd.Goal -> {
                    when (val goal = workout.goal) {
                        is Goal.Distance -> {
                            val distance = max(0.0, goal.meters - elapsedM)
                            val seconds = distance / METERS_PER_500 * pace
                            seconds to distance
                        }

                        is Goal.Time -> {
                            val seconds = max(end.minSeconds, goal.seconds - elapsedSec)
                            seconds to seconds / pace * METERS_PER_500
                        }
                    }
                }
            }
        elapsedSec += duration
        elapsedM += meters
        StepEstimate(step.kind, duration, meters, step.target.watts)
    }
}

@Composable
internal fun WorkoutBars(
    steps: List<StepEstimate>,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    Canvas(modifier) {
        if (steps.isEmpty()) return@Canvas
        val total = steps.sumOf { it.durationSec }
        val maxWatts = steps.maxOf { it.watts }
        if (total <= 0 || maxWatts <= 0) return@Canvas
        val gap = BAR_GAP.toPx()
        var x = 0f
        for (step in steps) {
            val next = x + size.width * (step.durationSec / total).toFloat()
            val left = x + gap / 2
            val right = max(left + 1f, next - gap / 2).coerceAtMost(size.width)
            if (right > left) {
                val height = (size.height * (step.watts / maxWatts)).toFloat().coerceAtLeast(1f)
                val radius = min(BAR_RADIUS.toPx(), (right - left) / 2)
                drawRoundRect(
                    color = if (step.kind == StepKind.WORK) palette.power else palette.accent,
                    topLeft = Offset(left, size.height - height),
                    size = Size(right - left, height),
                    cornerRadius = CornerRadius(radius, radius),
                )
            }
            x = next
        }
    }
}
