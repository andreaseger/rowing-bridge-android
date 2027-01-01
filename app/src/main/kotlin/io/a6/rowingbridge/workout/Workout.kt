package io.a6.rowingbridge.workout

enum class StepKind { WARM_UP, WORK, STEADY, EASY, COOLDOWN }

sealed interface StepEnd {
    data class Distance(
        val meters: Double,
    ) : StepEnd

    data class Time(
        val seconds: Double,
    ) : StepEnd

    /** Until the whole workout reaches its goal, but at least [minSeconds] into the step. */
    data class Goal(
        val minSeconds: Double,
    ) : StepEnd
}

data class Target(
    val watts: Double,
    val spm: Int,
)

enum class Measure { POWER, RATE }

data class Step(
    val kind: StepKind,
    val end: StepEnd,
    val target: Target,
    val judgedBy: Measure = Measure.POWER,
)

sealed interface Goal {
    data class Distance(
        val meters: Int,
    ) : Goal

    data class Time(
        val seconds: Int,
    ) : Goal
}

enum class WorkoutType { STEADY, RATE_LADDER, REPEATS_500, PYRAMID, SPRINTS, SURPRISE, COOPER, STEP_TEST }

val WorkoutType.benchmark: Boolean
    get() =
        when (this) {
            WorkoutType.COOPER, WorkoutType.STEP_TEST -> true

            WorkoutType.STEADY,
            WorkoutType.RATE_LADDER,
            WorkoutType.REPEATS_500,
            WorkoutType.PYRAMID,
            WorkoutType.SPRINTS,
            WorkoutType.SURPRISE,
            -> false
        }

data class Workout(
    val type: WorkoutType,
    val goal: Goal,
    val steps: List<Step>,
    val abilities: Abilities,
)

private const val WATTS_PER_PACE_CUBE = 2.8
private const val PACE_METERS = 500.0

/** Seconds per 500 m for [watts]. */
fun wattsToPace(watts: Double): Double =
    if (watts <= 0) {
        Double.POSITIVE_INFINITY
    } else {
        PACE_METERS * Math.cbrt(WATTS_PER_PACE_CUBE / watts)
    }

fun paceToWatts(pace: Double): Double =
    if (pace <= 0) {
        Double.POSITIVE_INFINITY
    } else {
        WATTS_PER_PACE_CUBE / Math.pow(pace / PACE_METERS, 3.0)
    }

/** How far from its target a step tolerates [measure], in the same unit as that measure. */
fun tolerance(
    step: Step,
    measure: Measure = step.judgedBy,
): Double =
    when (measure) {
        Measure.RATE -> {
            WorkoutEngine.RATE_TOLERANCE
        }

        Measure.POWER -> {
            step.target.watts *
                if (step.kind == StepKind.WORK) {
                    WorkoutEngine.WORK_POWER_TOLERANCE
                } else {
                    WorkoutEngine.OTHER_POWER_TOLERANCE
                }
        }
    }
