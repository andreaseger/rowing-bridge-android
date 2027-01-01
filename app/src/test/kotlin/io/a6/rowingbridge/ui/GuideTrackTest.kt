package io.a6.rowingbridge.ui

import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.Measure
import io.a6.rowingbridge.workout.StepEnd
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.StepProgress
import io.a6.rowingbridge.workout.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTrackTest {
    private val warmUp = testStep(StepKind.WARM_UP, StepEnd.Distance(100.0), watts = 100.0, spm = 20)
    private val work = testStep(StepKind.WORK, StepEnd.Distance(200.0), watts = 150.0, spm = 24)
    private val coolDown = testStep(StepKind.COOLDOWN, StepEnd.Time(60.0), watts = 80.0, spm = 18)
    private val workout = testWorkout(warmUp, work, coolDown, goal = Goal.Distance(400))

    @Test
    fun `axis spans from a third of the lowest to above the highest target`() {
        val axis = trackAxis(workout)
        assertFalse(axis.rate)
        assertEquals(80.0 * 0.35, axis.min, 1e-9)
        assertEquals(150.0 * 1.2, axis.max, 1e-9)

        val rateWork =
            testStep(StepKind.WORK, StepEnd.Time(120.0), watts = 150.0, spm = 24, judgedBy = Measure.RATE)
        val rateWorkout =
            testWorkout(
                testStep(StepKind.WARM_UP, StepEnd.Time(60.0), watts = 100.0, spm = 18),
                rateWork,
                testStep(StepKind.COOLDOWN, StepEnd.Time(60.0), watts = 80.0, spm = 20),
            )
        val rateAxis = trackAxis(rateWorkout)
        assertTrue(rateAxis.rate)
        assertEquals(18 * 0.35, rateAxis.min, 1e-9)
        assertEquals(24 * 1.2, rateAxis.max, 1e-9)
    }

    @Test
    fun `x places now at thirty five percent and past to the left`() {
        assertEquals(TRACK_NOW_X, trackX(50.0, 50.0), 1e-4f)
        assertEquals(TRACK_NOW_X - TRACK_PX_PER_SEC, trackX(49.0, 50.0), 1e-4f)
        assertEquals(TRACK_NOW_X + TRACK_PX_PER_SEC, trackX(51.0, 50.0), 1e-4f)
        assertEquals(0.35f, TRACK_NOW_X / TRACK_WIDTH, 0.001f)
    }

    @Test
    fun `y maps the axis from the bottom margin to the top`() {
        val axis = TrackAxis(0.0, 100.0, rate = false)
        assertEquals(TRACK_HEIGHT - TRACK_BOTTOM_MARGIN, trackY(0.0, axis), 1e-4f)
        assertEquals(TRACK_TOP_MARGIN, trackY(100.0, axis), 1e-4f)
        assertEquals(
            (TRACK_HEIGHT - TRACK_BOTTOM_MARGIN + TRACK_TOP_MARGIN) / 2,
            trackY(50.0, axis),
            1e-4f,
        )
    }

    @Test
    fun `steps use actual past times and estimated future times`() {
        val state =
            testState(
                workout,
                stepIndex = 1,
                interval = 1,
                steps =
                    listOf(
                        StepProgress(startSec = 0.0, endSec = 40.0),
                        StepProgress(startSec = 40.0),
                        StepProgress(),
                    ),
                secondsToNext = 20.0,
                secondsToGoal = 80.0,
                timeSec = 50.0,
            )
        val steps = trackSteps(state, 50.0)
        assertEquals(3, steps.size)
        assertEquals(0.0, steps[0].startSec, 0.0)
        assertEquals(40.0, steps[0].endSec, 0.0)
        assertEquals(40.0, steps[1].startSec, 0.0)
        assertEquals(70.0, steps[1].endSec, 0.0)
        assertEquals(70.0, steps[2].startSec, 0.0)
        assertEquals(130.0, steps[2].endSec, 0.0)
        assertEquals(130.0, trackGoalSec(state, steps), 0.0)
    }

    @Test
    fun `finished steps end at their actual finish time`() {
        val single = testWorkout(work, goal = Goal.Distance(200))
        val state =
            testState(
                single,
                finished = true,
                steps = listOf(StepProgress(startSec = 0.0, endSec = 30.0)),
                secondsToNext = 0.0,
                timeSec = 35.0,
            )
        val steps = trackSteps(state, 35.0)
        assertEquals(0.0, steps[0].startSec, 0.0)
        assertEquals(30.0, steps[0].endSec, 0.0)
        assertEquals(30.0, trackGoalSec(state, steps), 0.0)
    }

    @Test
    fun `bands use the shared tolerances in the axis measure`() {
        val powerAxis = TrackAxis(0.0, 200.0, rate = false)
        val workBand = trackBand(work, powerAxis)
        assertEquals(150.0 - 150.0 * 0.07, workBand.start, 1e-9)
        assertEquals(150.0 + 150.0 * 0.07, workBand.endInclusive, 1e-9)
        val warmBand = trackBand(warmUp, powerAxis)
        assertEquals(100.0 - 100.0 * 0.12, warmBand.start, 1e-9)
        assertEquals(100.0 + 100.0 * 0.12, warmBand.endInclusive, 1e-9)
        val rateAxis = TrackAxis(0.0, 30.0, rate = true)
        val rateWork = testStep(StepKind.WORK, StepEnd.Time(60.0), spm = 22, judgedBy = Measure.RATE)
        val rateBand = trackBand(rateWork, rateAxis)
        assertEquals(22.0 - 1.5, rateBand.start, 1e-9)
        assertEquals(22.0 + 1.5, rateBand.endInclusive, 1e-9)
    }

    @Test
    fun `extrapolation stops after half a second`() {
        val start = 1_000_000_000L
        assertEquals(0.0, extrapolationSec(start, start - 1), 0.0)
        assertEquals(0.25, extrapolationSec(start, start + 250_000_000L), 1e-9)
        assertEquals(0.5, extrapolationSec(start, start + 2_000_000_000L), 1e-9)
    }

    @Test
    fun `skipped steps take no time and show no score`() {
        val skippedWorkout = testWorkout(warmUp, work, work, coolDown, goal = Goal.Distance(500))
        val state =
            testState(
                skippedWorkout,
                stepIndex = 3,
                interval = 0,
                steps =
                    listOf(
                        StepProgress(startSec = 0.0, endSec = 40.0),
                        StepProgress(startSec = 40.0, endSec = 50.0),
                        StepProgress(),
                        StepProgress(startSec = 50.0),
                    ),
                timeSec = 50.0,
                progress = 0.0,
                secondsToNext = 30.0,
                secondsToGoal = 30.0,
            )
        val steps = trackSteps(state, 50.0)
        assertEquals(4, steps.size)
        assertEquals(50.0, steps[2].startSec, 0.0)
        assertEquals(50.0, steps[2].endSec, 0.0)
        assertEquals(80.0, steps[3].endSec, 0.0)
        assertEquals(80.0, trackGoalSec(state, steps), 0.0)

        val layout = stripLayout(state)
        assertEquals(4, layout.bars.size)
        assertEquals(layout.bars[2].startFraction, layout.bars[2].endFraction, 0.0f)
        assertNull(stripBarLabel(state, layout.bars[2]))
    }

    @Test
    fun `a finished plan can contain skipped steps`() {
        val skippedWorkout = testWorkout(warmUp, work, work, coolDown, goal = Goal.Distance(500))
        val state =
            testState(
                skippedWorkout,
                stepIndex = 3,
                steps =
                    listOf(
                        StepProgress(startSec = 0.0, endSec = 40.0),
                        StepProgress(startSec = 40.0, endSec = 50.0),
                        StepProgress(),
                        StepProgress(startSec = 50.0, endSec = 110.0),
                    ),
                finished = true,
                timeSec = 110.0,
                progress = 1.0,
                secondsToNext = 0.0,
                secondsToGoal = 0.0,
            )
        val steps = trackSteps(state, 110.0)
        assertEquals(50.0, steps[2].endSec, 0.0)
        assertEquals(110.0, trackGoalSec(state, steps), 0.0)
        val layout = stripLayout(state)
        assertNull(layout.markerFraction)
        assertNull(stripBarLabel(state, layout.bars[2]))
    }
}
