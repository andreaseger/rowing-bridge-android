package io.a6.rowingbridge.ui

import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.Measure
import io.a6.rowingbridge.workout.Reading
import io.a6.rowingbridge.workout.Remaining
import io.a6.rowingbridge.workout.Step
import io.a6.rowingbridge.workout.StepEnd
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.StepProgress
import io.a6.rowingbridge.workout.WorkoutEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoatModelTest {
    private val work = testStep(StepKind.WORK, StepEnd.Distance(500.0), watts = 200.0, spm = 24)
    private val warmUp = testStep(StepKind.WARM_UP, StepEnd.Time(300.0), watts = 100.0, spm = 18)
    private val easy = testStep(StepKind.EASY, StepEnd.Time(120.0), watts = 120.0, spm = 20)
    private val steady = testStep(StepKind.STEADY, StepEnd.Time(120.0), watts = 140.0, spm = 22)
    private val coolDown = testStep(StepKind.COOLDOWN, StepEnd.Time(60.0), watts = 80.0, spm = 18)
    private val rateWork =
        testStep(StepKind.WORK, StepEnd.Time(120.0), watts = 150.0, spm = 22, judgedBy = Measure.RATE)
    private val paceSpeed = speedForWatts(200.0)

    private fun workState(
        step: Step = work,
        timeSec: Double,
        distanceM: Double,
        startSec: Double = 0.0,
        startM: Double = 0.0,
    ): GuideState =
        testState(
            testWorkout(step),
            steps = listOf(StepProgress(startSec = startSec, startM = startM)),
            timeSec = timeSec,
            distanceM = distanceM,
        )

    @Test
    fun `gap is positive ahead and negative behind`() {
        val ahead = workState(timeSec = 10.0, distanceM = 10.0 * paceSpeed + 4.0)
        assertEquals(4.0, paceBoatGap(ahead)!!, 1e-9)
        assertEquals("4 m ahead", boatGapText(paceBoatGap(ahead)!!))
        assertTrue(showsPaceBoat(ahead))

        val behind = workState(timeSec = 10.0, distanceM = 10.0 * paceSpeed - 3.0)
        assertEquals(-3.0, paceBoatGap(behind)!!, 1e-9)
        assertEquals("3 m behind", boatGapText(paceBoatGap(behind)!!))
    }

    @Test
    fun `gap is level within a metre`() {
        assertEquals("level", boatGapText(0.0))
        assertEquals("level", boatGapText(0.9))
        assertEquals("level", boatGapText(-0.9))
        assertEquals("1 m ahead", boatGapText(1.0))
        assertEquals("3 m behind", boatGapText(-3.4))
        val level = workState(timeSec = 10.0, distanceM = 10.0 * paceSpeed + 0.5)
        assertEquals("level", boatGapText(paceBoatGap(level)!!))
    }

    @Test
    fun `both boats start level at the start of a work step`() {
        val state =
            workState(timeSec = 50.0, distanceM = 420.0, startSec = 50.0, startM = 420.0)
        assertEquals(0.0, paceBoatGap(state)!!, 1e-9)
        assertEquals("level", boatGapText(paceBoatGap(state)!!))
    }

    @Test
    fun `rate judged work has no pace boat`() {
        val state = workState(step = rateWork, timeSec = 10.0, distanceM = 60.0)
        assertNull(paceBoatGap(state))
        assertFalse(showsPaceBoat(state))
        assertFalse(countdownPaceBoat(state))
    }

    @Test
    fun `non work steps and the finish have no pace boat`() {
        for (kind in listOf(StepKind.WARM_UP, StepKind.EASY, StepKind.STEADY, StepKind.COOLDOWN)) {
            val step = testStep(kind, StepEnd.Time(120.0), watts = 100.0, spm = 20)
            val state = workState(step = step, timeSec = 10.0, distanceM = 60.0)
            assertNull("$kind", paceBoatGap(state))
            assertFalse("$kind", showsPaceBoat(state))
        }
        val finished = workState(timeSec = 10.0, distanceM = 60.0).copy(finished = true)
        assertNull(paceBoatGap(finished))
        assertFalse(showsPaceBoat(finished))
    }

    @Test
    fun `countdown shows the pace boat level before work`() {
        val workout = testWorkout(warmUp, work)
        val state =
            testState(
                workout,
                stepIndex = 0,
                next = work,
                countdown = 5,
                steps = listOf(StepProgress(startSec = 0.0, startM = 0.0), StepProgress()),
                timeSec = 20.0,
                distanceM = 50.0,
            )
        assertNull(paceBoatGap(state))
        assertTrue(countdownPaceBoat(state))
        assertTrue(showsPaceBoat(state))

        val rateCountdown = state.copy(next = rateWork)
        assertFalse(countdownPaceBoat(rateCountdown))
        assertFalse(showsPaceBoat(rateCountdown))
    }

    @Test
    fun `the current step target counts when targets change`() {
        val steps = listOf(StepProgress(startSec = 0.0, startM = 0.0))
        val slower =
            testState(
                testWorkout(work),
                steps = steps,
                timeSec = 10.0,
                distanceM = 50.0,
            )
        val harderStep = work.copy(target = work.target.copy(watts = 250.0))
        val faster =
            slower.copy(
                step = harderStep,
                workout = testWorkout(harderStep),
            )
        assertEquals(50.0 - 10.0 * speedForWatts(200.0), paceBoatGap(slower)!!, 1e-9)
        assertEquals(50.0 - 10.0 * speedForWatts(250.0), paceBoatGap(faster)!!, 1e-9)
    }

    @Test
    fun `boat layout maps metres to units and clamps at the edges`() {
        val level = boatLayout(0.0)
        assertEquals(BOAT_CENTER_X, level.rowerX, 1e-4f)
        assertEquals(BOAT_CENTER_X, level.paceX, 1e-4f)
        assertEquals(0, level.paceClamped)

        val ahead = boatLayout(2.0)
        assertEquals(BOAT_CENTER_X + 9f, ahead.rowerX, 1e-4f)
        assertEquals(BOAT_CENTER_X - 9f, ahead.paceX, 1e-4f)
        assertEquals(0, ahead.paceClamped)

        val farAhead = boatLayout(100.0)
        assertEquals(BOAT_CENTER_X + BOAT_MAX_HALF_OFFSET, farAhead.rowerX, 1e-4f)
        assertEquals(BOAT_CENTER_X - BOAT_MAX_HALF_OFFSET, farAhead.paceX, 1e-4f)
        assertEquals(-1, farAhead.paceClamped)

        val farBehind = boatLayout(-100.0)
        assertEquals(BOAT_CENTER_X - BOAT_MAX_HALF_OFFSET, farBehind.rowerX, 1e-4f)
        assertEquals(BOAT_CENTER_X + BOAT_MAX_HALF_OFFSET, farBehind.paceX, 1e-4f)
        assertEquals(1, farBehind.paceClamped)
    }

    @Test
    fun `extrapolation stops at half a second and never goes backwards`() {
        val state = workState(timeSec = 10.0, distanceM = 40.0)
        val gap = paceBoatGap(state)!!
        val rate = 4.0 - paceSpeed
        assertEquals(gap + rate * 0.5, extrapolatedGap(state, 0.5)!!, 1e-9)
        assertEquals(gap, extrapolatedGap(state, -1.0)!!, 1e-9)
        assertEquals(gap + rate * 0.5, extrapolatedGap(state, 5.0)!!, 1e-9)
        assertEquals(40.0, extrapolatedDistance(state, -1.0), 1e-9)
        assertEquals(42.0, extrapolatedDistance(state, 0.5), 1e-9)
        assertEquals(42.0, extrapolatedDistance(state, 5.0), 1e-9)
        assertNull(extrapolatedGap(workState(step = warmUp, timeSec = 10.0, distanceM = 40.0), 0.5))
    }

    @Test
    fun `finish line shows in the last hundred metres or twenty seconds`() {
        val twoSteps = testWorkout(work, work)
        val state = testState(twoSteps, stepIndex = 0, remaining = Remaining.Meters(100.0))
        assertEquals(100.0, finishLineAheadM(state)!!, 1e-9)
        assertNull(finishLineAheadM(state.copy(remaining = Remaining.Meters(120.0))))
        val timed = testState(twoSteps, stepIndex = 0, remaining = Remaining.Seconds(15.0))
        assertEquals(15.0 * paceSpeed, finishLineAheadM(timed)!!, 1e-9)
        assertNull(finishLineAheadM(timed.copy(remaining = Remaining.Seconds(25.0))))

        val goal = testWorkout(work, work, goal = Goal.Distance(1000))
        val last = testState(goal, stepIndex = 1, distanceM = 920.0, timeSec = 200.0)
        assertEquals(80.0, finishLineAheadM(last)!!, 1e-9)
        assertNull(finishLineAheadM(last.copy(distanceM = 800.0)))
        assertNull(finishLineAheadM(last.copy(finished = true)))
    }

    @Test
    fun `oars swing once per stroke and stand still without a rate`() {
        assertEquals(0f, oarPhase(10.0, 10.0, 30.0), 1e-6f)
        assertEquals(0.5f, oarPhase(11.0, 10.0, 30.0), 1e-6f)
        assertEquals(0f, oarPhase(12.0, 10.0, 30.0), 1e-6f)
        assertEquals(0f, oarPhase(11.0, 10.0, 0.0), 0f)
    }

    @Test
    fun `engine passes the current distance in its state`() {
        val engine = WorkoutEngine(testWorkout(work))
        engine.update(Reading(0.0, 0.0, 0, 0.0, 0.0))
        val state = engine.update(Reading(1.0, 2.5, 0, 0.0, 0.0))
        assertEquals(2.5, state.distanceM, 1e-9)
    }
}
