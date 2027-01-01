package io.a6.rowingbridge.workout

data class WorkoutRecord(
    val type: WorkoutType,
    val goal: Goal,
    /** What the targets were based on, including everything that made them easier or harder. */
    val abilities: Abilities,
    val steps: List<StepRecord>,
    val plannedWorkSteps: Int = steps.count { it.kind == StepKind.WORK },
    /** Targets of all planned work steps, including ones never started. */
    val plannedWatts: List<Double> = steps.filter { it.kind == StepKind.WORK }.map { it.target.watts },
)

data class StepRecord(
    val kind: StepKind,
    val target: Target,
    val judgedBy: Measure,
    val startSec: Double,
    val endSec: Double,
    val startM: Double,
    val endM: Double,
    /** Ran to its planned end. */
    val complete: Boolean,
    /** Shares of the judged strokes, null without any. */
    val inChannel: Double?,
    val above: Double?,
    val avgWatts: Double,
    val avgSpm: Double,
    val avgHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
)
