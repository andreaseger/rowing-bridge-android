package io.a6.rowingbridge.workout

import io.a6.rowingbridge.session.Sample
import io.a6.rowingbridge.session.SavedSession
import io.a6.rowingbridge.session.SessionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchmarksTest {
    private fun session(
        startedAtMs: Long,
        workout: WorkoutRecord?,
    ) = SavedSession(
        result =
            SessionResult(
                startedAtMs = startedAtMs,
                endedAtMs = startedAtMs + 1_000,
                timeSec = 120.0,
                distanceM = 500.0,
                strokes = 50,
                kcal = 10.0,
                avgPaceSec = 120.0,
                avgSpm = 24.0,
                avgWatts = 200.0,
                spmDeviation = 0.0,
                splits = emptyList(),
                fastestSplit = null,
                slowestSplit = null,
                maxWatts = null,
                maxSpm = null,
                steady = null,
                samples = listOf(Sample(0.0, 0.0, 120.0, 24.0, 200.0)),
            ),
        workout = workout,
    )

    private fun stepRecord(
        kind: StepKind,
        complete: Boolean = true,
        watts: Double = 150.0,
        startSec: Double = 0.0,
        endSec: Double = 60.0,
        startM: Double = 0.0,
        endM: Double = 500.0,
    ) = StepRecord(
        kind = kind,
        target = Target(watts, 24),
        judgedBy = Measure.POWER,
        startSec = startSec,
        endSec = endSec,
        startM = startM,
        endM = endM,
        complete = complete,
        inChannel = null,
        above = null,
        avgWatts = watts,
        avgSpm = 24.0,
    )

    private fun record(
        type: WorkoutType,
        steps: List<StepRecord>,
        plannedWorkSteps: Int = steps.count { it.kind == StepKind.WORK },
        plannedWatts: List<Double> = steps.filter { it.kind == StepKind.WORK }.map { it.target.watts },
    ) = WorkoutRecord(
        type = type,
        goal = Goal.Time(1_000),
        abilities = Abilities(150.0, 220.0),
        steps = steps,
        plannedWorkSteps = plannedWorkSteps,
        plannedWatts = plannedWatts,
    )

    @Test
    fun `cooper attempt uses the complete work step distance and pace`() {
        val complete =
            record(
                WorkoutType.COOPER,
                listOf(
                    stepRecord(StepKind.WARM_UP, startSec = 0.0, endSec = 420.0, startM = 0.0, endM = 1_500.0),
                    stepRecord(StepKind.WORK, startSec = 420.0, endSec = 1_140.0, startM = 1_500.0, endM = 4_440.0),
                    stepRecord(
                        StepKind.COOLDOWN,
                        startSec = 1_140.0,
                        endSec = 1_380.0,
                        startM = 4_440.0,
                        endM = 5_000.0,
                    ),
                ),
            )

        val attempt = attemptOf(complete, 100L)

        assertTrue(attempt != null)
        assertEquals(WorkoutType.COOPER, attempt!!.type)
        assertEquals(2_940.0, attempt.value, 1e-9)
        val detail = attempt.detail as AttemptDetail.Cooper
        assertEquals(720.0 / 2_940.0 * 500.0, detail.paceSec, 1e-9)

        val stopped =
            complete
                .copy(steps = complete.steps.map { if (it.kind == StepKind.WORK) it.copy(complete = false) else it })
        assertNull(attemptOf(stopped, 100L))
    }

    @Test
    fun `step test attempt uses the highest complete work step`() {
        val watts = listOf(90.0, 105.0, 120.0, 135.0, 150.0, 170.0, 190.0, 220.0)
        val record =
            record(
                WorkoutType.STEP_TEST,
                listOf(
                    stepRecord(StepKind.WARM_UP, watts = 100.0),
                    stepRecord(StepKind.WORK, watts = 90.0),
                    stepRecord(StepKind.WORK, watts = 105.0),
                    stepRecord(StepKind.WORK, watts = 120.0),
                    // Left with "That's my limit".
                    stepRecord(StepKind.WORK, complete = false, watts = 135.0),
                ),
                plannedWorkSteps = 8,
                plannedWatts = watts,
            )

        val attempt = attemptOf(record, 200L)

        assertTrue(attempt != null)
        assertEquals(WorkoutType.STEP_TEST, attempt!!.type)
        assertEquals(120.0, attempt.value, 1e-9)
        assertEquals(AttemptDetail.StepTest(3, 8), attempt.detail)
    }

    @Test
    fun `step test attempt from a skipped test ignores the empty steps`() {
        val steps =
            listOf(
                stepRecord(StepKind.WARM_UP, watts = 100.0),
                stepRecord(StepKind.WORK, watts = 90.0),
                stepRecord(StepKind.WORK, watts = 105.0),
                stepRecord(StepKind.COOLDOWN, watts = 80.0),
            )
        val record =
            record(
                WorkoutType.STEP_TEST,
                steps,
                plannedWorkSteps = 8,
                plannedWatts = listOf(90.0, 105.0, 120.0, 135.0, 150.0, 170.0, 190.0, 220.0),
            )

        val attempt = attemptOf(record, 300L)!!

        assertEquals(105.0, attempt.value, 1e-9)
        assertEquals(AttemptDetail.StepTest(2, 8), attempt.detail)
        assertNull(
            attemptOf(
                record.copy(steps = listOf(stepRecord(StepKind.WARM_UP), stepRecord(StepKind.WORK, complete = false))),
                300L,
            ),
        )
    }

    @Test
    fun `attempt keeps the highest heart rate that was held, not a single wrong one`() {
        val test = session(200L, record(WorkoutType.STEP_TEST, listOf(stepRecord(StepKind.WORK, watts = 100.0))))
        val rates = List(10) { 150 + it } + 220 + List(5) { 170 }
        val samples =
            rates.mapIndexed { index, rate -> Sample(index.toDouble(), index * 4.0, 125.0, 20.0, 100.0, rate) }
        val measured = test.copy(result = test.result.copy(samples = samples))

        assertEquals(170, attemptOf(measured)!!.maxHeartRate)
        assertEquals(170, learnBenchmarks(sequenceOf(measured)).stepTest.single().maxHeartRate)
        assertNull(attemptOf(test)!!.maxHeartRate)
    }

    @Test
    fun `learn benchmarks keeps newest first and the newest step test targets`() {
        val newestStep =
            record(
                WorkoutType.STEP_TEST,
                listOf(stepRecord(StepKind.WORK, watts = 100.0)),
                plannedWorkSteps = 2,
                plannedWatts = listOf(100.0, 120.0),
            )
        val olderStep =
            record(
                WorkoutType.STEP_TEST,
                listOf(stepRecord(StepKind.WORK, watts = 80.0)),
                plannedWorkSteps = 2,
                plannedWatts = listOf(80.0, 95.0),
            )
        val newestCooper =
            record(
                WorkoutType.COOPER,
                listOf(stepRecord(StepKind.WORK, watts = 200.0, startM = 0.0, endM = 3_000.0)),
            )
        val olderCooper =
            record(
                WorkoutType.COOPER,
                listOf(stepRecord(StepKind.WORK, watts = 180.0, startM = 0.0, endM = 2_900.0)),
            )
        val sessions =
            listOf(
                session(5_000L, newestStep),
                session(4_000L, newestCooper),
                session(3_000L, olderStep),
                session(2_000L, olderCooper),
                session(1_000L, record(WorkoutType.STEADY, listOf(stepRecord(StepKind.WORK)))),
            )

        val learned = learnBenchmarks(sessions.asSequence())

        assertEquals(listOf(4_000L, 2_000L), learned.cooper.map { it.startedAtMs })
        assertEquals(listOf(3_000.0, 2_900.0), learned.cooper.map { it.value })
        assertEquals(listOf(5_000L, 3_000L), learned.stepTest.map { it.startedAtMs })
        assertEquals(listOf(100.0, 120.0), learned.stepWatts)
    }

    @Test
    fun `cooper watts follow the last attempt or the profile fallback`() {
        val abilities = Abilities(100.0, 100.0)
        assertEquals(105.0, cooperWatts(Benchmarks(), abilities), 1e-9)
        assertEquals(135.0, cooperWatts(Benchmarks(), Abilities(100.0, 150.0)), 1e-9)

        val last = Attempt(2L, WorkoutType.COOPER, 3_000.0, AttemptDetail.Cooper(100.0))
        val older = Attempt(1L, WorkoutType.COOPER, 2_900.0, AttemptDetail.Cooper(120.0))
        val expected = paceToWatts(100.0) * 1.02
        assertEquals(expected, cooperWatts(Benchmarks(cooper = listOf(last, older)), Abilities(100.0, 150.0)), 1e-9)
    }

    @Test
    fun `step watts reuse the stored steps and fall back to the planner`() {
        val abilities = Abilities(150.0, 220.0)
        val stored = listOf(120.0, 140.0, 160.0)
        assertEquals(stored, stepWatts(Benchmarks(stepWatts = stored), abilities))
        assertEquals(stepTestWatts(abilities), stepWatts(Benchmarks(), abilities))
    }

    @Test
    fun `new steps need an old test and sessions to learn from`() {
        val abilities = Abilities(100.0, 150.0)
        val old = Benchmarks(stepWatts = listOf(50.0, 70.0))
        val profile = Profile(sessions = 3)
        assertEquals(stepTestWatts(abilities), newStepWatts(old, profile, abilities))
        assertNull(newStepWatts(old, Profile(), abilities))
        assertNull(newStepWatts(Benchmarks(), profile, abilities))
        assertNull(newStepWatts(Benchmarks(stepWatts = stepTestWatts(abilities)), profile, abilities))
    }

    @Test
    fun `completing every step adds steps on top`() {
        val watts = listOf(100.0, 120.0, 140.0)

        fun next(step: Int) =
            stepWatts(
                Benchmarks(
                    stepTest =
                        listOf(
                            Attempt(1L, WorkoutType.STEP_TEST, watts[step - 1], AttemptDetail.StepTest(step, 3)),
                        ),
                    stepWatts = watts,
                ),
                Abilities(100.0, 150.0),
            )

        assertEquals(watts, next(2))
        assertEquals(watts + listOf(160.0, 180.0), next(3))
    }

    @Test
    fun `change and best handle a single attempt and ties`() {
        fun step(
            startedAtMs: Long,
            watts: Double,
        ) = Attempt(startedAtMs, WorkoutType.STEP_TEST, watts, AttemptDetail.StepTest(4, 8))

        val newest = step(3L, 200.0)
        val tied = step(2L, 200.0)
        val older = step(1L, 180.0)
        val single = listOf(newest)

        assertNull(changeFrom(newest, null))
        assertEquals(0.0, changeFrom(newest, tied)!!, 1e-9)
        assertEquals(20.0, changeFrom(newest, older)!!, 1e-9)
        assertEquals(-20.0, changeFrom(older, newest)!!, 1e-9)

        assertNull(bestAttempt(emptyList()))
        assertEquals(newest, bestAttempt(single))
        assertEquals(tied, bestAttempt(listOf(newest, tied, older)))

        val clear = step(4L, 210.0)
        assertEquals(clear, bestAttempt(listOf(clear, newest, tied, older)))
    }

    @Test
    fun `finish comparison ignores the attempt itself by its start time`() {
        val current = Attempt(3L, WorkoutType.COOPER, 3_000.0, AttemptDetail.Cooper(120.0))
        val previous = Attempt(2L, WorkoutType.COOPER, 2_900.0, AttemptDetail.Cooper(125.0))
        val stored = listOf(current, previous)

        assertEquals(previous, previousAttempt(stored, 3L))
        assertNull(previousAttempt(listOf(current), 3L))
        assertEquals(100.0, changeFrom(current, previousAttempt(stored, 3L))!!, 1e-9)
        assertTrue(isNewBest(stored, 3L, 3_000.0))
        assertFalse(isNewBest(listOf(current), 3L, 3_000.0))
        assertFalse(isNewBest(stored, 3L, 2_900.0))
        assertFalse(isNewBest(listOf(previous), 3L, 2_900.0))
    }
}
