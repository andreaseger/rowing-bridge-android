package io.a6.rowingbridge.ui

import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.StepEnd
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.StepProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideStripTest {
    private val warmUp = testStep(StepKind.WARM_UP, StepEnd.Distance(100.0), watts = 100.0, spm = 20)
    private val work = testStep(StepKind.WORK, StepEnd.Distance(200.0), watts = 150.0, spm = 24)
    private val coolDown = testStep(StepKind.COOLDOWN, StepEnd.Time(60.0), watts = 80.0, spm = 18)
    private val workout = testWorkout(warmUp, work, coolDown, goal = Goal.Distance(400))

    private fun runningState(
        stepIndex: Int = 1,
        progress: Double = 0.5,
        finished: Boolean = false,
        steps: List<StepProgress> =
            listOf(
                StepProgress(startSec = 0.0, endSec = 40.0),
                StepProgress(startSec = 40.0),
                StepProgress(),
            ),
        score: Double? = 0.916,
    ) = testState(
        workout,
        stepIndex = stepIndex,
        steps = steps,
        progress = progress,
        secondsToNext = 20.0,
        secondsToGoal = 80.0,
        timeSec = 50.0,
        finished = finished,
        score = score,
    )

    @Test
    fun `bars share the estimated duration and stack end to end`() {
        val layout = stripLayout(runningState())
        val bars = layout.bars
        assertEquals(3, bars.size)
        assertEquals(0f, bars[0].startFraction, 1e-5f)
        assertEquals(40f / 130f, bars[0].endFraction, 1e-5f)
        assertEquals(40f / 130f, bars[1].startFraction, 1e-5f)
        assertEquals(70f / 130f, bars[1].endFraction, 1e-5f)
        assertEquals(70f / 130f, bars[2].startFraction, 1e-5f)
        assertEquals(1f, bars[2].endFraction, 1e-5f)
        assertEquals(1f, bars.sumOf { (it.endFraction - it.startFraction).toDouble() }.toFloat(), 1e-5f)
    }

    @Test
    fun `bar height follows target watts and fill follows progress`() {
        val layout = stripLayout(runningState())
        val bars = layout.bars
        assertEquals(STRIP_MAX_BAR_HEIGHT / STRIP_HEIGHT, bars[1].heightFraction, 1e-5f)
        assertEquals(80f / 150f * STRIP_MAX_BAR_HEIGHT / STRIP_HEIGHT, bars[2].heightFraction, 1e-5f)
        assertEquals(1f, bars[0].fill, 1e-5f)
        assertEquals(0.5f, bars[1].fill, 1e-5f)
        assertEquals(0f, bars[2].fill, 1e-5f)
        assertEquals(50f / 130f, layout.markerFraction!!, 1e-4f)
    }

    @Test
    fun `finished plan fills every bar and hides the marker`() {
        val finishedSteps =
            listOf(
                StepProgress(startSec = 0.0, endSec = 40.0),
                StepProgress(startSec = 40.0, endSec = 70.0, score = 0.8),
                StepProgress(startSec = 70.0, endSec = 130.0),
            )
        val state =
            runningState(
                stepIndex = 2,
                finished = true,
                steps = finishedSteps,
                progress = 1.0,
            )
        val layout = stripLayout(state)
        assertTrue(layout.bars.all { it.fill == 1f })
        assertNull(layout.markerFraction)
        assertEquals("Plan complete", stripLeftText(state))
    }

    @Test
    fun `work bars label finished scores and otherwise interval numbers`() {
        val steps =
            listOf(
                StepProgress(startSec = 0.0, endSec = 40.0),
                StepProgress(startSec = 40.0, score = 0.894),
                StepProgress(),
            )
        val state = runningState(stepIndex = 1, steps = steps)
        val bars = stripLayout(state).bars
        assertNull(stripBarLabel(state, bars[0]))
        assertNull(stripBarLabel(state, bars[1]))
        assertEquals("1", stripBarLabel(state.copy(intervals = 2), bars[1]))
        val finishedWork =
            testState(
                testWorkout(warmUp, work, coolDown),
                stepIndex = 2,
                steps = steps,
                finished = false,
            )
        assertEquals("89%", stripBarLabel(finishedWork, bars[1]))
        assertTrue(stripBarFilled(finishedWork, bars[1]))
        assertFalse(stripBarFilled(finishedWork, bars[2]))
    }

    @Test
    fun `strip captions`() {
        assertEquals("about 2 min to go", stripLeftText(runningState()))
        assertEquals("about 60 min to go", stripLeftText(runningState().copy(secondsToGoal = 3599.0)))
        assertEquals("92% in the channel", stripRightText(runningState()))
        assertNull(stripRightText(runningState().copy(score = null)))
    }

    @Test
    fun `text is left out when a bar is too narrow`() {
        assertTrue(fitsBar(100f, 80f, 4f))
        assertTrue(fitsBar(100f, 92f, 4f))
        assertFalse(fitsBar(100f, 93f, 4f))
    }
}
