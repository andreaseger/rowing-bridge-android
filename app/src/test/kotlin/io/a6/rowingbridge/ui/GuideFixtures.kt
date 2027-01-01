package io.a6.rowingbridge.ui

import io.a6.rowingbridge.Zone
import io.a6.rowingbridge.workout.Abilities
import io.a6.rowingbridge.workout.Cue
import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.GuidedStroke
import io.a6.rowingbridge.workout.Measure
import io.a6.rowingbridge.workout.Nudge
import io.a6.rowingbridge.workout.Remaining
import io.a6.rowingbridge.workout.Step
import io.a6.rowingbridge.workout.StepEnd
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.StepProgress
import io.a6.rowingbridge.workout.Target
import io.a6.rowingbridge.workout.Workout
import io.a6.rowingbridge.workout.WorkoutType

internal fun testStep(
    kind: StepKind,
    end: StepEnd,
    watts: Double = 150.0,
    spm: Int = 26,
    judgedBy: Measure = Measure.POWER,
) = Step(kind, end, Target(watts, spm), judgedBy)

internal fun testWorkout(
    vararg steps: Step,
    goal: Goal = Goal.Distance(5000),
    type: WorkoutType = WorkoutType.REPEATS_500,
    abilities: Abilities = Abilities(150.0, 220.0),
) = Workout(type, goal, steps.toList(), abilities)

internal fun testState(
    workout: Workout,
    stepIndex: Int = 0,
    next: Step? = workout.steps.getOrNull(stepIndex + 1),
    interval: Int = 0,
    intervals: Int = workout.steps.count { it.kind == StepKind.WORK },
    steps: List<StepProgress> = List(workout.steps.size) { StepProgress() },
    remaining: Remaining = Remaining.Meters(240.0),
    progress: Double = 0.5,
    secondsToNext: Double = 20.0,
    secondsToGoal: Double = 600.0,
    countdown: Int? = null,
    zone: Zone = Zone.IN,
    cue: Cue = Cue.HOLD,
    streak: Int = 0,
    score: Double? = null,
    strokes: List<GuidedStroke> = emptyList(),
    nudge: Nudge? = null,
    finished: Boolean = false,
    secondsSinceFinish: Double = 0.0,
    timeSec: Double = 10.0,
    distanceM: Double = 0.0,
    canSkip: Boolean = false,
    adjustedPercent: Int = 0,
    recoverTo: Int? = null,
) = GuideState(
    stepIndex = stepIndex,
    step = workout.steps[stepIndex],
    next = next,
    interval = interval,
    intervals = intervals,
    steps = steps,
    remaining = remaining,
    progress = progress,
    secondsToNext = secondsToNext,
    secondsToGoal = secondsToGoal,
    countdown = countdown,
    zone = zone,
    cue = cue,
    streak = streak,
    score = score,
    strokes = strokes,
    nudge = nudge,
    finished = finished,
    secondsSinceFinish = secondsSinceFinish,
    timeSec = timeSec,
    distanceM = distanceM,
    workout = workout,
    canSkip = canSkip,
    adjustedPercent = adjustedPercent,
    recoverTo = recoverTo,
)
