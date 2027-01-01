package io.a6.rowingbridge.workout

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

data class Abilities(
    val steadyWatts: Double,
    val intervalWatts: Double,
)

fun plan(
    type: WorkoutType,
    goal: Goal,
    abilities: Abilities,
    seed: Long = 0,
): Workout {
    validate(type, goal, abilities)
    val steps =
        when (goal) {
            is Goal.Distance -> distanceSteps(draftsFor(type, goal, abilities, seed), goal)
            is Goal.Time -> timeSteps(drafts(type, goal.seconds.toDouble(), abilities, seed))
        }
    return Workout(type, goal, steps, abilities)
}

fun cooperTest(
    watts: Double,
    abilities: Abilities,
): Workout {
    require(watts > 0 && watts.isFinite()) { "watts must be positive" }
    requireAbilities(abilities, interval = true)
    val warm =
        warmUpDrafts(
            WorkoutType.REPEATS_500,
            Planner.COOPER_WARM_UP_SEC,
            abilities.steadyWatts,
            abilities.intervalWatts,
        ).map(::rawStep)
    val work =
        Step(
            StepKind.WORK,
            StepEnd.Time(Planner.COOPER_WORK_SEC),
            Target(watts, 26),
            Measure.POWER,
        )
    val cooldown = cooldownDrafts(Planner.COOPER_COOLDOWN_SEC, abilities.steadyWatts).map(::rawStep)
    val steps = warm + work + cooldown
    val total = steps.sumOf { (it.end as StepEnd.Time).seconds }.roundToInt()
    return Workout(WorkoutType.COOPER, Goal.Time(total), steps, abilities)
}

fun stepTest(
    stepWatts: List<Double>,
    abilities: Abilities,
): Workout {
    require(stepWatts.isNotEmpty()) { "stepWatts must not be empty" }
    require(stepWatts.all { it > 0 && it.isFinite() }) { "stepWatts must be positive" }
    requireAbilities(abilities, interval = false)
    val warm =
        Step(
            StepKind.WARM_UP,
            StepEnd.Time(Planner.STEP_TEST_WARM_UP_SEC),
            easeTarget(abilities.steadyWatts),
            Measure.POWER,
        )
    val work =
        stepWatts.mapIndexed { index, watts ->
            val spm = min(Planner.STEP_TEST_MAX_SPM, Planner.STEP_TEST_MIN_SPM + index * Planner.STEP_TEST_SPM_STEP)
            Step(StepKind.WORK, StepEnd.Time(Planner.STEP_TEST_STEP_SEC), Target(watts, spm), Measure.POWER)
        }
    val cooldown = cooldownDrafts(Planner.STEP_TEST_COOLDOWN_SEC, abilities.steadyWatts).map(::rawStep)
    val steps = listOf(warm) + work + cooldown
    val total = steps.sumOf { (it.end as StepEnd.Time).seconds }.roundToInt()
    return Workout(WorkoutType.STEP_TEST, Goal.Time(total), steps, abilities)
}

fun stepTestWatts(abilities: Abilities): List<Double> {
    requireAbilities(abilities, interval = true)
    val from = 0.6 * abilities.steadyWatts
    val to = 1.35 * abilities.intervalWatts
    var previous = 0.0
    return List(Planner.STEP_TEST_STEPS) { index ->
        val fraction = index.toDouble() / (Planner.STEP_TEST_STEPS - 1)
        val rounded =
            roundTo(from + (to - from) * fraction, Planner.STEP_TEST_WATT_ROUNDING)
                .coerceAtLeast(Planner.STEP_TEST_WATT_ROUNDING)
        val watts = max(rounded, previous + Planner.STEP_TEST_WATT_ROUNDING)
        previous = watts
        watts
    }
}

/** How long a distance takes depends on the plan itself, so this picks the duration whose plan fits best. */
private fun draftsFor(
    type: WorkoutType,
    goal: Goal.Distance,
    abilities: Abilities,
    seed: Long,
): List<Draft> {
    val atSteadyPace = goal.meters / 500.0 * wattsToPace(abilities.steadyWatts)
    return Planner.DURATION_PERCENT
        .map { drafts(type, atSteadyPace * it / 100, abilities, seed) }
        .minBy { drafts -> abs(goal.meters - drafts.sumOf { it.roundedMeters }) }
}

private fun drafts(
    type: WorkoutType,
    totalSec: Double,
    abilities: Abilities,
    seed: Long,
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

            WorkoutType.PYRAMID -> {
                pyramidPlan(mainSec, steady, interval)
            }

            WorkoutType.SPRINTS -> {
                sprintsPlan(mainSec, steady, interval)
            }

            WorkoutType.SURPRISE -> {
                surprisePlan(mainSec, steady, interval, seed)
            }

            WorkoutType.COOPER, WorkoutType.STEP_TEST -> {
                error("Benchmark workouts have no goal plan")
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
    val roundingM: Int? = null,
    val minMeters: Double = Planner.MIN_STEP_DISTANCE_M,
) {
    val roundedMeters
        get() =
            meters
                ?: roundTo(
                    seconds * 500.0 / wattsToPace(target.watts),
                    roundingM ?: Planner.DISTANCE_ROUNDING_M,
                ).coerceAtLeast(minMeters)
}

private data class MainPlan(
    val drafts: List<Draft>,
    val steady: Draft? = null,
    val extraWarmSec: Double = 0.0,
    val extraCooldownSec: Double = 0.0,
)

private fun withLeftover(
    drafts: List<Draft>,
    used: Double,
    mainSec: Double,
    steady: Double,
): MainPlan {
    val leftover = max(0.0, mainSec - used)
    val steadyFiller = if (leftover >= Planner.LEFTOVER_STEADY_SEC) steadyStep(steady, leftover) else null
    val shared = if (steadyFiller == null) leftover else 0.0
    return MainPlan(
        drafts = drafts,
        steady = steadyFiller,
        extraWarmSec = shared / 2,
        extraCooldownSec = shared / 2,
    )
}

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
    val drafts = mutableListOf<Draft>()
    repeat(blocks) { index ->
        if (index > 0) {
            drafts += Draft(StepKind.EASY, easeTarget(steady), seconds = rest.toDouble())
        }
        drafts += ladderBlock(steady)
    }
    val used = (blocks * block + (blocks - 1) * rest).toDouble()
    return withLeftover(drafts, used, mainSec, steady)
}

private fun ladderBlock(steady: Double): List<Draft> =
    Planner.LADDER_PART_SEC.zip(ladderTargets(steady)).map { (part, target) ->
        Draft(
            kind = StepKind.WORK,
            target = target,
            judgedBy = Measure.RATE,
            seconds = part.toDouble(),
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
    val restSec = repeatRestSeconds(steady)
    val fit = floor((mainSec + restSec) / (repeatSec + restSec)).toInt().coerceAtLeast(0)
    val repeats = fit.coerceIn(1, Planner.MAX_REPEATS)
    val drafts = repeatsBlock(repeats, steady, interval)
    val used = repeats * repeatSec + (repeats - 1) * restSec
    return withLeftover(drafts, used, mainSec, steady)
}

private fun repeatsBlock(
    count: Int,
    steady: Double,
    interval: Double,
): List<Draft> {
    val repeatSec = wattsToPace(interval)
    val restSec = repeatRestSeconds(steady)
    val drafts = mutableListOf<Draft>()
    repeat(count) { index ->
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
    return drafts
}

private fun repeatRestSeconds(steady: Double): Double = Planner.REPEAT_REST_METERS / 500.0 * wattsToPace(0.62 * steady)

private fun pyramidPlan(
    mainSec: Double,
    steady: Double,
    interval: Double,
): MainPlan {
    val restSec = Planner.PYRAMID_REST_METERS / 500.0 * wattsToPace(easeTarget(steady).watts)

    fun workSec(meters: Int): Double {
        val target = pyramidTarget(meters, interval)
        return meters / 500.0 * wattsToPace(target.watts)
    }

    fun duration(meters: List<Int>): Double = meters.sumOf(::workSec) + (meters.size - 1) * restSec

    val pieces =
        Planner.PYRAMIDS
            .filter { duration(it) <= mainSec }
            .maxByOrNull(::duration)
            ?: Planner.SMALLEST_PYRAMID
    val drafts = mutableListOf<Draft>()
    pieces.forEachIndexed { index, meters ->
        if (index > 0) {
            drafts +=
                Draft(
                    kind = StepKind.EASY,
                    target = easeTarget(steady),
                    seconds = restSec,
                    meters = Planner.PYRAMID_REST_METERS,
                )
        }
        drafts +=
            Draft(
                kind = StepKind.WORK,
                target = pyramidTarget(meters, interval),
                seconds = workSec(meters),
                meters = meters.toDouble(),
            )
    }
    return withLeftover(drafts, duration(pieces), mainSec, steady)
}

private fun pyramids(
    rungs: Int,
    first: IntRange,
): List<List<Int>> =
    (first step 50).map { meters ->
        val up = List(rungs) { meters * (it + 1) }
        up + up.dropLast(1).asReversed()
    }

private fun pyramidTarget(
    meters: Int,
    interval: Double,
): Target {
    val share =
        when {
            meters <= 250 -> 1.05
            meters <= 500 -> 1.05 - 0.05 * (meters - 250) / 250
            meters <= 750 -> 1.0 - 0.08 * (meters - 500) / 250
            else -> (0.92 - 0.04 * (meters - 750) / 250).coerceAtLeast(0.88)
        }
    val spm =
        when {
            meters <= 375 -> 28
            meters <= 625 -> 26
            else -> 24
        }
    return Target(share * interval, spm)
}

private fun sprintsPlan(
    mainSec: Double,
    steady: Double,
    interval: Double,
): MainPlan {
    val workSec = Planner.SPRINT_WORK_SEC
    val restSec = Planner.SPRINT_REST_SEC
    val betweenSec = Planner.SPRINT_BETWEEN_SET_SEC
    val setSec = Planner.SPRINT_SET_SIZE * workSec + (Planner.SPRINT_SET_SIZE - 1) * restSec
    val fullSets = floor((mainSec + betweenSec) / (setSec + betweenSec)).toInt().coerceAtLeast(0)
    val drafts =
        if (fullSets > 0) {
            val sets = fullSets.coerceAtMost(Planner.SPRINT_MAX_SETS)
            List(sets) { sprintSet(Planner.SPRINT_SET_SIZE, steady, interval) }
                .reduce { all, set -> all + sprintRest(steady, betweenSec) + set }
        } else {
            val pieces =
                floor((mainSec + restSec) / (workSec + restSec))
                    .toInt()
                    .coerceIn(Planner.SPRINT_MIN_SET_SIZE, Planner.SPRINT_SET_SIZE - 1)
            val set = sprintSet(pieces, steady, interval)
            set.scaled(min(1.0, mainSec / set.sumOf { it.seconds }))
        }
    return withLeftover(drafts, drafts.sumOf { it.seconds }, mainSec, steady)
}

private fun sprintSet(
    count: Int,
    steady: Double,
    interval: Double,
): List<Draft> =
    buildList {
        repeat(count) { index ->
            if (index > 0) add(sprintRest(steady, Planner.SPRINT_REST_SEC))
            add(sprintWork(interval, Planner.SPRINT_WORK_SEC))
        }
    }

private fun List<Draft>.scaled(factor: Double): List<Draft> = map { it.copy(seconds = it.seconds * factor) }

private fun sprintWork(
    interval: Double,
    seconds: Double,
): Draft =
    Draft(
        StepKind.WORK,
        Target(1.15 * interval, 30),
        seconds = seconds,
        roundingM = Planner.SPRINT_DISTANCE_ROUNDING_M,
        minMeters = Planner.SPRINT_MIN_DISTANCE_M,
    )

private fun sprintRest(
    steady: Double,
    seconds: Double,
): Draft =
    Draft(
        StepKind.EASY,
        easeTarget(steady),
        seconds = seconds,
        roundingM = Planner.SPRINT_DISTANCE_ROUNDING_M,
        minMeters = Planner.SPRINT_MIN_DISTANCE_M,
    )

private enum class BlockKind { LADDER, REPEATS, SPRINTS, STEADY }

private data class SurpriseBlock(
    val kind: BlockKind,
    val drafts: List<Draft>,
    val seconds: Double,
)

private fun surprisePlan(
    mainSec: Double,
    steady: Double,
    interval: Double,
    seed: Long,
): MainPlan {
    val random = Random(seed)
    val drafts = mutableListOf<Draft>()
    var used = 0.0
    var last: BlockKind? = null
    while (true) {
        val gap = if (drafts.isEmpty()) 0.0 else Planner.SURPRISE_GAP_SEC
        val room = mainSec - used - gap
        val fitting =
            BlockKind.entries.filter { kind ->
                val minimum =
                    if (kind == BlockKind.REPEATS) {
                        surpriseRepeatsDuration(Planner.SURPRISE_REPEAT_MIN, steady, interval)
                    } else {
                        surpriseBlockDuration(kind, steady, interval)
                    }
                kind != last && !(drafts.isEmpty() && kind == BlockKind.STEADY) && minimum <= room
            }
        if (fitting.isEmpty()) break
        val kind = fitting[random.nextInt(fitting.size)]
        val block = surpriseBlock(kind, steady, interval, random, room)
        if (block.drafts.isEmpty()) break
        if (drafts.isNotEmpty()) {
            drafts += Draft(StepKind.EASY, easeTarget(steady), seconds = gap)
            used += gap
        }
        drafts += block.drafts
        used += block.seconds
        last = block.kind
    }
    if (drafts.isEmpty()) {
        val block =
            if (random.nextBoolean()) {
                ladderBlock(steady)
            } else {
                sprintSet(
                    Planner.SURPRISE_SPRINT_COUNT,
                    steady,
                    interval,
                )
            }
        drafts += block.scaled(mainSec / block.sumOf { it.seconds })
        used = mainSec
    }
    return withLeftover(drafts, used, mainSec, steady)
}

private fun surpriseBlockDuration(
    kind: BlockKind,
    steady: Double,
    interval: Double,
): Double =
    when (kind) {
        BlockKind.LADDER -> {
            Planner.LADDER_BLOCK_SEC.toDouble()
        }

        BlockKind.REPEATS -> {
            surpriseRepeatsDuration(Planner.SURPRISE_REPEAT_MIN, steady, interval)
        }

        BlockKind.SPRINTS -> {
            Planner.SURPRISE_SPRINT_COUNT * Planner.SPRINT_WORK_SEC +
                (Planner.SURPRISE_SPRINT_COUNT - 1) * Planner.SPRINT_REST_SEC
        }

        BlockKind.STEADY -> {
            Planner.SURPRISE_STEADY_SEC
        }
    }

private fun surpriseRepeatsDuration(
    count: Int,
    steady: Double,
    interval: Double,
): Double {
    val rest = repeatRestSeconds(steady)
    return count * wattsToPace(interval) + (count - 1) * rest
}

private fun surpriseBlock(
    kind: BlockKind,
    steady: Double,
    interval: Double,
    random: Random,
    room: Double,
): SurpriseBlock {
    val drafts =
        when (kind) {
            BlockKind.LADDER -> {
                ladderBlock(steady)
            }

            BlockKind.REPEATS -> {
                val three = surpriseRepeatsDuration(Planner.SURPRISE_REPEAT_MAX, steady, interval)
                val count =
                    if (three <= room && random.nextBoolean()) {
                        Planner.SURPRISE_REPEAT_MAX
                    } else {
                        Planner.SURPRISE_REPEAT_MIN
                    }
                repeatsBlock(count, steady, interval)
            }

            BlockKind.SPRINTS -> {
                sprintSet(Planner.SURPRISE_SPRINT_COUNT, steady, interval)
            }

            BlockKind.STEADY -> {
                listOf(
                    Draft(
                        StepKind.STEADY,
                        Target(steady, 20),
                        seconds = Planner.SURPRISE_STEADY_SEC,
                    ),
                )
            }
        }
    val seconds = drafts.sumOf { it.seconds }
    return SurpriseBlock(kind, drafts, seconds)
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
        if (hasWarmUpBurst(type)) {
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
    if (hasWarmUpBurst(type) && detour > 0) {
        val total = Planner.WARM_UP_BURST_SEC + Planner.WARM_UP_RECOVER_SEC
        val burst = detour * Planner.WARM_UP_BURST_SEC / total
        val recover = detour * Planner.WARM_UP_RECOVER_SEC / total
        drafts += Draft(StepKind.WARM_UP, Target(Planner.WARM_UP_BURST_SHARE * interval, 26), seconds = burst)
        drafts += Draft(StepKind.WARM_UP, Target(Planner.WARM_UP_RECOVER_SHARE * steady, 20), seconds = recover)
    }
    return drafts
}

private fun hasWarmUpBurst(type: WorkoutType): Boolean =
    when (type) {
        WorkoutType.REPEATS_500, WorkoutType.PYRAMID, WorkoutType.SPRINTS -> true
        else -> false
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

private fun rawStep(draft: Draft): Step = Step(draft.kind, StepEnd.Time(draft.seconds), draft.target, draft.judgedBy)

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

private fun roundTo(
    value: Double,
    step: Double,
): Double = (value / step).roundToInt() * step

private fun requireAbilities(
    abilities: Abilities,
    interval: Boolean,
) {
    require(abilities.steadyWatts > 0 && abilities.steadyWatts.isFinite()) { "steadyWatts must be positive" }
    if (interval) {
        require(abilities.intervalWatts > 0 && abilities.intervalWatts.isFinite()) {
            "intervalWatts must be positive"
        }
    }
}

private fun validate(
    type: WorkoutType,
    goal: Goal,
    abilities: Abilities,
) {
    require(!type.benchmark) { "Benchmark workouts have no goal plan" }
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
    requireAbilities(abilities, interval = type.usesInterval())
}

private fun WorkoutType.usesInterval(): Boolean =
    when (this) {
        WorkoutType.REPEATS_500, WorkoutType.PYRAMID, WorkoutType.SPRINTS, WorkoutType.SURPRISE -> true
        else -> false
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
    const val SPRINT_WORK_SEC = 30.0
    const val SPRINT_REST_SEC = 30.0
    const val SPRINT_SET_SIZE = 8
    const val SPRINT_MAX_SETS = 3
    const val SPRINT_BETWEEN_SET_SEC = 120.0
    const val SPRINT_MIN_SET_SIZE = 4
    const val SPRINT_DISTANCE_ROUNDING_M = 10
    const val SPRINT_MIN_DISTANCE_M = 10.0
    const val PYRAMID_REST_METERS = 200.0
    const val SURPRISE_REPEAT_MIN = 2
    const val SURPRISE_REPEAT_MAX = 3
    const val SURPRISE_SPRINT_COUNT = 6
    const val SURPRISE_STEADY_SEC = 300.0
    const val SURPRISE_GAP_SEC = 120.0
    const val COOPER_WARM_UP_SEC = 420.0
    const val COOPER_WORK_SEC = 720.0
    const val COOPER_COOLDOWN_SEC = 240.0
    const val STEP_TEST_WARM_UP_SEC = 240.0
    const val STEP_TEST_STEP_SEC = 120.0
    const val STEP_TEST_COOLDOWN_SEC = 240.0
    const val STEP_TEST_STEPS = 8
    const val STEP_TEST_MIN_SPM = 18
    const val STEP_TEST_SPM_STEP = 2
    const val STEP_TEST_MAX_SPM = 32
    const val STEP_TEST_WATT_ROUNDING = 5.0

    /** Two to four rungs up and back down, each rung as much longer as the first one is long. */
    val PYRAMIDS: List<List<Int>> =
        pyramids(rungs = 2, first = 100..450) + pyramids(rungs = 3, first = 150..350) +
            pyramids(rungs = 4, first = 200..250)
    val SMALLEST_PYRAMID = listOf(100, 200, 100)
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
