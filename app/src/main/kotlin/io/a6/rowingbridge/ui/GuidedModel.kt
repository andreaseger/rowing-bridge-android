package io.a6.rowingbridge.ui

import io.a6.rowingbridge.GuideBy
import io.a6.rowingbridge.Zone
import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.session.formatElapsed
import io.a6.rowingbridge.session.formatInt
import io.a6.rowingbridge.session.formatMeters
import io.a6.rowingbridge.session.formatPace
import io.a6.rowingbridge.session.formatPaceShort
import io.a6.rowingbridge.workout.Cue
import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.GuidedStroke
import io.a6.rowingbridge.workout.Measure
import io.a6.rowingbridge.workout.Nudge
import io.a6.rowingbridge.workout.NudgeKind
import io.a6.rowingbridge.workout.Remaining
import io.a6.rowingbridge.workout.Step
import io.a6.rowingbridge.workout.StepEnd
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.StepProgress
import io.a6.rowingbridge.workout.Workout
import io.a6.rowingbridge.workout.WorkoutEngine
import io.a6.rowingbridge.workout.WorkoutType
import io.a6.rowingbridge.workout.tolerance
import io.a6.rowingbridge.workout.wattsToPace
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

enum class HeadTone { NORMAL, COUNTDOWN, FINISHED }

data class HeadContent(
    val title: String,
    val instruction: String,
    val small: String?,
    val right: String?,
    val tone: HeadTone,
)

data class TargetTexts(
    val big: String,
    val small: String?,
    /** Missing when the rate already is the big text. */
    val rate: String?,
)

private const val MAIN_PART = "Main part"

fun stepName(state: GuideState): String =
    when {
        state.workout.type == WorkoutType.COOPER && state.step.kind == StepKind.WORK -> {
            "12-minute test"
        }

        state.workout.type == WorkoutType.STEP_TEST && state.step.kind == StepKind.WORK -> {
            val number =
                state.workout.steps
                    .take(state.stepIndex + 1)
                    .count { it.kind == StepKind.WORK }
            "Step $number of ${state.intervals}"
        }

        else -> {
            when (state.step.kind) {
                StepKind.WARM_UP -> {
                    "Warm-up"
                }

                StepKind.WORK -> {
                    if (state.intervals == 1) MAIN_PART else "Interval ${state.interval} of ${state.intervals}"
                }

                StepKind.STEADY -> {
                    "Steady"
                }

                StepKind.EASY -> {
                    "Easy rowing"
                }

                StepKind.COOLDOWN -> {
                    "Cooldown"
                }
            }
        }
    } + adjustmentSuffix(state.adjustedPercent)

fun nextIntervalName(state: GuideState): String {
    val base =
        when {
            state.workout.type == WorkoutType.COOPER -> {
                "12-minute test is next"
            }

            state.intervals == 1 -> {
                "$MAIN_PART is next"
            }

            state.workout.type == WorkoutType.STEP_TEST -> {
                val next =
                    state.workout.steps
                        .take(state.stepIndex + 1)
                        .count { it.kind == StepKind.WORK } + 1
                "Step $next of ${state.intervals} is next"
            }

            else -> {
                val next =
                    state.workout.steps
                        .take(state.stepIndex + 1)
                        .count { it.kind == StepKind.WORK } + 1
                "Interval $next of ${state.intervals} is next"
            }
        }
    return base + adjustmentSuffix(state.adjustedPercent)
}

private fun adjustmentSuffix(percent: Int): String =
    when {
        percent < 0 -> " · ${-percent}% easier"
        percent > 0 -> " · $percent% harder"
        else -> ""
    }

fun cueVerb(
    cue: Cue,
    step: Step,
): String =
    when (cue) {
        Cue.BUILD -> "Build to"
        Cue.HOLD -> "Hold"
        Cue.PUSH -> "Push to"
        Cue.EASE -> "Ease to"
        Cue.EASY -> if (step.kind == StepKind.WARM_UP) "Row at" else "Easy,"
        Cue.DONE -> "Done"
    }

fun targetValueIn(
    step: Step,
    guideBy: GuideBy,
): String =
    when (guideBy) {
        GuideBy.POWER -> "${formatInt(step.target.watts)} W"
        GuideBy.PACE -> formatPaceShort(wattsToPace(step.target.watts))
    }

fun targetTexts(
    step: Step,
    guideBy: GuideBy,
): TargetTexts {
    val measured = targetValueIn(step, guideBy)
    val other =
        targetValueIn(
            step,
            if (guideBy == GuideBy.POWER) GuideBy.PACE else GuideBy.POWER,
        )
    val rate = "${step.target.spm} spm"
    return if (step.judgedBy == Measure.RATE) {
        TargetTexts(big = rate, small = measured, rate = null)
    } else {
        TargetTexts(big = measured, small = other, rate = rate)
    }
}

fun headContent(
    state: GuideState,
    guideBy: GuideBy,
): HeadContent =
    when {
        state.finished -> {
            HeadContent(
                title = finishedTitle(state.secondsSinceFinish),
                instruction = finishedHeadline(state.workout.goal),
                small = null,
                right = null,
                tone = HeadTone.FINISHED,
            )
        }

        state.countdown != null -> {
            val next = state.next ?: state.step
            val target = targetTexts(next, guideBy)
            HeadContent(
                title = nextIntervalName(state),
                instruction = "Go to ${target.big}",
                small = target.small,
                right = target.rate,
                tone = HeadTone.COUNTDOWN,
            )
        }

        else -> {
            val target = targetTexts(state.step, guideBy)
            val small =
                listOfNotNull(target.small, state.recoverTo?.let { "until $it bpm" })
                    .joinToString(" · ")
                    .ifEmpty { null }
            HeadContent(
                title = stepName(state),
                instruction = "${cueVerb(state.cue, state.step)} ${target.big}",
                small = small,
                right = target.rate,
                tone = HeadTone.NORMAL,
            )
        }
    }

fun finishedTitle(secondsSinceFinish: Double): String {
    val left = ceil(10.0 - secondsSinceFinish).toInt()
    return if (left > 0) {
        "Paddle on for $left s so your watch gets it all"
    } else {
        "Hold to finish, or just keep rowing"
    }
}

fun finishedHeadline(goal: Goal): String =
    when (goal) {
        is Goal.Distance -> {
            "${formatMeters(goal.meters.toDouble())} m done"
        }

        is Goal.Time -> {
            "${formatElapsed(goal.seconds.toDouble())} done"
        }
    }

fun remainingNumber(remaining: Remaining): String =
    when (remaining) {
        is Remaining.Meters -> {
            formatMeters(remaining.value.roundToInt().toDouble())
        }

        is Remaining.Seconds -> {
            formatElapsed(remaining.value)
        }
    }

fun remainingCaption(remaining: Remaining): String =
    when (remaining) {
        is Remaining.Meters -> "m left"
        is Remaining.Seconds -> "left"
    }

fun bottomNumber(
    view: LiveView,
    guideBy: GuideBy,
): String =
    when (guideBy) {
        GuideBy.POWER -> formatInt(view.watts)
        GuideBy.PACE -> formatPace(view.paceSec)
    }

fun bottomCaption(guideBy: GuideBy): String = if (guideBy == GuideBy.POWER) "WATT" else "/500 m"

fun nudgeText(
    nudge: Nudge,
    remaining: Remaining,
): String =
    when (nudge.kind) {
        NudgeKind.SLIPPING -> {
            val texts = listOf("Slipping a bit, push!", "Come on, back into the channel!", "Strong legs, push!")
            texts[(nudge.number - 1).mod(texts.size)]
        }

        NudgeKind.LAST_PUSH -> {
            val texts = listOf(lastPushRemaining(remaining), "Almost there, push!")
            texts[(nudge.number - 1).mod(texts.size)]
        }

        NudgeKind.JUST_FINISH -> {
            val texts = listOf("Just finish this one", "Keep it moving, you've got this")
            texts[(nudge.number - 1).mod(texts.size)]
        }
    }

fun lastPushRemaining(remaining: Remaining): String =
    when (remaining) {
        is Remaining.Meters -> {
            val meters = ((remaining.value / 10.0).roundToInt() * 10).coerceAtLeast(10)
            "$meters m left, all in!"
        }

        is Remaining.Seconds -> {
            val seconds = ((remaining.value / 5.0).roundToInt() * 5).coerceAtLeast(5)
            "$seconds s left, all in!"
        }
    }

fun averageWatts(
    strokes: List<GuidedStroke>,
    stepIndex: Int,
): Double {
    val recent = strokes.filter { it.stepIndex == stepIndex }.takeLast(WorkoutEngine.ZONE_STROKE_COUNT)
    return if (recent.isEmpty()) 0.0 else recent.sumOf { it.watts } / recent.size
}

fun rateBandZone(
    spm: Double,
    targetSpm: Int,
): Zone =
    when {
        spm <= 0 -> Zone.NONE
        spm < targetSpm - WorkoutEngine.RATE_TOLERANCE -> Zone.LOW
        spm > targetSpm + WorkoutEngine.RATE_TOLERANCE -> Zone.HIGH
        else -> Zone.IN
    }

fun channelLabel(
    step: Step,
    guideBy: GuideBy,
): String =
    when (step.kind) {
        StepKind.EASY -> "easy"
        StepKind.WORK -> "${targetValueIn(step, guideBy)} · ${step.target.spm} spm"
        else -> targetValueIn(step, guideBy)
    }

const val TRACK_WIDTH = 628f
const val TRACK_HEIGHT = 502f
const val TRACK_NOW_X = 220f
const val TRACK_PX_PER_SEC = 6.6f
const val TRACK_BOTTOM_MARGIN = 34f
const val TRACK_TOP_MARGIN = 76f
const val TRACK_MAX_EXTRAPOLATION_SEC = 0.5

data class TrackAxis(
    val min: Double,
    val max: Double,
    val rate: Boolean,
)

data class TrackStep(
    val index: Int,
    val step: Step,
    val startSec: Double,
    val endSec: Double,
    val progress: StepProgress,
)

fun trackAxis(workout: Workout): TrackAxis {
    val work = workout.steps.filter { it.kind == StepKind.WORK }
    val rate = work.isNotEmpty() && work.all { it.judgedBy == Measure.RATE }
    val values =
        workout.steps
            .map { if (rate) it.target.spm.toDouble() else it.target.watts }
            .filter { it > 0.0 }
    val lowest = values.minOrNull() ?: 1.0
    val highest = values.maxOrNull() ?: 1.0
    val min = lowest * 0.35
    return TrackAxis(min, maxOf(highest * 1.2, min + 1.0), rate)
}

fun trackTarget(
    step: Step,
    axis: TrackAxis,
): Double = if (axis.rate) step.target.spm.toDouble() else step.target.watts

fun trackBand(
    step: Step,
    axis: TrackAxis,
): ClosedFloatingPointRange<Double> {
    val target = trackTarget(step, axis)
    val allowed = tolerance(step, if (axis.rate) Measure.RATE else Measure.POWER)
    return (target - allowed)..(target + allowed)
}

fun trackX(
    timeSec: Double,
    nowSec: Double,
): Float = TRACK_NOW_X - ((nowSec - timeSec) * TRACK_PX_PER_SEC).toFloat()

fun trackY(
    value: Double,
    axis: TrackAxis,
): Float {
    val fraction = ((value - axis.min) / (axis.max - axis.min)).toFloat()
    return TRACK_HEIGHT - TRACK_BOTTOM_MARGIN - fraction * (TRACK_HEIGHT - TRACK_BOTTOM_MARGIN - TRACK_TOP_MARGIN)
}

fun trackSteps(
    state: GuideState,
    nowSec: Double,
): List<TrackStep> {
    val workout = state.workout
    val steps = ArrayList<TrackStep>(workout.steps.size)
    var cursor = state.steps.firstOrNull()?.startSec ?: 0.0
    for (index in workout.steps.indices) {
        val step = workout.steps[index]
        val progress = state.steps.getOrNull(index) ?: StepProgress()
        val start: Double
        val end: Double
        when {
            index < state.stepIndex -> {
                start = progress.startSec ?: cursor
                end = progress.endSec ?: start
            }

            index == state.stepIndex -> {
                start = progress.startSec ?: nowSec
                end =
                    if (state.finished) {
                        progress.endSec ?: nowSec
                    } else {
                        nowSec + state.secondsToNext
                    }
            }

            else -> {
                start = cursor
                end =
                    if (index == workout.steps.lastIndex) {
                        state.timeSec + state.secondsToGoal
                    } else {
                        start + estimateDuration(step)
                    }
            }
        }
        val safeEnd = max(end, start)
        steps += TrackStep(index, step, start, safeEnd, progress)
        cursor = safeEnd
    }
    return steps
}

private fun estimateDuration(step: Step): Double =
    when (val end = step.end) {
        is StepEnd.Distance -> {
            val speed = speedForWatts(step.target.watts)
            if (speed > 0) end.meters / speed else 0.0
        }

        is StepEnd.Time -> {
            end.seconds
        }

        is StepEnd.Goal -> {
            end.minSeconds
        }
    }

fun speedForWatts(watts: Double): Double {
    val pace = wattsToPace(watts)
    return if (pace.isFinite() && pace > 0) 500.0 / pace else 0.0
}

fun trackGoalSec(
    state: GuideState,
    steps: List<TrackStep> = trackSteps(state, state.timeSec),
): Double = steps.lastOrNull()?.endSec ?: state.timeSec

fun extrapolationSec(
    lastStateNanos: Long,
    nowNanos: Long,
): Double = ((nowNanos - lastStateNanos) / 1_000_000_000.0).coerceIn(0.0, TRACK_MAX_EXTRAPOLATION_SEC)

const val STRIP_WIDTH = 628f
const val STRIP_HEIGHT = 150f
const val STRIP_MARGIN = 20f
const val STRIP_BOTTOM = 16f
const val STRIP_MAX_BAR_HEIGHT = 84f

data class StripBar(
    val index: Int,
    val step: Step,
    val startFraction: Float,
    val endFraction: Float,
    val heightFraction: Float,
    val fill: Float,
)

data class StripLayout(
    val bars: List<StripBar>,
    val markerFraction: Float?,
)

fun stripLayout(state: GuideState): StripLayout {
    val steps = trackSteps(state, state.timeSec)
    val durations = steps.map { max(0.0, it.endSec - it.startSec) }
    val total = durations.sum().takeIf { it > 0.0 } ?: 1.0
    val maxWatts =
        state.workout.steps
            .maxOf { it.target.watts }
            .coerceAtLeast(1.0)
    var cursor = 0.0
    val bars =
        steps.mapIndexed { position, trackStep ->
            val start = (cursor / total).toFloat().coerceIn(0f, 1f)
            cursor += durations[position]
            val end = (cursor / total).toFloat().coerceIn(0f, 1f)
            val fill =
                when {
                    state.finished || trackStep.index < state.stepIndex -> 1f
                    trackStep.index == state.stepIndex -> state.progress.toFloat().coerceIn(0f, 1f)
                    else -> 0f
                }
            val height = (trackStep.step.target.watts / maxWatts * (STRIP_MAX_BAR_HEIGHT / STRIP_HEIGHT)).toFloat()
            StripBar(trackStep.index, trackStep.step, start, end, height, fill)
        }
    val marker =
        if (state.finished) {
            null
        } else {
            val current = steps.firstOrNull { it.index == state.stepIndex }
            val duration = durations.getOrNull(state.stepIndex) ?: 0.0
            if (current == null || total <= 0.0) {
                null
            } else {
                val prefix = durations.take(state.stepIndex).sum()
                val elapsed = (state.timeSec - current.startSec).coerceIn(0.0, max(duration, 0.0))
                ((prefix + elapsed) / total).toFloat().coerceIn(0f, 1f)
            }
        }
    return StripLayout(bars, marker)
}

fun stripBarLabel(
    state: GuideState,
    bar: StripBar,
): String? {
    if (bar.step.kind != StepKind.WORK) return null
    val done = state.finished || bar.index < state.stepIndex
    if (done) {
        val score = state.steps.getOrNull(bar.index)?.score ?: return null
        return "${(score * 100).roundToInt()}%"
    }
    return if (state.intervals == 1) null else workIntervalNumber(state.workout, bar.index).toString()
}

fun stripBarFilled(
    state: GuideState,
    bar: StripBar,
): Boolean = state.finished || bar.index < state.stepIndex

fun workIntervalNumber(
    workout: Workout,
    stepIndex: Int,
): Int = workout.steps.take(stepIndex + 1).count { it.kind == StepKind.WORK }

fun stripLeftText(state: GuideState): String =
    if (state.finished) {
        "Plan complete"
    } else {
        "about ${ceil(state.secondsToGoal / 60.0).toInt()} min to go"
    }

fun stripRightText(state: GuideState): String? = state.score?.let { "${(it * 100).roundToInt()}% in the channel" }

fun fitsBar(
    barWidth: Float,
    textWidth: Float,
    padding: Float,
): Boolean = textWidth + 2 * padding <= barWidth
