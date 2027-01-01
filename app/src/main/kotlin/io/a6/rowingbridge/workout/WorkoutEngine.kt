package io.a6.rowingbridge.workout

import io.a6.rowingbridge.Zone
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class Reading(
    val timeSec: Double,
    val distanceM: Double,
    val strokes: Int,
    val watts: Double,
    val spm: Double,
    val heartRate: Int? = null,
)

sealed interface Remaining {
    data class Meters(
        val value: Double,
    ) : Remaining

    data class Seconds(
        val value: Double,
    ) : Remaining
}

data class StepProgress(
    val startSec: Double? = null,
    val startM: Double? = null,
    val endSec: Double? = null,
    val endM: Double? = null,
    val score: Double? = null,
)

enum class Cue { BUILD, HOLD, PUSH, EASE, EASY, DONE }

data class GuidedStroke(
    val timeSec: Double,
    val watts: Double,
    val spm: Double,
    val stepIndex: Int,
    val zone: Zone,
)

data class GuideState(
    val stepIndex: Int,
    val step: Step,
    val next: Step?,
    val interval: Int,
    val intervals: Int,
    val steps: List<StepProgress>,
    val remaining: Remaining,
    val progress: Double,
    val secondsToNext: Double,
    val secondsToGoal: Double,
    val countdown: Int?,
    val zone: Zone,
    val cue: Cue,
    val streak: Int,
    val score: Double?,
    val strokes: List<GuidedStroke>,
    val nudge: Nudge?,
    val finished: Boolean,
    val secondsSinceFinish: Double,
    val timeSec: Double,
    val distanceM: Double,
    val workout: Workout,
    val canSkip: Boolean = false,
    val adjustedPercent: Int = 0,
    val recoverTo: Int? = null,
)

class WorkoutEngine(
    workout: Workout,
    private val adjust: Boolean = false,
    private val maxHeartRate: MaxHeartRate? = null,
) {
    private val originalSteps = workout.steps
    private val originalAbilities = workout.abilities
    private var steps = workout.steps
    private var currentWorkout = workout
    val workout: Workout
        get() = currentWorkout
    private val intervals = steps.count { it.kind == StepKind.WORK }
    private val stepStates = List(steps.size) { StepState() }
    private val positions = ArrayDeque<Position>()
    private val recentStrokes = ArrayDeque<GuidedStroke>()
    private val heartRateTarget: Int? = maxHeartRate?.let { (it.bpm * HEART_RATE_REST_SHARE).roundToInt() }

    private var started = false
    private var stepIndex = 0
    private var finished = false
    private var finishTime = 0.0
    private var lastTime = 0.0
    private var lastDistance = 0.0
    private var lastStrokes = 0
    private var lastStrokeTime = 0.0
    private var pending: PendingStroke? = null

    private var judgedWork = 0
    private var inChannelWork = 0
    private var streak = 0
    private var adjustmentPercent = 0

    private var countdownStepIndex: Int? = null
    private var countdownValue: Int? = null

    private var nudgeNumber = 0
    private var activeNudge: ActiveNudge? = null

    fun update(reading: Reading): GuideState {
        if (!started) {
            start(reading)
        } else {
            val time = max(reading.timeSec, lastTime)
            val distance = max(reading.distanceM, lastDistance)
            advanceSteps(lastTime, lastDistance, time, distance)
            processStrokes(reading)
            lastTime = time
            lastDistance = distance
            recordPosition(time, distance)
        }
        if (!finished) {
            collectHeartRate(reading.heartRate)
            adjustRest(reading.heartRate)
        }
        return state(reading)
    }

    fun record(): WorkoutRecord {
        val plannedWorkSteps = originalSteps.count { it.kind == StepKind.WORK }
        val plannedWatts = originalSteps.filter { it.kind == StepKind.WORK }.map { it.target.watts }
        if (!started) {
            return WorkoutRecord(
                workout.type,
                workout.goal,
                workout.abilities,
                emptyList(),
                plannedWorkSteps,
                plannedWatts,
            )
        }
        val records = mutableListOf<StepRecord>()
        for (index in 0..stepIndex) {
            val step = steps[index]
            val state = stepStates[index]
            val startSec = state.startSec ?: continue
            val ended = finished || index < stepIndex
            var strokes = state.strokes
            var watts = state.strokeWatts
            var spm = state.strokeSpm
            var judged = state.judged
            var inChannel = state.inChannel
            var above = state.above
            val last = pending?.takeIf { it.stepIndex == index && !(finished && it.timeSec >= finishTime) }
            if (last != null) {
                strokes++
                watts += last.watts
                spm += last.spm
                if (step.kind == StepKind.WORK) {
                    when (strokeZone(last, step, state)) {
                        Zone.NONE -> {}

                        Zone.IN -> {
                            judged++
                            inChannel++
                        }

                        Zone.HIGH -> {
                            judged++
                            above++
                        }

                        Zone.LOW -> {
                            judged++
                        }
                    }
                }
            }
            val hasStrokes = strokes > 0
            val share = step.kind == StepKind.WORK && judged > 0
            records +=
                StepRecord(
                    kind = step.kind,
                    target = step.target,
                    judgedBy = step.judgedBy,
                    startSec = startSec,
                    endSec = if (ended) state.endSec ?: lastTime else lastTime,
                    startM = state.startM ?: lastDistance,
                    endM = if (ended) state.endM ?: lastDistance else lastDistance,
                    complete = ended && !state.skipped,
                    inChannel = if (share) inChannel.toDouble() / judged else null,
                    above = if (share) above.toDouble() / judged else null,
                    avgWatts = if (hasStrokes) watts / strokes else 0.0,
                    avgSpm = if (hasStrokes) spm / strokes else 0.0,
                    avgHeartRate =
                        if (state.heartRateCount > 0) {
                            (state.heartRateSum.toDouble() / state.heartRateCount).roundToInt()
                        } else {
                            null
                        },
                    maxHeartRate = state.heartRateMax,
                )
        }
        return WorkoutRecord(
            workout.type,
            workout.goal,
            workout.abilities,
            records,
            plannedWorkSteps,
            plannedWatts,
        )
    }

    private fun collectHeartRate(heartRate: Int?) {
        if (heartRate == null) return
        val state = stepStates[stepIndex]
        state.heartRateSum += heartRate
        state.heartRateCount++
        state.heartRateMax = maxOf(state.heartRateMax ?: heartRate, heartRate)
    }

    private fun adjustRest(heartRate: Int?) {
        val max = maxHeartRate ?: return
        val target = heartRateTarget ?: return
        if (!restFollowsHeart()) return
        val step = steps[stepIndex]
        val state = stepStates[stepIndex]
        if (state.heartReleased) return
        val time = lastTime
        val distance = lastDistance
        if (heartRate == null) {
            state.heartRecoveredSince = null
            return
        }
        val remainingSec = remainingSeconds(step, state, time, distance)
        if ((countdownStepIndex == stepIndex && countdownValue != null) || remainingSec <= COUNTDOWN_FROM) return
        if (heartRate <= target) {
            val since = state.heartRecoveredSince ?: time.also { state.heartRecoveredSince = it }
            if (time - since >= HEART_RECOVERED_SEC && restHalfDone(stepIndex, state, time, distance)) {
                if (remainingSec > COUNTDOWN_FROM) shortenRest(stepIndex, step, state, time, distance)
                state.heartReleased = true
            }
        } else {
            state.heartRecoveredSince = null
            if (max.tested && remainingSec < HEART_REST_HOLD_SEC) {
                extendRest(stepIndex, step, state, time, distance)
            }
        }
    }

    private fun remainingSeconds(
        step: Step,
        state: StepState,
        time: Double,
        distance: Double,
    ): Double {
        val remaining = remainingFor(step, state, time, distance)
        return secondsToNext(step, state, remaining, time, distance)
    }

    private fun restHalfDone(
        index: Int,
        state: StepState,
        time: Double,
        distance: Double,
    ): Boolean =
        when (val end = originalSteps[index].end) {
            is StepEnd.Distance -> {
                distance - (state.startM ?: distance) >= end.meters / 2
            }

            is StepEnd.Time -> {
                time - (state.startSec ?: time) >= end.seconds / 2
            }

            is StepEnd.Goal -> {
                false
            }
        }

    private fun shortenRest(
        index: Int,
        step: Step,
        state: StepState,
        time: Double,
        distance: Double,
    ) {
        val keep = COUNTDOWN_FROM.toDouble()
        val end =
            when (step.end) {
                is StepEnd.Time -> {
                    StepEnd.Time(time - (state.startSec ?: time) + keep)
                }

                is StepEnd.Distance -> {
                    val speed = recentSpeed(time) ?: targetSpeed(step)
                    StepEnd.Distance(distance - (state.startM ?: distance) + keep * speed)
                }

                is StepEnd.Goal -> {
                    return
                }
            }
        setStepEnd(index, end)
    }

    private fun extendRest(
        index: Int,
        step: Step,
        state: StepState,
        time: Double,
        distance: Double,
    ) {
        val planned = originalSteps[index].end
        val end =
            when (val current = step.end) {
                is StepEnd.Time -> {
                    if (planned !is StepEnd.Time) return
                    val elapsed = time - (state.startSec ?: time)
                    val limit = planned.seconds * HEART_REST_MAX_SHARE
                    val next = min(elapsed + HEART_REST_HOLD_SEC, limit)
                    if (next > current.seconds) StepEnd.Time(next) else return
                }

                is StepEnd.Distance -> {
                    if (planned !is StepEnd.Distance) return
                    val elapsed = distance - (state.startM ?: distance)
                    val speed = recentSpeed(time) ?: targetSpeed(step)
                    val limit = planned.meters * HEART_REST_MAX_SHARE
                    val next = min(elapsed + HEART_REST_HOLD_SEC * speed, limit)
                    if (next > current.meters) StepEnd.Distance(next) else return
                }

                is StepEnd.Goal -> {
                    return
                }
            }
        setStepEnd(index, end)
    }

    private fun setStepEnd(
        index: Int,
        end: StepEnd,
    ) {
        steps = fillGoal(steps.mapIndexed { itemIndex, item -> if (itemIndex == index) item.copy(end = end) else item })
        currentWorkout = currentWorkout.copy(steps = steps)
    }

    /** The last cooldown makes up for changed rests, so a distance goal still ends where it was set. */
    private fun fillGoal(steps: List<Step>): List<Step> {
        val goal = workout.goal as? Goal.Distance ?: return steps
        val last = steps.last()
        val planned = (originalSteps.last().end as? StepEnd.Distance)?.meters ?: return steps
        if (last.kind != StepKind.COOLDOWN) return steps
        val before = steps.dropLast(1).sumOf { (it.end as? StepEnd.Distance ?: return steps).meters }
        val shortest = min(planned, Planner.MIN_COOLDOWN_SEC * targetSpeed(last))
        return steps.dropLast(1) + last.copy(end = StepEnd.Distance(max(goal.meters - before, shortest)))
    }

    private fun restFollowsHeart(): Boolean =
        (workout.type == WorkoutType.REPEATS_500 || workout.type == WorkoutType.PYRAMID) &&
            steps[stepIndex].kind == StepKind.EASY &&
            steps.getOrNull(stepIndex + 1)?.kind == StepKind.WORK

    private fun recoverTarget(
        reading: Reading,
        state: StepState,
        countdown: Int?,
        secondsToNext: Double,
    ): Int? {
        // Without a tested maximum the rest doesn't wait, so it shouldn't promise to.
        if (finished || maxHeartRate?.tested != true || !restFollowsHeart()) return null
        if (state.heartReleased || reading.heartRate == null || countdown != null) return null
        if (secondsToNext <= COUNTDOWN_FROM) return null
        return heartRateTarget
    }

    private fun start(reading: Reading) {
        started = true
        stepIndex = 0
        val state = stepStates[0]
        state.startSec = reading.timeSec
        state.startM = reading.distanceM
        lastTime = reading.timeSec
        lastDistance = reading.distanceM
        lastStrokes = reading.strokes
        lastStrokeTime = reading.timeSec
        if (reading.strokes > 0) {
            pending = PendingStroke(reading.timeSec, reading.watts, reading.spm, 0)
        }
        recordPosition(reading.timeSec, reading.distanceM)
    }

    private fun advanceSteps(
        fromTime: Double,
        fromDistance: Double,
        toTime: Double,
        toDistance: Double,
    ) {
        var cursor = 0.0
        var guard = 0
        while (!finished && guard <= steps.size) {
            guard++
            val fraction = boundaryFraction(stepIndex, fromTime, fromDistance, toTime, toDistance, cursor) ?: break
            val boundary = fraction.coerceIn(cursor, 1.0)
            val time = fromTime + boundary * (toTime - fromTime)
            val distance = fromDistance + boundary * (toDistance - fromDistance)
            val state = stepStates[stepIndex]
            state.endSec = time
            state.endM = distance
            adjustAfter(stepIndex)
            if (stepIndex == steps.lastIndex) {
                finished = true
                finishTime = time
                break
            }
            stepIndex++
            val next = stepStates[stepIndex]
            next.startSec = time
            next.startM = distance
            cursor = boundary
        }
    }

    private fun adjustAfter(index: Int) {
        if (!adjust || workout.type.benchmark) return
        val step = steps[index]
        if (step.kind != StepKind.WORK || step.judgedBy != Measure.POWER) return
        val state = stepStates[index]
        if (state.judged == 0) return
        val delta =
            when {
                (state.judged - state.inChannel - state.above) * 2 > state.judged -> {
                    -ADJUST_STEP_PERCENT
                }

                state.above * 2 > state.judged -> {
                    ADJUST_STEP_PERCENT
                }

                else -> {
                    0
                }
            }
        if (delta == 0) return
        val next = (adjustmentPercent + delta).coerceIn(-MAX_ADJUST_PERCENT, MAX_ADJUST_PERCENT)
        if (next == adjustmentPercent) return
        adjustmentPercent = next
        steps =
            steps.mapIndexed { stepIndex, item ->
                if (stepIndex > index && item.kind == StepKind.WORK && item.judgedBy == Measure.POWER) {
                    val original = originalSteps[stepIndex]
                    item.copy(
                        target = item.target.copy(watts = original.target.watts * (1.0 + next / 100.0)),
                    )
                } else {
                    item
                }
            }
        currentWorkout =
            currentWorkout.copy(
                steps = steps,
                abilities =
                    originalAbilities
                        .copy(intervalWatts = originalAbilities.intervalWatts * (1.0 + next / 100.0)),
            )
    }

    /** Ends the current step now and jumps to the first cooldown, if there is one. */
    fun skipToCooldown(): GuideState? {
        if (!started || finished) return null
        if (steps[stepIndex].kind == StepKind.COOLDOWN) return null
        val target = steps.indices.firstOrNull { it > stepIndex && steps[it].kind == StepKind.COOLDOWN } ?: return null
        val state = stepStates[stepIndex]
        state.endSec = lastTime
        state.endM = lastDistance
        for (index in stepIndex until target) stepStates[index].skipped = true
        stepIndex = target
        val next = stepStates[target]
        next.startSec = lastTime
        next.startM = lastDistance
        pending = null
        activeNudge = null
        countdownStepIndex = null
        countdownValue = null
        return state(Reading(lastTime, lastDistance, lastStrokes, 0.0, 0.0))
    }

    private fun boundaryFraction(
        index: Int,
        fromTime: Double,
        fromDistance: Double,
        toTime: Double,
        toDistance: Double,
        cursor: Double,
    ): Double? {
        val state = stepStates[index]
        val end = steps[index].end
        return when (end) {
            is StepEnd.Distance -> {
                val threshold = (state.startM ?: fromDistance) + end.meters
                if (toDistance < threshold) {
                    null
                } else {
                    max(cursor, distanceFraction(threshold, fromDistance, toDistance, cursor))
                }
            }

            is StepEnd.Time -> {
                val threshold = (state.startSec ?: fromTime) + end.seconds
                if (toTime < threshold) {
                    null
                } else {
                    max(cursor, timeFraction(threshold, fromTime, toTime, cursor))
                }
            }

            is StepEnd.Goal -> {
                val goalFraction =
                    when (val goal = workout.goal) {
                        is Goal.Distance -> {
                            if (toDistance >= goal.meters) {
                                distanceFraction(goal.meters.toDouble(), fromDistance, toDistance, cursor)
                            } else {
                                null
                            }
                        }

                        is Goal.Time -> {
                            if (toTime >= goal.seconds) {
                                timeFraction(goal.seconds.toDouble(), fromTime, toTime, cursor)
                            } else {
                                null
                            }
                        }
                    } ?: return null
                val minThreshold = (state.startSec ?: fromTime) + end.minSeconds
                val minFraction =
                    if (toTime >= minThreshold) {
                        timeFraction(minThreshold, fromTime, toTime, cursor)
                    } else {
                        return null
                    }
                max(cursor, max(goalFraction, minFraction))
            }
        }
    }

    private fun distanceFraction(
        threshold: Double,
        from: Double,
        to: Double,
        fallback: Double,
    ): Double = if (to > from) (threshold - from) / (to - from) else fallback

    private fun timeFraction(
        threshold: Double,
        from: Double,
        to: Double,
        fallback: Double,
    ): Double = if (to > from) (threshold - from) / (to - from) else fallback

    private fun processStrokes(reading: Reading) {
        if (reading.strokes > lastStrokes) {
            pending?.let(::finishStroke)
            pending = PendingStroke(reading.timeSec, reading.watts, reading.spm, stepIndex)
            lastStrokeTime = reading.timeSec
            lastStrokes = reading.strokes
        } else {
            pending?.let { stroke ->
                if (reading.watts > 0) stroke.watts = reading.watts
                if (reading.spm > 0) stroke.spm = reading.spm
            }
        }
    }

    private fun finishStroke(stroke: PendingStroke) {
        val step = steps[stroke.stepIndex]
        val state = stepStates[stroke.stepIndex]
        val zone = strokeZone(stroke, step, state)
        val judged = zone != Zone.NONE
        val afterFinish = finished && stroke.timeSec >= finishTime
        if (!afterFinish) {
            state.strokes++
            state.strokeWatts += stroke.watts
            state.strokeSpm += stroke.spm
        }
        // Strokes from the grace period would make the average look too low right after it.
        if (judged) {
            state.recent.addLast(StrokeValues(stroke.watts, stroke.spm))
            while (state.recent.size > ZONE_STROKE_COUNT) state.recent.removeFirst()
        }
        if (step.kind == StepKind.WORK && judged && !afterFinish && !state.skipped) {
            state.judged++
            judgedWork++
            when (zone) {
                Zone.IN -> {
                    state.inChannel++
                    inChannelWork++
                    streak++
                }

                Zone.HIGH -> {
                    state.above++
                    streak = 0
                }

                else -> {
                    streak = 0
                }
            }
        }
        recentStrokes.addLast(GuidedStroke(stroke.timeSec, stroke.watts, stroke.spm, stroke.stepIndex, zone))
        while (recentStrokes.size > RECENT_STROKE_COUNT) recentStrokes.removeFirst()
    }

    private fun strokeZone(
        stroke: PendingStroke,
        step: Step,
        state: StepState,
    ): Zone {
        if (finished && stroke.timeSec >= finishTime) return Zone.NONE
        val start = state.startSec ?: stroke.timeSec
        val grace = graceFor(step)
        if (stroke.timeSec - start < grace) return Zone.NONE
        return zoneFor(step, stroke.watts, stroke.spm)
    }

    private fun zoneFor(
        step: Step,
        watts: Double,
        spm: Double,
    ): Zone {
        val target = if (step.judgedBy == Measure.POWER) step.target.watts else step.target.spm.toDouble()
        val value = if (step.judgedBy == Measure.POWER) watts else spm
        val allowed = tolerance(step)
        return when {
            value < target - allowed -> if (step.kind == StepKind.WORK) Zone.LOW else Zone.IN
            value > target + allowed -> Zone.HIGH
            else -> Zone.IN
        }
    }

    private fun averageZone(
        step: Step,
        state: StepState,
    ): Zone {
        if (state.recent.isEmpty()) return Zone.NONE
        val watts = state.recent.sumOf { it.watts } / state.recent.size
        val spm = state.recent.sumOf { it.spm } / state.recent.size
        return zoneFor(step, watts, spm)
    }

    private fun displayedZone(
        time: Double,
        step: Step,
        state: StepState,
        average: Zone,
    ): Zone {
        if (finished) return Zone.NONE
        val start = state.startSec ?: time
        val grace = graceFor(step)
        if (time - start < grace) return Zone.NONE
        if (step.kind == StepKind.WORK && time - lastStrokeTime >= STOP_SEC) return Zone.LOW
        return average
    }

    private fun graceFor(step: Step): Double = if (step.kind == StepKind.WORK) WORK_GRACE_SEC else OTHER_GRACE_SEC

    private fun recordPosition(
        time: Double,
        distance: Double,
    ) {
        positions.addLast(Position(time, distance))
        while (positions.size > 1 && time - positions.first().time > SPEED_WINDOW_SEC) {
            positions.removeFirst()
        }
    }

    private fun recentSpeed(time: Double): Double? {
        val first = positions.firstOrNull() ?: return null
        val last = positions.lastOrNull() ?: return null
        val span = last.time - first.time
        if (span <= 0.0) return null
        val speed = (last.distance - first.distance) / span
        if (speed <= 0.01) return null
        return speed
    }

    private fun targetSpeed(step: Step): Double {
        val pace = wattsToPace(step.target.watts)
        return if (pace.isFinite() && pace > 0) 500.0 / pace else FALLBACK_SPEED
    }

    private fun remainingFor(
        step: Step,
        state: StepState,
        time: Double,
        distance: Double,
    ): Remaining {
        if (finished) {
            return when (step.end) {
                is StepEnd.Distance -> {
                    Remaining.Meters(0.0)
                }

                is StepEnd.Time -> {
                    Remaining.Seconds(0.0)
                }

                is StepEnd.Goal -> {
                    when (workout.goal) {
                        is Goal.Distance -> Remaining.Meters(0.0)
                        is Goal.Time -> Remaining.Seconds(0.0)
                    }
                }
            }
        }
        return when (val end = step.end) {
            is StepEnd.Distance -> {
                Remaining.Meters(
                    max(0.0, (state.startM ?: distance) + end.meters - distance),
                )
            }

            is StepEnd.Time -> {
                Remaining.Seconds(
                    max(0.0, (state.startSec ?: time) + end.seconds - time),
                )
            }

            is StepEnd.Goal -> {
                val goalReached =
                    when (val goal = workout.goal) {
                        is Goal.Distance -> distance >= goal.meters
                        is Goal.Time -> time >= goal.seconds
                    }
                if (goalReached) {
                    val elapsed = time - (state.startSec ?: time)
                    Remaining.Seconds(max(0.0, end.minSeconds - elapsed))
                } else {
                    when (val goal = workout.goal) {
                        is Goal.Distance -> Remaining.Meters(max(0.0, goal.meters - distance))
                        is Goal.Time -> Remaining.Seconds(max(0.0, goal.seconds - time))
                    }
                }
            }
        }
    }

    private fun progressFor(
        step: Step,
        state: StepState,
        time: Double,
        distance: Double,
    ): Double {
        if (finished) return 1.0
        val stepElapsed = time - (state.startSec ?: time)
        val fraction =
            when (val end = step.end) {
                is StepEnd.Distance -> {
                    val travelled = distance - (state.startM ?: distance)
                    if (end.meters > 0) travelled / end.meters else 1.0
                }

                is StepEnd.Time -> {
                    if (end.seconds > 0) stepElapsed / end.seconds else 1.0
                }

                is StepEnd.Goal -> {
                    val stepStartM = state.startM ?: distance
                    val goalFraction =
                        when (val goal = workout.goal) {
                            is Goal.Distance -> {
                                if (goal.meters > stepStartM) {
                                    (distance - stepStartM) / (goal.meters - stepStartM)
                                } else {
                                    1.0
                                }
                            }

                            is Goal.Time -> {
                                val start = state.startSec ?: time
                                if (goal.seconds > start) (time - start) / (goal.seconds - start) else 1.0
                            }
                        }
                    val minFraction = if (end.minSeconds > 0) stepElapsed / end.minSeconds else 1.0
                    min(goalFraction, minFraction)
                }
            }
        return fraction.coerceIn(0.0, 1.0)
    }

    private fun secondsToNext(
        step: Step,
        state: StepState,
        remaining: Remaining,
        time: Double,
        distance: Double,
    ): Double {
        if (finished) return 0.0
        val speed = recentSpeed(time) ?: targetSpeed(step)
        return when (val end = step.end) {
            is StepEnd.Distance -> {
                ((remaining as Remaining.Meters).value / speed).coerceAtLeast(0.0)
            }

            is StepEnd.Time -> {
                ((remaining as Remaining.Seconds).value).coerceAtLeast(0.0)
            }

            is StepEnd.Goal -> {
                val elapsed = time - (state.startSec ?: time)
                val minRemaining = max(0.0, end.minSeconds - elapsed)
                val goalSeconds =
                    when (val goal = workout.goal) {
                        is Goal.Distance -> max(0.0, goal.meters - distance) / speed
                        is Goal.Time -> max(0.0, goal.seconds - time)
                    }
                max(goalSeconds, minRemaining)
            }
        }
    }

    private fun secondsToGoal(time: Double): Double {
        if (finished) return 0.0
        var remaining = 0.0
        var projectedTime = time
        var projectedDistance = lastDistance
        val currentDistance = lastDistance
        for (index in stepIndex until steps.size) {
            val step = steps[index]
            val state = stepStates[index]
            val speed = targetSpeed(step)
            when (val end = step.end) {
                is StepEnd.Distance -> {
                    val meters =
                        if (index == stepIndex) {
                            max(0.0, (state.startM ?: currentDistance) + end.meters - currentDistance)
                        } else {
                            end.meters
                        }
                    val duration = meters / speed
                    remaining += duration
                    projectedTime += duration
                    projectedDistance += meters
                }

                is StepEnd.Time -> {
                    val seconds =
                        if (index == stepIndex) {
                            max(0.0, (state.startSec ?: time) + end.seconds - time)
                        } else {
                            end.seconds
                        }
                    remaining += seconds
                    projectedTime += seconds
                    projectedDistance += seconds * speed
                }

                is StepEnd.Goal -> {
                    val stepElapsed = if (index == stepIndex) time - (state.startSec ?: time) else 0.0
                    val minRemaining = max(0.0, end.minSeconds - stepElapsed)
                    val goalDuration =
                        when (val goal = workout.goal) {
                            is Goal.Distance -> max(0.0, goal.meters - projectedDistance) / speed
                            is Goal.Time -> max(0.0, goal.seconds - projectedTime)
                        }
                    return remaining + max(goalDuration, minRemaining)
                }
            }
        }
        return remaining
    }

    private fun updateCountdown(
        time: Double,
        secondsToNext: Double,
    ): Int? {
        if (finished) {
            countdownStepIndex = null
            countdownValue = null
            return null
        }
        val next = steps.getOrNull(stepIndex + 1)
        if (next?.kind != StepKind.WORK) {
            countdownStepIndex = null
            countdownValue = null
            return null
        }
        if (countdownStepIndex != stepIndex) {
            countdownStepIndex = stepIndex
            countdownValue = null
        }
        val estimate =
            if (secondsToNext > 0 && secondsToNext.isFinite()) {
                ceil(secondsToNext).toInt().coerceIn(1, COUNTDOWN_FROM)
            } else {
                1
            }
        val current = countdownValue
        if (current == null) {
            if (secondsToNext <= COUNTDOWN_FROM) countdownValue = estimate
        } else {
            countdownValue = min(current, estimate)
        }
        return countdownValue
    }

    private fun updateBelowAndSlipping(
        state: StepState,
        averageZone: Zone,
        displayedZone: Zone,
        time: Double,
    ) {
        if (displayedZone == Zone.IN) state.hadInChannel = true
        if (averageZone == Zone.LOW && state.lastAverageZone != Zone.LOW && state.hadInChannel) {
            state.slippingPending = true
        }
        if (averageZone != Zone.LOW) state.slippingPending = false
        state.lastAverageZone = averageZone
        if (displayedZone == Zone.LOW) {
            if (state.belowSinceSec == null) state.belowSinceSec = time
        } else {
            state.belowSinceSec = null
        }
    }

    private fun chooseNudge(
        state: StepState,
        step: Step,
        remaining: Remaining,
        displayedZone: Zone,
        averageZone: Zone,
        stepElapsed: Double,
        countdown: Int?,
        time: Double,
    ): Nudge? {
        if (workout.type == WorkoutType.STEP_TEST) return null
        if (finished || step.kind != StepKind.WORK) return null
        if (stepElapsed < NUDGE_MIN_STEP_ELAPSED_SEC) return null
        if (displayedZone != Zone.LOW) return null
        if (countdown != null) return null
        if (state.nudgeCount >= NUDGE_MAX_PER_STEP) return null
        val belowFor = state.belowSinceSec?.let { time - it } ?: 0.0
        val kind =
            when {
                belowFor > JUST_FINISH_SEC -> {
                    if (state.justFinishGiven) return null else NudgeKind.JUST_FINISH
                }

                !state.lastPushGiven && nearEnd(remaining) -> {
                    NudgeKind.LAST_PUSH
                }

                averageZone == Zone.LOW && state.slippingPending -> {
                    NudgeKind.SLIPPING
                }

                else -> {
                    null
                }
            } ?: return null
        val minimumGap = if (kind == NudgeKind.LAST_PUSH) LAST_PUSH_GAP_SEC else NUDGE_GAP_SEC
        val last = state.lastNudgeSec
        if (last != null && time - last < minimumGap) return null
        return Nudge(kind, ++nudgeNumber)
    }

    private fun nearEnd(remaining: Remaining): Boolean =
        when (remaining) {
            is Remaining.Meters -> remaining.value <= LAST_PUSH_METERS
            is Remaining.Seconds -> remaining.value <= LAST_PUSH_SECONDS
        }

    private fun recordNudge(
        state: StepState,
        nudge: Nudge,
        time: Double,
    ) {
        state.nudgeCount++
        state.lastNudgeSec = time
        state.slippingPending = false
        if (nudge.kind == NudgeKind.JUST_FINISH) state.justFinishGiven = true
        if (nudge.kind == NudgeKind.LAST_PUSH) state.lastPushGiven = true
        activeNudge = ActiveNudge(nudge, time)
    }

    private fun cueFor(
        step: Step,
        state: StepState,
        zone: Zone,
        time: Double,
    ): Cue {
        if (finished) return Cue.DONE
        if (step.kind != StepKind.WORK) return if (zone == Zone.HIGH) Cue.EASE else Cue.EASY
        if (time - (state.startSec ?: time) < graceFor(step)) return Cue.BUILD
        return when (zone) {
            Zone.LOW -> Cue.PUSH
            Zone.HIGH -> Cue.EASE
            else -> Cue.HOLD
        }
    }

    private fun state(reading: Reading): GuideState {
        val time = lastTime
        val distance = lastDistance
        val step = steps[stepIndex]
        val state = stepStates[stepIndex]
        val remaining = remainingFor(step, state, time, distance)
        val averageZone = if (finished) Zone.NONE else averageZone(step, state)
        val zone = displayedZone(time, step, state, averageZone)
        updateBelowAndSlipping(state, averageZone, zone, time)
        val belowSince = state.belowSinceSec
        if (workout.type == WorkoutType.STEP_TEST &&
            !finished &&
            step.kind == StepKind.WORK &&
            belowSince != null &&
            time - belowSince >= STEP_TEST_LOW_SKIP_SEC
        ) {
            skipToCooldown()?.let { return it }
        }
        val progress = progressFor(step, state, time, distance)
        val secondsToNext = secondsToNext(step, state, remaining, time, distance)
        val countdown = updateCountdown(time, secondsToNext)
        val secondsToGoal = secondsToGoal(time)
        val stepElapsed = time - (state.startSec ?: time)

        val recoverTo = recoverTarget(reading, state, countdown, secondsToNext)
        val active = activeNudge
        if (active != null && time - active.atSec >= NUDGE_SHOW_SEC) activeNudge = null
        val nudge = chooseNudge(state, step, remaining, zone, averageZone, stepElapsed, countdown, time)
        if (nudge != null) recordNudge(state, nudge, time)
        val shownNudge = activeNudge?.takeIf { time - it.atSec < NUDGE_SHOW_SEC }?.nudge

        val interval = if (!finished && step.kind == StepKind.WORK) intervalNumber() else 0
        val next = if (finished) null else steps.getOrNull(stepIndex + 1)
        val stepsProgress =
            steps.indices.map { index ->
                val item = stepStates[index]
                val score =
                    if (steps[index].kind == StepKind.WORK && !item.skipped && item.judged > 0) {
                        item.inChannel.toDouble() / item.judged
                    } else {
                        null
                    }
                StepProgress(item.startSec, item.startM, item.endSec, item.endM, score)
            }
        return GuideState(
            stepIndex = stepIndex,
            step = step,
            next = next,
            interval = interval,
            intervals = intervals,
            steps = stepsProgress,
            remaining = remaining,
            progress = progress,
            secondsToNext = secondsToNext,
            secondsToGoal = secondsToGoal,
            countdown = countdown,
            zone = zone,
            cue = cueFor(step, state, zone, time),
            streak = streak,
            score = if (judgedWork > 0) inChannelWork.toDouble() / judgedWork else null,
            strokes = visibleStrokes(),
            nudge = shownNudge,
            finished = finished,
            secondsSinceFinish = if (finished) max(0.0, time - finishTime) else 0.0,
            timeSec = time,
            distanceM = distance,
            workout = currentWorkout,
            canSkip = workout.type == WorkoutType.STEP_TEST && !finished && step.kind == StepKind.WORK,
            adjustedPercent = adjustmentPercent,
            recoverTo = recoverTo,
        )
    }

    private fun visibleStrokes(): List<GuidedStroke> {
        val strokes =
            buildList {
                addAll(recentStrokes)
                pending?.let { stroke ->
                    add(GuidedStroke(stroke.timeSec, stroke.watts, stroke.spm, stroke.stepIndex, Zone.NONE))
                }
            }
        return strokes.takeLast(RECENT_STROKE_COUNT)
    }

    private fun intervalNumber(): Int = steps.take(stepIndex + 1).count { it.kind == StepKind.WORK }

    private class StepState {
        var startSec: Double? = null
        var startM: Double? = null
        var endSec: Double? = null
        var endM: Double? = null
        var strokes = 0
        var strokeWatts = 0.0
        var strokeSpm = 0.0
        var judged = 0
        var inChannel = 0
        var above = 0
        var skipped = false
        val recent = ArrayDeque<StrokeValues>()
        var hadInChannel = false
        var slippingPending = false
        var lastAverageZone = Zone.NONE
        var belowSinceSec: Double? = null
        var nudgeCount = 0
        var lastNudgeSec: Double? = null
        var justFinishGiven = false
        var lastPushGiven = false
        var heartRateSum = 0L
        var heartRateCount = 0
        var heartRateMax: Int? = null
        var heartReleased = false
        var heartRecoveredSince: Double? = null
    }

    private data class StrokeValues(
        val watts: Double,
        val spm: Double,
    )

    private class PendingStroke(
        val timeSec: Double,
        var watts: Double,
        var spm: Double,
        val stepIndex: Int,
    )

    private data class Position(
        val time: Double,
        val distance: Double,
    )

    private data class ActiveNudge(
        val nudge: Nudge,
        val atSec: Double,
    )

    companion object {
        const val RECENT_STROKE_COUNT = 30
        const val ZONE_STROKE_COUNT = 3
        const val WORK_GRACE_SEC = 8.0
        const val OTHER_GRACE_SEC = 12.0
        const val STOP_SEC = 6.0
        const val WORK_POWER_TOLERANCE = 0.07
        const val OTHER_POWER_TOLERANCE = 0.12
        const val RATE_TOLERANCE = 1.5
        const val SPEED_WINDOW_SEC = 5.0
        const val COUNTDOWN_FROM = 10
        const val NUDGE_SHOW_SEC = 3.0
        const val NUDGE_MIN_STEP_ELAPSED_SEC = 15.0
        const val NUDGE_MAX_PER_STEP = 2
        const val NUDGE_GAP_SEC = 45.0
        const val LAST_PUSH_GAP_SEC = 15.0
        const val LAST_PUSH_METERS = 100.0
        const val LAST_PUSH_SECONDS = 20.0
        const val JUST_FINISH_SEC = 30.0
        const val STEP_TEST_LOW_SKIP_SEC = 15.0
        const val ADJUST_STEP_PERCENT = 3
        const val MAX_ADJUST_PERCENT = 9
        const val HEART_RATE_REST_SHARE = 0.7
        const val HEART_RECOVERED_SEC = 5.0
        const val HEART_REST_HOLD_SEC = 15.0
        const val HEART_REST_MAX_SHARE = 1.5
        private const val FALLBACK_SPEED = 4.0
    }
}
