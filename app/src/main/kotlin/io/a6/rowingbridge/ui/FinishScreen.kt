package io.a6.rowingbridge.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.a6.rowingbridge.GuideBy
import io.a6.rowingbridge.Phase
import io.a6.rowingbridge.session.Highlight
import io.a6.rowingbridge.session.HighlightKind
import io.a6.rowingbridge.session.Metric
import io.a6.rowingbridge.session.SPLIT_METERS
import io.a6.rowingbridge.session.SavedSession
import io.a6.rowingbridge.session.SessionResult
import io.a6.rowingbridge.session.SessionStore
import io.a6.rowingbridge.session.formatDecimal
import io.a6.rowingbridge.session.formatDuration
import io.a6.rowingbridge.session.formatInt
import io.a6.rowingbridge.session.formatMeters
import io.a6.rowingbridge.session.formatPace
import io.a6.rowingbridge.session.formatPaceShort
import io.a6.rowingbridge.session.highlights
import io.a6.rowingbridge.workout.Benchmarks
import io.a6.rowingbridge.workout.Measure
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.StepRecord
import io.a6.rowingbridge.workout.Tuning
import io.a6.rowingbridge.workout.WorkoutRecord
import io.a6.rowingbridge.workout.WorkoutType
import io.a6.rowingbridge.workout.attemptOf
import io.a6.rowingbridge.workout.attempts
import io.a6.rowingbridge.workout.benchmark
import io.a6.rowingbridge.workout.changeFrom
import io.a6.rowingbridge.workout.finishTuningLine
import io.a6.rowingbridge.workout.isNewBest
import io.a6.rowingbridge.workout.previousAttempt
import io.a6.rowingbridge.workout.sustainedMaxHeartRate
import io.a6.rowingbridge.workout.tuning
import io.a6.rowingbridge.workout.wattsToPace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun FinishScreen(
    finished: Phase.Finished,
    lapMeters: Int,
    guideBy: GuideBy,
    benchmarks: Benchmarks,
    onNewSession: () -> Unit,
    onEffort: (Int?) -> Unit,
    knownMaxHeartRate: Int? = null,
) {
    val result = finished.result
    val maxHeartRate =
        listOfNotNull(knownMaxHeartRate, sustainedMaxHeartRate(result.samples)).maxOrNull()
    val workout = finished.workout
    val snackbar = remember { SnackbarHostState() }
    var unsaved by rememberSaveable { mutableStateOf(finished.recording != null) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var effort by rememberSaveable { mutableStateOf<Int?>(null) }
    val save = rememberRecordingSaver(finished, snackbar, onSaved = { unsaved = false })
    val leave = { if (unsaved) confirming = true else onNewSession() }
    val changeEffort = { value: Int? ->
        effort = value
        onEffort(value)
    }

    BackHandler(onBack = leave)
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Discard the recording?") },
            text = { Text("It has not been saved yet.") },
            confirmButton = { TextButton(onClick = onNewSession) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Keep") } },
        )
    }

    val actions = @Composable { modifier: Modifier ->
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
            if (finished.recording != null) OutlinedButton(onClick = save) { Text("Save recording") }
            Button(onClick = leave) { Text("New session") }
        }
    }
    BoxWithConstraints {
        val wide = maxWidth >= 600.dp
        // A phone on its side: the gauge keeps still next to the scrolling rest, so it fits as a whole.
        val flat = wide && maxHeight < 480.dp && result.distanceM > 0
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (!flat) actions(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp, 8.dp))
            },
        ) { padding ->
            val inset = Modifier.padding(padding).padding(horizontal = 16.dp)
            when {
                result.distanceM <= 0 -> {
                    Text("No rowing recorded in this session.", inset.padding(vertical = 8.dp))
                }

                flat -> {
                    FlatContent(
                        result,
                        lapMeters,
                        guideBy,
                        workout,
                        benchmarks,
                        maxHeartRate,
                        effort,
                        changeEffort,
                        actions,
                        inset,
                    )
                }

                else -> {
                    Content(
                        result,
                        lapMeters,
                        guideBy,
                        workout,
                        benchmarks,
                        maxHeartRate,
                        wide,
                        effort,
                        changeEffort,
                        inset,
                    )
                }
            }
        }
    }
}

@Composable
private fun Content(
    result: SessionResult,
    lapMeters: Int,
    guideBy: GuideBy,
    workout: WorkoutRecord?,
    benchmarks: Benchmarks,
    maxHeartRate: Int?,
    wide: Boolean,
    effort: Int?,
    onEffort: (Int?) -> Unit,
    modifier: Modifier,
) {
    val highlights = remember(result) { result.highlights() }
    val nextTuning =
        remember(workout, effort, maxHeartRate) {
            workout?.takeUnless { it.type.benchmark }?.let { tuning(it, effort, maxHeartRate) }
        }
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Session complete", style = MaterialTheme.typography.headlineSmall)
        Text(result.period(), color = palette.muted, style = MaterialTheme.typography.bodyMedium)
        if (workout != null && workout.type.benchmark) {
            BenchmarkResultPanel(workout, result, benchmarks, Modifier.fillMaxWidth())
        }
        val rated = result.timeSec >= SessionStore.MIN_SESSION_SEC
        if (wide && rated && workout != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EffortPanel(effort, onEffort, nextTuning, Modifier.weight(1f))
                IntervalsPanel(workout, guideBy, Modifier.weight(1f))
            }
        } else {
            if (rated) EffortPanel(effort, onEffort, nextTuning)
            if (workout != null) IntervalsPanel(workout, guideBy)
        }
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Summary(result, highlights, lapMeters, Modifier.weight(0.8f))
                HighlightCards(result, highlights, Modifier.weight(1f))
            }
        } else {
            Summary(result, highlights, lapMeters)
            HighlightCards(result, highlights)
        }
        Details(result)
    }
}

@Composable
private fun FlatContent(
    result: SessionResult,
    lapMeters: Int,
    guideBy: GuideBy,
    workout: WorkoutRecord?,
    benchmarks: Benchmarks,
    maxHeartRate: Int?,
    effort: Int?,
    onEffort: (Int?) -> Unit,
    actions: @Composable (Modifier) -> Unit,
    modifier: Modifier,
) {
    val highlights = remember(result) { result.highlights() }
    val nextTuning =
        remember(workout, effort, maxHeartRate) {
            workout?.takeUnless { it.type.benchmark }?.let { tuning(it, effort, maxHeartRate) }
        }
    Row(modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(0.8f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(result.period(), color = palette.muted, style = MaterialTheme.typography.bodyMedium)
            FinishGauge(result, highlights, lapMeters, Modifier.fillMaxWidth().weight(1f).padding(vertical = 4.dp))
            actions(Modifier)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (workout != null && workout.type.benchmark) {
                BenchmarkResultPanel(workout, result, benchmarks, Modifier.fillMaxWidth())
            }
            if (result.timeSec >= SessionStore.MIN_SESSION_SEC) EffortPanel(effort, onEffort, nextTuning)
            if (workout != null) IntervalsPanel(workout, guideBy)
            Totals(result)
            HighlightCards(result, highlights)
            Details(result)
        }
    }
}

@Composable
private fun BenchmarkResultPanel(
    workout: WorkoutRecord,
    result: SessionResult,
    benchmarks: Benchmarks,
    modifier: Modifier = Modifier,
) {
    val palette = palette
    val startedAtMs = result.startedAtMs
    val attempt = remember(workout, result) { attemptOf(SavedSession(result, workout = workout)) }
    Panel(workout.type.title, modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (attempt == null) {
                Text(
                    "Not finished, so it doesn't count.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted,
                )
            } else {
                if (attempt.type == WorkoutType.COOPER) {
                    Reading(
                        formatMeters(attempt.value),
                        palette.ink,
                        Modifier.fillMaxWidth().height(60.dp),
                        "m",
                    )
                } else {
                    Reading(
                        formatInt(attempt.value),
                        palette.ink,
                        Modifier.fillMaxWidth().height(60.dp),
                        "W",
                    )
                }
                detailText(attempt)?.let { Caption(it) }
                val attempts = benchmarks.attempts(workout.type)
                val previous = previousAttempt(attempts, startedAtMs)
                val change = changeFrom(attempt, previous)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (change != null) {
                        Text(
                            "${changeText(change, workout.type)} since last time",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (change > 0) palette.power else palette.muted,
                        )
                    }
                    if (isNewBest(attempts, startedAtMs, attempt.value)) {
                        Text("New best", style = MaterialTheme.typography.bodyMedium, color = palette.power)
                    }
                }
            }
        }
    }
}

@Composable
private fun IntervalsPanel(
    workout: WorkoutRecord,
    guideBy: GuideBy,
    modifier: Modifier = Modifier,
) {
    val work = workout.steps.filter { it.kind == StepKind.WORK }
    if (work.isEmpty()) return
    val showHeart = work.any { it.maxHeartRate != null }
    val weights = if (showHeart) HEART_INTERVAL_WEIGHTS else INTERVAL_WEIGHTS
    val title = if (workout.plannedWorkSteps == 1) "Main part" else "Intervals"
    Panel(title, modifier) {
        Column {
            TableRow {
                HeaderCell("#", weights[0], TextAlign.Start)
                HeaderCell("Target", weights[1])
                HeaderCell("Avg", weights[2])
                HeaderCell("SPM", weights[3])
                HeaderCell("Channel", weights[4])
                if (showHeart) HeaderCell("Heart", weights[5])
            }
            work.forEachIndexed { index, step ->
                HorizontalDivider(color = palette.line.copy(alpha = 0.5f))
                IntervalRow(index + 1, step, guideBy, weights)
            }
        }
    }
}

@Composable
private fun IntervalRow(
    number: Int,
    step: StepRecord,
    guideBy: GuideBy,
    weights: List<Float>,
) {
    val target =
        when {
            step.judgedBy == Measure.RATE -> "${step.target.spm} spm"
            guideBy == GuideBy.POWER -> "${formatInt(step.target.watts)} W"
            else -> paceText(wattsToPace(step.target.watts))
        }
    val actual = if (guideBy == GuideBy.POWER) "${formatInt(step.avgWatts)} W" else paceText(stepPace(step))
    val share = step.inChannel?.let { "${(it * 100).roundToInt()}%" } ?: DASH
    TableRow(Modifier.alpha(if (step.complete) 1f else 0.5f)) {
        Cell("$number", weights[0], palette.muted, TextAlign.Start)
        Cell(target, weights[1])
        Cell(actual, weights[2])
        Cell(if (step.avgSpm > 0.0) formatDecimal(step.avgSpm) else "–", weights[3], palette.rate)
        Cell(share, weights[4])
        if (weights.size > 5) {
            Cell(step.maxHeartRate?.toString() ?: DASH, weights[5], palette.alert)
        }
    }
}

private fun stepPace(step: StepRecord): Double {
    val time = step.endSec - step.startSec
    val distance = step.endM - step.startM
    if (time <= 0.0 || distance <= 0.0) return 0.0
    return time / distance * SPLIT_METERS
}

private fun paceText(pace: Double): String = if (pace.isFinite() && pace > 0.0) formatPaceShort(pace) else DASH

@Composable
private fun EffortPanel(
    effort: Int?,
    onEffort: (Int?) -> Unit,
    tuning: Tuning?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(8.dp)
    Panel("How hard was it?", modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                for (value in 1..10) {
                    val selected = effort == value
                    Box(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(shape)
                            .background(if (selected) palette.accent else palette.raised)
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { onEffort(if (selected) null else value) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "$value",
                            color = if (selected) palette.onAccent else palette.ink,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
            Caption(effortCaption(effort))
            if (tuning != null && (effort != null || tuning.percent != 0)) {
                Text(
                    finishTuningLine(tuning),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted,
                )
            }
        }
    }
}

private fun effortCaption(effort: Int?): String =
    when (effort) {
        null -> "1 is very easy, 10 is all out"
        1, 2 -> "1–2 very easy"
        3, 4 -> "3–4 easy"
        5, 6 -> "5–6 moderate"
        7, 8 -> "7–8 hard"
        9 -> "9 very hard"
        else -> "10 all out"
    }

@Composable
private fun Details(result: SessionResult) =
    BoxWithConstraints {
        val splits = @Composable { modifier: Modifier -> Panel("Splits", modifier) { SplitsTable(result) } }
        val timeline = @Composable { modifier: Modifier ->
            Panel("Timeline", modifier.height(400.dp)) {
                val averages =
                    mutableMapOf(
                        Metric.PACE to result.avgPaceSec,
                        Metric.SPM to result.avgSpm,
                        Metric.WATTS to result.avgWatts,
                    )
                result.avgHeartRate?.let { averages[Metric.HEART_RATE] = it.toDouble() }
                Timeline(
                    result.samples,
                    averages,
                    splits = result.splits,
                )
            }
        }
        if (maxWidth >= 840.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                splits(Modifier.weight(0.8f))
                timeline(Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                splits(Modifier.fillMaxWidth())
                timeline(Modifier.fillMaxWidth())
            }
        }
    }

@Composable
private fun rememberRecordingSaver(
    finished: Phase.Finished,
    snackbar: SnackbarHostState,
    onSaved: () -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val recording = finished.recording
    val launcher =
        rememberLauncherForActivityResult(CreateDocument("application/json")) { target: Uri? ->
            if (target == null || recording == null) return@rememberLauncherForActivityResult
            scope.launch {
                val message =
                    try {
                        withContext(Dispatchers.IO) {
                            resolver.openOutputStream(target, "wt")?.use { it.write(recording.json.toByteArray()) }
                                ?: throw IOException("the file can't be opened")
                        }
                        onSaved()
                        "Recording saved"
                    } catch (e: IOException) {
                        "Saving failed: ${e.message}"
                    }
                snackbar.showSnackbar(message)
            }
        }
    return { if (recording != null) launcher.launch(recording.fileName) }
}

private fun SessionResult.period(): String {
    val zone = ZoneId.systemDefault()
    val start = Instant.ofEpochMilli(startedAtMs).atZone(zone)
    val end = Instant.ofEpochMilli(endedAtMs).atZone(zone)
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    return "${DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(start)} · " +
        "${time.format(start)}–${time.format(end)}"
}

@Composable
private fun Summary(
    result: SessionResult,
    highlights: List<Highlight>,
    lapMeters: Int,
    modifier: Modifier = Modifier,
) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    FinishGauge(result, highlights, lapMeters, Modifier.fillMaxWidth().height(300.dp))
    Totals(result)
}

@Composable
private fun Totals(result: SessionResult) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Total("Strokes", "${result.strokes}")
        Total("Rate", formatDecimal(result.avgSpm), palette.rate)
        Total("Watt", formatInt(result.avgWatts), palette.power)
        Total("kcal", formatInt(result.kcal))
        if (result.avgHeartRate != null) {
            Total("Avg HR", "${result.avgHeartRate}", palette.alert)
            result.maxHeartRate?.let { Total("Max HR", "$it", palette.alert) }
        }
    }

@Composable
private fun Total(
    title: String,
    value: String,
    color: Color = palette.ink,
) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(value, color = color, style = NumberStyle, fontSize = MaterialTheme.typography.titleLarge.fontSize)
    Caption(title)
}

/** Each ring is one lap, or a larger distance if there would be more than four. */
private fun ringMeters(
    distanceM: Double,
    lapMeters: Int,
) = listOf(1000, 2000, 5000, 10_000, 20_000, 50_000)
    .filter { it > lapMeters }
    .fold(lapMeters) { ring, larger -> if (distanceM / ring > 4) larger else ring }

/** The live gauge, frozen: the outer ticks trace the pace (longer is faster), numbers mark the highlights. */
@Composable
private fun FinishGauge(
    result: SessionResult,
    highlights: List<Highlight>,
    lapMeters: Int,
    modifier: Modifier,
) {
    val palette = palette
    val measurer = rememberTextMeasurer()
    val paces =
        remember(result) {
            List(100) { tick ->
                val meters = (tick + 0.5) / 100 * result.distanceM
                result.samples
                    .asSequence()
                    .filter { it.distanceM >= meters }
                    .take(8)
                    .firstNotNullOfOrNull { it.paceSec }
            }
        }
    val description = "Finished: ${formatMeters(result.distanceM)} metres in ${formatDuration(result.timeSec)}"
    Canvas(modifier.semantics { contentDescription = description }) {
        val unit = size.minDimension / 330

        fun degrees(meters: Double) = (180 + 360 * meters / result.distanceM).toFloat()

        val sorted = paces.filterNotNull().sorted()
        val fast = sorted.getOrElse((sorted.size * 0.02).toInt()) { 0.0 }
        val slow = max(fast + 5, sorted.getOrElse((sorted.size * 0.98).toInt()) { 0.0 })
        paces.forEachIndexed { tick, pace ->
            val speed = if (pace == null) 0f else ((slow - pace) / (slow - fast)).coerceIn(0.0, 1.0).toFloat()
            val at = 180 + (tick + 0.5f) * 3.6f
            drawLine(
                if (pace == null) palette.track else palette.pace.copy(alpha = 0.35f + 0.65f * speed),
                polar(unit * 117, at),
                polar(unit * (125 + 20 * speed), at),
                unit * 3,
                StrokeCap.Round,
            )
        }

        val perRing = ringMeters(result.distanceM, lapMeters)
        var remaining = result.distanceM
        var radius = 104
        while (remaining > 0) {
            ring(palette.raised, unit * radius, 0f, 360f, unit * 7)
            ring(
                palette.accent,
                unit * radius,
                180f,
                (360 * remaining / perRing).coerceAtMost(360.0).toFloat(),
                unit * 7,
            )
            remaining -= perRing
            radius -= 10
        }

        for (highlight in highlights) {
            val (from, to) = highlight.distanceM.run { degrees(start) to degrees(endInclusive) }
            if (to >
                from
            ) {
                ring(palette.colorOf(highlight.kind), unit * 152, from, to - from, unit * 2.5f, StrokeCap.Round)
            }
        }
        val badge = NumberStyle.copy(fontSize = (unit * 12).toSp(), color = palette.onAccent)
        val middles = highlights.map { degrees((it.distanceM.start + it.distanceM.endInclusive) / 2) }
        spread(middles).forEachIndexed { index, at ->
            val position = polar(unit * 152, at)
            drawCircle(palette.background, unit * 12, position)
            drawCircle(palette.colorOf(highlights[index].kind), unit * 9.5f, position)
            label(measurer, "${index + 1}", badge, position + Offset(0f, unit * 4.2f))
        }

        fun line(
            y: Int,
            text: String,
            size: Int,
            color: Color,
        ) = label(measurer, text, NumberStyle.copy(color, (unit * size).toSp()), center + Offset(0f, unit * y))

        line(-4, formatDuration(result.timeSec), if (result.timeSec >= 3600) 34 else 44, palette.ink)
        line(24, "${formatMeters(result.distanceM)} m", 24, palette.distance)
        line(46, "${formatPace(result.avgPaceSec)} /500m", 15, palette.pace)
    }
}

private const val BADGE_DEGREES = 13f
private const val DASH = "–"
private val INTERVAL_WEIGHTS = listOf(0.45f, 1.1f, 1.1f, 0.7f, 0.8f)
private val HEART_INTERVAL_WEIGHTS = listOf(0.4f, 1.05f, 1.05f, 0.65f, 0.85f, 0.65f)

/** Moves badges that would overlap clockwise, keeping their order. */
internal fun spread(degrees: List<Float>): List<Float> {
    val result = degrees.toMutableList()
    var previous = Float.NEGATIVE_INFINITY
    for (index in degrees.indices.sortedBy { degrees[it] }) {
        result[index] = max(degrees[index], previous + BADGE_DEGREES)
        previous = result[index]
    }
    return result
}

private fun Palette.colorOf(kind: HighlightKind) =
    when (kind) {
        HighlightKind.FASTEST_SPLIT -> pace
        HighlightKind.PEAK_POWER -> power
        HighlightKind.MAX_RATE -> rate
        HighlightKind.STEADY -> accent
    }

@Composable
private fun HighlightCards(
    result: SessionResult,
    highlights: List<Highlight>,
    modifier: Modifier = Modifier,
) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    highlights.withIndex().chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((index, highlight) in row) {
                HighlightCard(result, highlight, index + 1, Modifier.weight(1f).height(172.dp))
            }
            if (row.size == 1) Box(Modifier.weight(1f))
        }
    }
}

@Composable
private fun HighlightCard(
    result: SessionResult,
    highlight: Highlight,
    number: Int,
    modifier: Modifier,
) {
    val color = palette.colorOf(highlight.kind)
    Panel(
        highlight.title,
        modifier,
        legend = {
            Box(Modifier.size(20.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                Text("$number", style = MaterialTheme.typography.labelMedium, color = palette.onAccent)
            }
        },
    ) {
        Column {
            Reading(highlight.value, palette.ink, Modifier.height(36.dp), highlight.unit)
            for (detail in highlight.details) Caption(detail)
            Sparkline(result, highlight, color, Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp))
        }
    }
}

/** The whole session in one line, with the time of the highlight marked. */
@Composable
private fun Sparkline(
    result: SessionResult,
    highlight: Highlight,
    color: Color,
    modifier: Modifier,
) {
    val muted = palette.muted
    Canvas(modifier) {
        val values = result.samples.mapNotNull { it.valueOf(highlight.metric) }.sorted()
        if (values.isEmpty()) return@Canvas
        val low = values.first()
        val high = max(low + 1, values[(values.lastIndex * 0.98).toInt()])

        fun x(timeSec: Double) = (size.width * timeSec / max(1.0, result.timeSec)).toFloat().coerceIn(0f, size.width)

        fun path(range: ClosedFloatingPointRange<Double>) =
            linePath(
                result.samples.map { sample ->
                    val value = sample.valueOf(highlight.metric)?.takeIf { sample.timeSec in range } ?: return@map null
                    val fraction = ((value - low) / (high - low)).coerceIn(0.0, 1.0).toFloat()
                    Offset(
                        x(sample.timeSec),
                        size.height * if (highlight.metric == Metric.PACE) fraction else 1 - fraction,
                    )
                },
            )

        val from = x(highlight.timeSec.start)
        val width = max(3.dp.toPx(), x(highlight.timeSec.endInclusive) - from)
        drawRect(color.copy(alpha = 0.18f), Offset(from, 0f), size.copy(width = width))
        val stroke = { dp: Float ->
            androidx.compose.ui.graphics.drawscope
                .Stroke(dp.dp.toPx())
        }
        drawPath(path(0.0..result.timeSec), muted, alpha = 0.7f, style = stroke(1.4f))
        drawPath(path(highlight.timeSec), color, style = stroke(2.2f))
    }
}
