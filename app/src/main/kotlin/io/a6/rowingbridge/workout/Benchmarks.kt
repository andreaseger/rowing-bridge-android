package io.a6.rowingbridge.workout

import io.a6.rowingbridge.session.SavedSession
import kotlin.math.max

/** One test result; [value] is metres for the Cooper test and watts for the step test. */
data class Attempt(
    val startedAtMs: Long,
    val type: WorkoutType,
    val value: Double,
    val detail: AttemptDetail,
    val maxHeartRate: Int? = null,
)

sealed interface AttemptDetail {
    /** Average seconds per 500 m. */
    data class Cooper(
        val paceSec: Double,
    ) : AttemptDetail

    /** The highest complete step and how many steps there were. */
    data class StepTest(
        val step: Int,
        val steps: Int,
    ) : AttemptDetail
}

data class Benchmarks(
    val cooper: List<Attempt> = emptyList(),
    val stepTest: List<Attempt> = emptyList(),
    /** Targets of all planned work steps of the newest step test. */
    val stepWatts: List<Double>? = null,
)

fun Benchmarks.attempts(type: WorkoutType): List<Attempt> =
    when (type) {
        WorkoutType.COOPER -> cooper
        WorkoutType.STEP_TEST -> stepTest
        else -> emptyList()
    }

/** Newest first, like the sessions. */
fun learnBenchmarks(sessions: Sequence<SavedSession>): Benchmarks {
    val cooper = mutableListOf<Attempt>()
    val stepTest = mutableListOf<Attempt>()
    var stepWatts: List<Double>? = null
    for (session in sessions) {
        val workout = session.workout ?: continue
        if (workout.type == WorkoutType.STEP_TEST && stepWatts == null) {
            stepWatts = plannedWattsOf(workout).takeIf { it.isNotEmpty() }
        }
        val attempt = attemptOf(session) ?: continue
        when (workout.type) {
            WorkoutType.COOPER -> {
                cooper += attempt
            }

            WorkoutType.STEP_TEST -> {
                stepTest += attempt
            }

            else -> {}
        }
    }
    return Benchmarks(cooper, stepTest, stepWatts)
}

fun attemptOf(session: SavedSession): Attempt? =
    session.workout
        ?.let { attemptOf(it, session.result.startedAtMs) }
        ?.copy(maxHeartRate = sustainedMaxHeartRate(session.result.samples))

fun attemptOf(
    record: WorkoutRecord,
    startedAtMs: Long,
): Attempt? =
    when (record.type) {
        WorkoutType.COOPER -> cooperAttempt(record, startedAtMs)
        WorkoutType.STEP_TEST -> stepAttempt(record, startedAtMs)
        else -> null
    }

private fun cooperAttempt(
    record: WorkoutRecord,
    startedAtMs: Long,
): Attempt? {
    val step = record.steps.filter { it.kind == StepKind.WORK }.singleOrNull() ?: return null
    if (!step.complete) return null
    val meters = step.endM - step.startM
    val seconds = step.endSec - step.startSec
    if (meters <= 0.0 || seconds <= 0.0) return null
    val pace = seconds / meters * 500.0
    if (!pace.isFinite()) return null
    return Attempt(startedAtMs, WorkoutType.COOPER, meters, AttemptDetail.Cooper(pace))
}

private fun stepAttempt(
    record: WorkoutRecord,
    startedAtMs: Long,
): Attempt? {
    val work = record.steps.filter { it.kind == StepKind.WORK }
    val best = work.withIndex().filter { it.value.complete }.maxByOrNull { it.value.target.watts } ?: return null
    val steps = maxOf(record.plannedWorkSteps, work.size, record.plannedWatts.size)
    return Attempt(
        startedAtMs,
        WorkoutType.STEP_TEST,
        best.value.target.watts,
        AttemptDetail.StepTest(best.index + 1, steps),
    )
}

private fun plannedWattsOf(record: WorkoutRecord): List<Double> =
    record.plannedWatts.ifEmpty { record.steps.filter { it.kind == StepKind.WORK }.map { it.target.watts } }

/** Signed difference to [previous], positive when better. Null without an earlier attempt. */
fun changeFrom(
    current: Attempt,
    previous: Attempt?,
): Double? = previous?.let { current.value - it.value }

/** The attempt just before [startedAtMs], skipping the attempt itself if it is already stored. */
fun previousAttempt(
    attempts: List<Attempt>,
    startedAtMs: Long,
): Attempt? = attempts.firstOrNull { it.startedAtMs < startedAtMs }

/** Whether [value] at [startedAtMs] beats every earlier attempt, of which there must be one. */
fun isNewBest(
    attempts: List<Attempt>,
    startedAtMs: Long,
    value: Double,
): Boolean {
    val earlier = attempts.filter { it.startedAtMs < startedAtMs }
    return earlier.isNotEmpty() && earlier.all { it.value < value }
}

/** The best attempt; ties go to the oldest one. */
fun bestAttempt(attempts: List<Attempt>): Attempt? {
    val index =
        attempts.indices.maxWithOrNull(
            compareBy<Int> { attempts[it].value }.thenBy { it },
        ) ?: return null
    return attempts[index]
}

fun cooperWatts(
    benchmarks: Benchmarks,
    abilities: Abilities,
): Double {
    val last = benchmarks.cooper.firstOrNull()
    val detail = last?.detail as? AttemptDetail.Cooper
    return if (detail != null) {
        paceToWatts(detail.paceSec) * COOPER_NEXT_PERCENT
    } else {
        max(
            COOPER_DEFAULT_INTERVAL_SHARE * abilities.intervalWatts,
            COOPER_DEFAULT_STEADY_SHARE * abilities.steadyWatts,
        )
    }
}

/**
 * The same steps as last time, so the results stay comparable. Who completed all of them gets more on
 * top, as there would be nothing left to improve.
 */
fun stepWatts(
    benchmarks: Benchmarks,
    abilities: Abilities,
): List<Double> {
    val watts = benchmarks.stepWatts ?: return stepTestWatts(abilities)
    val detail = benchmarks.stepTest.firstOrNull()?.detail as? AttemptDetail.StepTest
    if (detail == null || detail.step < watts.size || watts.size < 2) return watts
    val increase = watts.last() - watts[watts.lastIndex - 1]
    return watts + List(STEP_TEST_EXTRA_STEPS) { watts.last() + increase * (it + 1) }
}

/** Fresh steps for who changed since the first test. Null if there is nothing to replace or to learn from. */
fun newStepWatts(
    benchmarks: Benchmarks,
    profile: Profile,
    abilities: Abilities,
): List<Double>? {
    if (benchmarks.stepWatts == null || profile.sessions == 0) return null
    return stepTestWatts(abilities).takeIf { it != stepWatts(benchmarks, abilities) }
}

private const val STEP_TEST_EXTRA_STEPS = 2
private const val COOPER_NEXT_PERCENT = 1.02
private const val COOPER_DEFAULT_INTERVAL_SHARE = 0.9
private const val COOPER_DEFAULT_STEADY_SHARE = 1.05
