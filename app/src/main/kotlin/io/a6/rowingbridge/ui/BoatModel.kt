package io.a6.rowingbridge.ui

import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.Measure
import io.a6.rowingbridge.workout.Remaining
import io.a6.rowingbridge.workout.Step
import io.a6.rowingbridge.workout.StepKind
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

const val BOAT_UNITS_PER_M = 9f
const val BOAT_LENGTH = 150f
const val BOAT_EDGE_MARGIN = 16f
const val BOAT_CENTER_X = TRACK_WIDTH / 2f
const val BOAT_MAX_HALF_OFFSET = BOAT_CENTER_X - BOAT_LENGTH / 2f - BOAT_EDGE_MARGIN
const val BOAT_FINISH_METERS = 100.0
const val BOAT_FINISH_SECONDS = 20.0

data class BoatLayout(
    val rowerX: Float,
    val paceX: Float,
    /** Which edge holds the pace boat: -1 left, 1 right, 0 when it fits. */
    val paceClamped: Int,
)

private fun paceSpeed(step: Step): Double = speedForWatts(step.target.watts)

/** Metres the rower is ahead (+) or behind (−) the pace boat in the current work step. */
fun paceBoatGap(state: GuideState): Double? {
    if (state.finished) return null
    val step = state.step
    if (step.kind != StepKind.WORK || step.judgedBy != Measure.POWER) return null
    val progress = state.steps.getOrNull(state.stepIndex)
    val startM = progress?.startM ?: state.distanceM
    val startSec = progress?.startSec ?: state.timeSec
    val rower = state.distanceM - startM
    val pace = (state.timeSec - startSec) * paceSpeed(step)
    return rower - pace
}

/** Whether the countdown replaces the rower's step with a pace boat at the next work step. */
fun countdownPaceBoat(state: GuideState): Boolean =
    !state.finished &&
        state.countdown != null &&
        state.step.kind != StepKind.WORK &&
        state.next?.let { it.kind == StepKind.WORK && it.judgedBy == Measure.POWER } == true

fun showsPaceBoat(state: GuideState): Boolean = paceBoatGap(state) != null || countdownPaceBoat(state)

fun boatGapText(gapM: Double): String {
    if (abs(gapM) < 1.0) return "level"
    val meters = abs(gapM).roundToInt()
    return if (gapM > 0) "$meters m ahead" else "$meters m behind"
}

/** How far the rower moves in a second, as far as the last step readings tell. */
fun rowerSpeed(state: GuideState): Double {
    val progress = state.steps.getOrNull(state.stepIndex)
    val startSec = progress?.startSec
    val startM = progress?.startM
    if (startSec != null && startM != null && state.timeSec - startSec >= 1.0) {
        val speed = (state.distanceM - startM) / (state.timeSec - startSec)
        if (speed > 0.0 && speed.isFinite()) return speed
    }
    return paceSpeed(state.step)
}

fun extrapolatedDistance(
    state: GuideState,
    offsetSec: Double,
): Double {
    val offset = offsetSec.coerceIn(0.0, TRACK_MAX_EXTRAPOLATION_SEC)
    return state.distanceM + rowerSpeed(state) * offset
}

fun extrapolatedGap(
    state: GuideState,
    offsetSec: Double,
): Double? {
    val gap = paceBoatGap(state) ?: return null
    val offset = offsetSec.coerceIn(0.0, TRACK_MAX_EXTRAPOLATION_SEC)
    if (offset == 0.0) return gap
    return gap + (rowerSpeed(state) - paceSpeed(state.step)) * offset
}

fun boatLayout(gapM: Double): BoatLayout {
    val half = (gapM * BOAT_UNITS_PER_M / 2.0).toFloat()
    val clamped = half.coerceIn(-BOAT_MAX_HALF_OFFSET, BOAT_MAX_HALF_OFFSET)
    val paceClamped =
        when {
            half > BOAT_MAX_HALF_OFFSET -> -1
            half < -BOAT_MAX_HALF_OFFSET -> 1
            else -> 0
        }
    return BoatLayout(BOAT_CENTER_X + clamped, BOAT_CENTER_X - clamped, paceClamped)
}

/** Metres from the rower to the checkered line, when it is close enough to show. */
fun finishLineAheadM(state: GuideState): Double? {
    if (state.finished) return null
    if (state.stepIndex == state.workout.steps.lastIndex) {
        val speed = paceSpeed(state.step)
        return when (val goal = state.workout.goal) {
            is Goal.Distance -> {
                (goal.meters - state.distanceM).takeIf { it <= BOAT_FINISH_METERS }
            }

            is Goal.Time -> {
                (goal.seconds - state.timeSec).takeIf { it <= BOAT_FINISH_SECONDS }?.times(speed)
            }
        }
    }
    if (state.step.kind != StepKind.WORK) return null
    val speed = paceSpeed(state.step)
    return when (val remaining = state.remaining) {
        is Remaining.Meters -> remaining.value.takeIf { it <= BOAT_FINISH_METERS }
        is Remaining.Seconds -> remaining.value.takeIf { it <= BOAT_FINISH_SECONDS }?.times(speed)
    }
}

/** Where in its stroke cycle the boat is, from 0 to 1. */
fun oarPhase(
    nowSec: Double,
    sinceSec: Double,
    rateSpm: Double,
): Float {
    if (rateSpm <= 0.0) return 0f
    val cycles = (nowSec - sinceSec) * rateSpm / 60.0
    return (cycles - floor(cycles)).toFloat()
}

/** Rate of the newest stroke, or the step's target before the first stroke. */
fun rowerRate(state: GuideState): Double {
    val spm = state.strokes.lastOrNull()?.spm ?: 0.0
    return if (spm > 0.0) {
        spm
    } else {
        state.step.target.spm
            .toDouble()
    }
}

fun rowerStrokeSec(state: GuideState): Double =
    state.strokes.lastOrNull()?.timeSec
        ?: state.steps.getOrNull(state.stepIndex)?.startSec
        ?: state.timeSec
