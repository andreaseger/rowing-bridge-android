package io.a6.rowingbridge.workout

import io.a6.rowingbridge.session.Sample
import io.a6.rowingbridge.session.SavedSession
import io.a6.rowingbridge.session.SessionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TuningTest {
    private fun workStep(
        inChannel: Double? = 1.0,
        above: Double? = 0.0,
        judgedBy: Measure = Measure.POWER,
        durationSec: Double = 100.0,
        complete: Boolean = true,
        avgHeartRate: Int? = null,
        maxHeartRate: Int? = null,
    ) = StepRecord(
        kind = StepKind.WORK,
        target = Target(150.0, 24),
        judgedBy = judgedBy,
        startSec = 0.0,
        endSec = durationSec,
        startM = 0.0,
        endM = 500.0,
        complete = complete,
        inChannel = inChannel,
        above = above,
        avgWatts = 150.0,
        avgSpm = 24.0,
        avgHeartRate = avgHeartRate,
        maxHeartRate = maxHeartRate,
    )

    private fun record(
        type: WorkoutType = WorkoutType.STEADY,
        steps: List<StepRecord> = listOf(workStep()),
        plannedWorkSteps: Int = steps.count { it.kind == StepKind.WORK },
    ) = WorkoutRecord(
        type = type,
        goal = Goal.Distance(5_000),
        abilities = Abilities(150.0, 220.0),
        steps = steps,
        plannedWorkSteps = plannedWorkSteps,
    )

    private fun steady(share: Double) = record(steps = listOf(workStep(inChannel = share, above = 0.0)))

    @Test
    fun `intervals cover everything that is not steady or a rate ladder`() {
        assertFalse(intervals(WorkoutType.STEADY))
        assertFalse(intervals(WorkoutType.RATE_LADDER))
        assertTrue(intervals(WorkoutType.REPEATS_500))
    }

    @Test
    fun `steady efforts adjust the table`() {
        val cases =
            listOf(
                Triple(0.8, 2, 4 to "You held it and it felt easy"),
                Triple(0.8, 5, 2 to "You held it and it felt right"),
                Triple(0.8, 8, 0 to "You held it, but it was very hard"),
                Triple(0.8, null, 0 to "You held it"),
                Triple(0.6, 2, 2 to "You mostly held it and it felt easy"),
                Triple(0.6, 5, 0 to "You mostly held it and it felt right"),
                Triple(0.6, 8, -2 to "It was hard to hold"),
                Triple(0.6, null, 0 to "You mostly held it"),
                Triple(0.4, 2, 0 to "It was hard to hold, but it felt easy"),
                Triple(0.4, 5, -2 to "It was hard to hold"),
                Triple(0.4, 8, -5 to "It was hard to hold, and it felt very hard"),
                Triple(0.4, null, -2 to "It was hard to hold"),
            )
        for ((share, effort, expected) in cases) {
            val tuning = tuning(steady(share), effort)
            assertEquals("share $share effort $effort", expected.first, tuning.percent)
            assertEquals("share $share effort $effort", expected.second, tuning.reason)
        }
    }

    @Test
    fun `interval efforts use their own thresholds`() {
        val cases =
            listOf(
                Triple(5, 4, "You held it and it felt easy"),
                Triple(6, 2, "You held it and it felt right"),
                Triple(8, 2, "You held it and it felt right"),
                Triple(9, 0, "You held it, but it was very hard"),
            )
        for ((effort, percent, reason) in cases) {
            val tuning = tuning(steady(0.8).copy(type = WorkoutType.REPEATS_500), effort)
            assertEquals(percent, tuning.percent)
            assertEquals(reason, tuning.reason)
        }
        for (effort in listOf(1, 5)) {
            val tuning = tuning(steady(0.8).copy(type = WorkoutType.REPEATS_500), effort)
            assertEquals(4, tuning.percent)
        }
        for (effort in listOf(6, 8)) {
            val tuning = tuning(steady(0.8).copy(type = WorkoutType.REPEATS_500), effort)
            assertEquals(2, tuning.percent)
        }
        for (effort in listOf(9, 10)) {
            val tuning = tuning(steady(0.8).copy(type = WorkoutType.REPEATS_500), effort)
            assertEquals(0, tuning.percent)
        }
        for (effort in listOf(1, 3)) {
            val tuning = tuning(steady(0.8), effort)
            assertEquals(4, tuning.percent)
        }
        for (effort in listOf(4, 6)) {
            val tuning = tuning(steady(0.8), effort)
            assertEquals(2, tuning.percent)
        }
        for (effort in listOf(7, 10)) {
            val tuning = tuning(steady(0.8), effort)
            assertEquals(0, tuning.percent)
        }
    }

    @Test
    fun `thresholds switch at half and three quarters`() {
        assertEquals(2, tuning(steady(0.75), 5).percent)
        assertEquals(0, tuning(steady(0.74), 5).percent)
        assertEquals(0, tuning(steady(0.5), 5).percent)
        assertEquals(-2, tuning(steady(0.49), 5).percent)
    }

    @Test
    fun `strokes above the channel count unless judged by rate`() {
        val power = record(steps = listOf(workStep(inChannel = 0.5, above = 0.5)))
        assertEquals(2, tuning(power, 5).percent)
        val rate =
            record(
                steps = listOf(workStep(inChannel = 0.5, above = 0.5, judgedBy = Measure.RATE)),
            )
        assertEquals(0, tuning(rate, 5).percent)
        assertEquals("You mostly held it and it felt right", tuning(rate, 5).reason)
    }

    @Test
    fun `shares are weighted by step duration`() {
        val mostly =
            record(
                steps =
                    listOf(
                        workStep(inChannel = 1.0, above = 0.0, durationSec = 10.0),
                        workStep(inChannel = 0.0, above = 0.0, durationSec = 100.0),
                    ),
            )
        assertEquals(-2, tuning(mostly, 5).percent)
        val stayed =
            record(
                steps =
                    listOf(
                        workStep(inChannel = 1.0, above = 0.0, durationSec = 100.0),
                        workStep(inChannel = 0.0, above = 0.0, durationSec = 10.0),
                    ),
            )
        assertEquals(2, tuning(stayed, 5).percent)
    }

    @Test
    fun `stopping before sixty percent of the work leaves targets alone`() {
        val stopped =
            record(
                steps = listOf(workStep(inChannel = 1.0, complete = true)),
                plannedWorkSteps = 3,
            )
        assertEquals(Tuning(0, "You stopped early, so the targets stay"), tuning(stopped, 3))
        val incomplete =
            record(
                steps = listOf(workStep(inChannel = 1.0, complete = false)),
                plannedWorkSteps = 1,
            )
        assertEquals(Tuning(0, "You stopped early, so the targets stay"), tuning(incomplete, 3))
        val neverStarted = record(steps = emptyList(), plannedWorkSteps = 2)
        assertEquals(Tuning(0, "You stopped early, so the targets stay"), tuning(neverStarted, 3))
        val enough =
            record(
                steps =
                    listOf(
                        workStep(inChannel = 1.0, complete = true),
                        workStep(inChannel = 1.0, complete = true),
                    ),
                plannedWorkSteps = 3,
            )
        assertEquals(4, tuning(enough, 3).percent)
    }

    @Test
    fun `heart rate stands in for the effort only when the work was held`() {
        fun heart(
            type: WorkoutType,
            share: Double,
            max: Int?,
            heartRate: Int? = 165,
        ): Tuning {
            val step =
                if (intervals(type)) {
                    workStep(inChannel = share, above = 0.0, maxHeartRate = heartRate)
                } else {
                    workStep(inChannel = share, above = 0.0, avgHeartRate = heartRate)
                }
            return tuning(record(type = type, steps = listOf(step)), null, max)
        }
        assertEquals(
            Tuning(4, "You held it and your heart rate stayed low"),
            heart(WorkoutType.REPEATS_500, 1.0, 200, 150),
        )
        assertEquals(
            Tuning(2, "You held it and your heart rate was fine"),
            heart(WorkoutType.REPEATS_500, 1.0, 200, 165),
        )
        assertEquals(
            Tuning(0, "You held it"),
            heart(WorkoutType.REPEATS_500, 1.0, 200, 180),
        )
        assertEquals(
            Tuning(2, "You mostly held it and your heart rate stayed low"),
            heart(WorkoutType.REPEATS_500, 0.6, 200, 150),
        )
        assertEquals(
            Tuning(0, "You mostly held it"),
            heart(WorkoutType.REPEATS_500, 0.6, 200, 165),
        )
        assertEquals(
            Tuning(4, "You held it and your heart rate stayed low"),
            heart(WorkoutType.STEADY, 1.0, 200, 130),
        )
        assertEquals(
            Tuning(2, "You held it and your heart rate was fine"),
            heart(WorkoutType.STEADY, 1.0, 200, 150),
        )
        assertEquals(
            Tuning(0, "You held it"),
            heart(WorkoutType.STEADY, 1.0, 200, 160),
        )
        assertEquals(Tuning(0, "You held it"), heart(WorkoutType.STEADY, 1.0, 200, null))
        assertEquals(Tuning(-2, "It was hard to hold"), heart(WorkoutType.STEADY, 0.4, 200, 100))
    }

    @Test
    fun `heart rate share is weighted and skips steps without it`() {
        val steady =
            record(
                steps =
                    listOf(
                        workStep(inChannel = 1.0, durationSec = 10.0, avgHeartRate = 120),
                        workStep(inChannel = 1.0, durationSec = 90.0, avgHeartRate = 160),
                    ),
            )
        assertEquals(2, tuning(steady, null, 200).percent)
        val partial =
            record(
                steps =
                    listOf(
                        workStep(inChannel = 1.0, avgHeartRate = 100),
                        workStep(inChannel = 1.0, avgHeartRate = null),
                    ),
            )
        assertEquals(4, tuning(partial, null, 200).percent)
        val intervals =
            record(
                type = WorkoutType.REPEATS_500,
                steps =
                    listOf(
                        workStep(inChannel = 1.0, complete = true, maxHeartRate = 150),
                        workStep(inChannel = 1.0, complete = false, maxHeartRate = 190),
                        workStep(inChannel = 1.0, complete = true, maxHeartRate = 150),
                    ),
                plannedWorkSteps = 2,
            )
        assertEquals(Tuning(4, "You held it and your heart rate stayed low"), tuning(intervals, null, 200))
    }

    @Test
    fun `the given effort always wins over heart rate`() {
        val steady =
            record(
                steps = listOf(workStep(inChannel = 1.0, avgHeartRate = 100)),
            )
        assertEquals(
            Tuning(0, "You held it, but it was very hard"),
            tuning(steady, 8, 200),
        )
        assertEquals(
            Tuning(2, "You held it and it felt right"),
            tuning(steady, 5, 200),
        )
        assertEquals(
            Tuning(4, "You held it and it felt easy"),
            tuning(steady, 2, 200),
        )
    }

    @Test
    fun `plan and finish agree once the session is saved`() {
        val record =
            record(
                type = WorkoutType.REPEATS_500,
                steps = listOf(workStep(inChannel = 1.0, complete = true, maxHeartRate = 130)),
            )
        val result =
            SessionResult(
                startedAtMs = 10L,
                endedAtMs = 110L,
                timeSec = 100.0,
                distanceM = 500.0,
                strokes = 40,
                kcal = 20.0,
                avgPaceSec = 100.0,
                avgSpm = 24.0,
                avgWatts = 150.0,
                spmDeviation = 0.0,
                splits = emptyList(),
                fastestSplit = null,
                slowestSplit = null,
                maxWatts = null,
                maxSpm = null,
                steady = null,
                samples = (0..4).map { Sample(it.toDouble(), it * 5.0, 100.0, 24.0, 150.0, 158) },
            )
        val saved = listOf(SavedSession(result, workout = record))
        val coach = learnCoach(saved.asSequence())
        val benchmarks = learnBenchmarks(saved.asSequence())
        val known = maxHeartRate(coach, benchmarks)!!.bpm
        val finishMax = listOfNotNull(known, sustainedMaxHeartRate(result.samples)).max()
        val finish = tuning(record, null, finishMax)

        val suggestion = coach.suggest(WorkoutType.REPEATS_500, 150)

        assertEquals(suggestion.tuning, finish)
        assertEquals(Tuning(2, "You held it and your heart rate was fine"), finish)
    }

    @Test
    fun `lines say how much and why`() {
        assertEquals(
            "2% harder than last time. You held it and it felt right.",
            planTuningLine(Tuning(2, "You held it and it felt right")),
        )
        assertEquals(
            "5% easier than last time. It was hard to hold.",
            planTuningLine(Tuning(-5, "It was hard to hold")),
        )
        assertEquals(
            "Same as last time. You stopped early, so the targets stay.",
            planTuningLine(Tuning(0, "You stopped early, so the targets stay")),
        )
        assertEquals(
            "Next time 2% harder. You held it and it felt right.",
            finishTuningLine(Tuning(2, "You held it and it felt right")),
        )
        assertEquals(
            "Next time 5% easier. It was hard to hold.",
            finishTuningLine(Tuning(-5, "It was hard to hold")),
        )
        assertEquals(
            "Next time the same. You held it, but it was very hard.",
            finishTuningLine(Tuning(0, "You held it, but it was very hard")),
        )
    }
}
