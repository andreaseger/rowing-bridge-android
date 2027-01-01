package io.a6.rowingbridge.workout

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class Abilities(
    val steadyWatts: Double,
    val intervalWatts: Double,
)

fun plan(
    type: WorkoutType,
    goal: Goal,
    abilities: Abilities,
): Workout {
    validate(type, goal, abilities)
    val steps =
        when (goal) {
            is Goal.Distance -> distanceSteps(draftsFor(type, goal, abilities), goal)
            is Goal.Time -> timeSteps(drafts(type, goal.seconds.toDouble(), abilities))
        }
    return Workout(type, goal, steps, abilities)
}

/** How long a distance takes depends on the plan itself, so this picks the duration whose plan fits best. */
private fun draftsFor(
    type: WorkoutType,
    goal: Goal.Distance,
    abilities: Abilities,
): List<Draft> {
    val atSteadyPace = goal.meters / 500.0 * wattsToPace(abilities.steadyWatts)
    return Planner.DURATION_PERCENT
        .map { drafts(type, atSteadyPace * it / 100, abilities) }
        .minBy { drafts -> abs(goal.meters - drafts.sumOf { it.roundedMeters }) }
}

private fun drafts(
    type: WorkoutType,
    totalSec: Double,
    abilities: Abilities,
): List<Draft> {
    val steady = abilities.steadyWatts
    val interval = abilities.intervalWatts
    var warmSec = warmUpSeconds(totalSec)
    var coolSec = coolDownSeconds(totalSec)
    capSupport(totalSec, maxSupportShare = Planner.MAX_SUPPORT_SHARE)?.let { (warm, cool) ->
        warmSec = warm
        coolSec = cool
    }

    val mainSec = totalSec - warmSec - coolSec
    val main =
        when (type) {
            WorkoutType.STEADY -> {
                MainPlan(
                    drafts = listOf(workStep(steady, 20, seconds = mainSec)),
                )
            }

            WorkoutType.RATE_LADDER -> {
                ladderPlan(mainSec, steady)
            }

            WorkoutType.REPEATS_500 -> {
                repeatsPlan(mainSec, steady, interval)
            }
        }

    return buildList {
        addAll(warmUpDrafts(type, warmSec + main.extraWarmSec, steady, interval))
        main.steady?.let(::add)
        addAll(main.drafts)
        addAll(cooldownDrafts(coolSec + main.extraCooldownSec, steady))
    }
}

private data class Draft(
    val kind: StepKind,
    val target: Target,
    val judgedBy: Measure = Measure.POWER,
    val seconds: Double,
    val meters: Double? = null,
    val goalEnd: Boolean = false,
) {
    val roundedMeters
        get() =
            meters
                ?: roundTo(seconds * 500.0 / wattsToPace(target.watts), Planner.DISTANCE_ROUNDING_M)
                    .coerceAtLeast(Planner.MIN_STEP_DISTANCE_M)
}

private data class MainPlan(
    val drafts: List<Draft>,
    val steady: Draft? = null,
    val extraWarmSec: Double = 0.0,
    val extraCooldownSec: Double = 0.0,
)

private fun ladderPlan(
    mainSec: Double,
    steady: Double,
): MainPlan {
    val block = Planner.LADDER_BLOCK_SEC
    val rest = Planner.LADDER_REST_SEC
    val blocks = floor((mainSec + rest) / (block + rest)).toInt().coerceAtLeast(0)
    if (blocks == 0) {
        val total = Planner.LADDER_PART_SEC.sum()
        val drafts =
            Planner.LADDER_PART_SEC.zip(ladderTargets(steady)).map { (part, target) ->
                Draft(
                    kind = StepKind.WORK,
                    target = target,
                    judgedBy = Measure.RATE,
                    seconds = mainSec * part / total,
                )
            }
        return MainPlan(drafts)
    }
    val used = blocks * block + (blocks - 1) * rest
    val leftover = max(0.0, mainSec - used)
    val drafts = mutableListOf<Draft>()
    repeat(blocks) { index ->
        if (index > 0) {
            drafts += Draft(StepKind.EASY, easeTarget(steady), seconds = rest.toDouble())
        }
        Planner.LADDER_PART_SEC.zip(ladderTargets(steady)).forEach { (part, target) ->
            drafts +=
                Draft(
                    kind = StepKind.WORK,
                    target = target,
                    judgedBy = Measure.RATE,
                    seconds = part.toDouble(),
                )
        }
    }
    val steadyFiller = if (leftover >= Planner.LEFTOVER_STEADY_SEC) steadyStep(steady, leftover) else null
    val shared = if (steadyFiller == null) leftover else 0.0
    return MainPlan(
        drafts = drafts,
        steady = steadyFiller,
        extraWarmSec = shared / 2,
        extraCooldownSec = shared / 2,
    )
}

private fun ladderTargets(steady: Double) =
    listOf(
        Target(0.9 * steady, 20),
        Target(steady, 22),
        Target(1.1 * steady, 24),
    )

private fun repeatsPlan(
    mainSec: Double,
    steady: Double,
    interval: Double,
): MainPlan {
    val repeatSec = wattsToPace(interval)
    val restSec = Planner.REPEAT_REST_METERS / 500.0 * wattsToPace(0.62 * steady)
    val fit = floor((mainSec + restSec) / (repeatSec + restSec)).toInt().coerceAtLeast(0)
    val repeats = fit.coerceIn(1, Planner.MAX_REPEATS)
    val used = repeats * repeatSec + (repeats - 1) * restSec
    val leftover = max(0.0, mainSec - used)
    val drafts = mutableListOf<Draft>()
    repeat(repeats) { index ->
        if (index > 0) {
            drafts +=
                Draft(
                    kind = StepKind.EASY,
                    target = easeTarget(steady),
                    seconds = restSec,
                )
        }
        drafts +=
            Draft(
                kind = StepKind.WORK,
                target = Target(interval, 26),
                seconds = repeatSec,
                meters = Planner.REPEAT_METERS,
            )
    }
    val steadyFiller = if (leftover >= Planner.LEFTOVER_STEADY_SEC) steadyStep(steady, leftover) else null
    val shared = if (steadyFiller == null) leftover else 0.0
    return MainPlan(
        drafts = drafts,
        steady = steadyFiller,
        extraWarmSec = shared / 2,
        extraCooldownSec = shared / 2,
    )
}

private fun workStep(
    watts: Double,
    spm: Int,
    seconds: Double,
) = Draft(StepKind.WORK, Target(watts, spm), seconds = seconds)

private fun steadyStep(
    steady: Double,
    seconds: Double,
) = Draft(StepKind.STEADY, Target(0.9 * steady, 20), seconds = seconds)

private fun easeTarget(steady: Double) = Target(0.62 * steady, 18)

private fun warmUpDrafts(
    type: WorkoutType,
    warmSec: Double,
    steady: Double,
    interval: Double,
): List<Draft> {
    val detour =
        if (type == WorkoutType.REPEATS_500) {
            min(
                Planner.WARM_UP_BURST_SEC + Planner.WARM_UP_RECOVER_SEC,
                warmSec * Planner.WARM_UP_DETOUR_SHARE,
            )
        } else {
            0.0
        }
    val thirds = (warmSec - detour) / Planner.WARM_UP_PARTS.size
    val drafts = mutableListOf<Draft>()
    Planner.WARM_UP_PARTS.forEach { (wattsShare, spm) ->
        drafts +=
            Draft(
                StepKind.WARM_UP,
                Target(wattsShare * steady, spm),
                seconds = thirds,
            )
    }
    if (type == WorkoutType.REPEATS_500 && detour > 0) {
        val total = Planner.WARM_UP_BURST_SEC + Planner.WARM_UP_RECOVER_SEC
        val burst = detour * Planner.WARM_UP_BURST_SEC / total
        val recover = detour * Planner.WARM_UP_RECOVER_SEC / total
        drafts += Draft(StepKind.WARM_UP, Target(Planner.WARM_UP_BURST_SHARE * interval, 26), seconds = burst)
        drafts += Draft(StepKind.WARM_UP, Target(Planner.WARM_UP_RECOVER_SHARE * steady, 20), seconds = recover)
    }
    return drafts
}

private fun cooldownDrafts(
    coolSec: Double,
    steady: Double,
): List<Draft> {
    val half = coolSec / 2
    return listOf(
        Draft(StepKind.COOLDOWN, Target(0.75 * steady, 20), seconds = half),
        Draft(StepKind.COOLDOWN, Target(0.62 * steady, 18), seconds = half, goalEnd = true),
    )
}

/** The last cooldown takes up what rounding leaves over. */
private fun distanceSteps(
    drafts: List<Draft>,
    goal: Goal.Distance,
): List<Step> {
    val remainder = goal.meters - drafts.sumOf { it.roundedMeters }
    return drafts.map { draft ->
        val meters = draft.roundedMeters + if (draft.goalEnd) remainder else 0.0
        Step(draft.kind, StepEnd.Distance(meters), draft.target, draft.judgedBy)
    }
}

private fun timeSteps(drafts: List<Draft>): List<Step> =
    drafts.map { draft ->
        val end =
            when {
                draft.meters != null -> {
                    StepEnd.Distance(draft.meters)
                }

                draft.goalEnd -> {
                    StepEnd.Goal(Planner.MIN_COOLDOWN_SEC)
                }

                else -> {
                    StepEnd.Time(
                        max(
                            Planner.TIME_ROUNDING_SEC,
                            (draft.seconds / Planner.TIME_ROUNDING_SEC).roundToInt() * Planner.TIME_ROUNDING_SEC,
                        ),
                    )
                }
            }
        Step(draft.kind, end, draft.target, draft.judgedBy)
    }

private fun warmUpSeconds(totalSec: Double): Double = interpolate(Planner.WARM_UP_TABLE, totalSec / 60.0) * 60.0

private fun coolDownSeconds(totalSec: Double): Double = interpolate(Planner.COOLDOWN_TABLE, totalSec / 60.0) * 60.0

private fun interpolate(
    table: List<Pair<Double, Double>>,
    minutes: Double,
): Double {
    if (minutes <= table.first().first) return table.first().second
    if (minutes >= table.last().first) return table.last().second
    for (index in 1 until table.size) {
        val (toMinute, toValue) = table[index]
        if (minutes <= toMinute) {
            val (fromMinute, fromValue) = table[index - 1]
            val fraction = (minutes - fromMinute) / (toMinute - fromMinute)
            return fromValue + fraction * (toValue - fromValue)
        }
    }
    return table.last().second
}

private fun capSupport(
    totalSec: Double,
    maxSupportShare: Double,
): Pair<Double, Double>? {
    val warm = warmUpSeconds(totalSec)
    val cool = coolDownSeconds(totalSec)
    val maxSupport = totalSec * maxSupportShare
    if (warm + cool <= maxSupport) return null
    val scale = maxSupport / (warm + cool)
    return warm * scale to cool * scale
}

private fun roundTo(
    value: Double,
    step: Int,
): Double = (value / step).roundToInt() * step.toDouble()

private fun validate(
    type: WorkoutType,
    goal: Goal,
    abilities: Abilities,
) {
    when (goal) {
        is Goal.Distance -> {
            require(goal.meters in Planner.MIN_DISTANCE_M..Planner.MAX_DISTANCE_M) {
                "Distance goal must be ${Planner.MIN_DISTANCE_M}..${Planner.MAX_DISTANCE_M} m"
            }
        }

        is Goal.Time -> {
            require(goal.seconds in Planner.MIN_TIME_SEC..Planner.MAX_TIME_SEC) {
                "Time goal must be ${Planner.MIN_TIME_SEC / 60}..${Planner.MAX_TIME_SEC / 60} min"
            }
        }
    }
    require(abilities.steadyWatts > 0 && abilities.steadyWatts.isFinite()) { "steadyWatts must be positive" }
    if (type == WorkoutType.REPEATS_500) {
        require(abilities.intervalWatts > 0 && abilities.intervalWatts.isFinite()) { "intervalWatts must be positive" }
    }
}

object Planner {
    const val MIN_DISTANCE_M = 2_000
    const val MAX_DISTANCE_M = 30_000
    const val MIN_TIME_SEC = 10 * 60
    const val MAX_TIME_SEC = 120 * 60
    const val DISTANCE_ROUNDING_M = 50
    const val MIN_STEP_DISTANCE_M = 50.0
    const val MIN_COOLDOWN_SEC = 60.0
    const val TIME_ROUNDING_SEC = 15.0
    const val LEFTOVER_STEADY_SEC = 180.0
    const val MAX_REPEATS = 8
    const val REPEAT_METERS = 500.0
    const val REPEAT_REST_METERS = 300.0
    const val LADDER_BLOCK_SEC = 300
    const val LADDER_REST_SEC = 120
    const val MAX_SUPPORT_SHARE = 0.75
    const val WARM_UP_BURST_SEC = 20.0
    const val WARM_UP_RECOVER_SEC = 30.0
    const val WARM_UP_DETOUR_SHARE = 0.4
    const val WARM_UP_BURST_SHARE = 0.93
    const val WARM_UP_RECOVER_SHARE = 0.8
    val DURATION_PERCENT = 90..125
    val LADDER_PART_SEC = listOf(120, 120, 60)
    val WARM_UP_PARTS = listOf(0.70 to 18, 0.88 to 20, 1.0 to 22)
    val WARM_UP_TABLE: List<Pair<Double, Double>> =
        listOf(
            10.0 to 2.5,
            15.0 to 4.0,
            20.0 to 5.0,
            30.0 to 7.0,
            45.0 to 8.0,
            60.0 to 10.0,
        )
    val COOLDOWN_TABLE: List<Pair<Double, Double>> =
        listOf(
            10.0 to 2.0,
            15.0 to 3.0,
            20.0 to 3.0,
            30.0 to 4.0,
            45.0 to 5.0,
        )
}
