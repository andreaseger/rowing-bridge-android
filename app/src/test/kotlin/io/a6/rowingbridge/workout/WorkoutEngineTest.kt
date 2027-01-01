package io.a6.rowingbridge.workout

import io.a6.rowingbridge.FROM_ZERO
import io.a6.rowingbridge.Zone
import io.a6.rowingbridge.recording
import io.a6.rowingbridge.rower.SmartRowParser
import io.a6.rowingbridge.session.SessionTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutEngineTest {
    private fun step(
        kind: StepKind,
        end: StepEnd,
        watts: Double = 200.0,
        spm: Int = 24,
        judgedBy: Measure = Measure.POWER,
    ) = Step(kind, end, Target(watts, spm), judgedBy)

    private fun workout(
        goal: Goal,
        vararg steps: Step,
    ) = Workout(WorkoutType.STEADY, goal, steps.toList(), Abilities(150.0, 220.0))

    private class Driver(
        workout: Workout,
        adjust: Boolean = false,
        maxHeartRate: MaxHeartRate? = null,
    ) {
        val engine = WorkoutEngine(workout, adjust, maxHeartRate)
        var strokes = 0
            private set

        fun begin(
            timeSec: Double = 0.0,
            distanceM: Double = 0.0,
            heartRate: Int? = null,
        ): GuideState = engine.update(Reading(timeSec, distanceM, 0, 0.0, 0.0, heartRate))

        fun stroke(
            timeSec: Double,
            watts: Double,
            spm: Double,
            distanceM: Double = 0.0,
            heartRate: Int? = null,
        ): GuideState {
            strokes++
            return engine.update(Reading(timeSec, distanceM, strokes, watts, spm, heartRate))
        }

        fun tick(
            timeSec: Double,
            distanceM: Double = 0.0,
            heartRate: Int? = null,
        ): GuideState = engine.update(Reading(timeSec, distanceM, strokes, 0.0, 0.0, heartRate))
    }

    @Test
    fun `one reading can cross several steps with exact boundaries`() {
        val engine =
            WorkoutEngine(
                workout(
                    Goal.Distance(300),
                    step(StepKind.WORK, StepEnd.Distance(100.0)),
                    step(StepKind.EASY, StepEnd.Distance(100.0)),
                    step(StepKind.WORK, StepEnd.Distance(100.0)),
                ),
            )
        engine.update(Reading(0.0, 0.0, 0, 0.0, 0.0))
        val state = engine.update(Reading(10.0, 350.0, 0, 0.0, 0.0))
        assertTrue(state.finished)
        assertEquals(2, state.stepIndex)
        assertEquals(10.0 * 100.0 / 350.0, state.steps[0].endSec!!, 1e-9)
        assertEquals(100.0, state.steps[0].endM!!, 1e-9)
        assertEquals(state.steps[0].endSec!!, state.steps[1].startSec!!, 1e-9)
        assertEquals(state.steps[0].endM!!, state.steps[1].startM!!, 1e-9)
        assertEquals(10.0 * 200.0 / 350.0, state.steps[1].endSec!!, 1e-9)
        assertEquals(10.0 * 300.0 / 350.0, state.steps[2].endSec!!, 1e-9)
        assertEquals(state.steps[2].endSec!!, state.steps[2].startSec!! + (10.0 * 100.0 / 350.0), 1e-9)
        assertEquals(state.steps[2].endSec!!, 10.0 - state.secondsSinceFinish, 1e-9)
        assertEquals(Cue.DONE, state.cue)
        assertEquals(Zone.NONE, state.zone)
        assertEquals(1.0, state.progress, 1e-9)

        val later = engine.update(Reading(11.0, 355.0, 0, 0.0, 0.0))
        assertTrue(later.finished)
        assertEquals(2, later.stepIndex)
        assertEquals(11.0 - state.steps[2].endSec!!, later.secondsSinceFinish, 1e-9)
    }

    @Test
    fun `goal step stays open for minSeconds and keeps accepting readings`() {
        val engine =
            WorkoutEngine(
                workout(
                    Goal.Distance(150),
                    step(StepKind.WORK, StepEnd.Distance(100.0)),
                    step(StepKind.COOLDOWN, StepEnd.Goal(60.0)),
                ),
            )
        engine.update(Reading(0.0, 0.0, 0, 0.0, 0.0))
        var state = engine.update(Reading(10.0, 100.0, 0, 0.0, 0.0))
        assertEquals(1, state.stepIndex)
        state = engine.update(Reading(12.0, 120.0, 0, 0.0, 0.0))
        assertEquals(Remaining.Meters(30.0), state.remaining)
        state = engine.update(Reading(15.0, 150.0, 0, 0.0, 0.0))
        assertEquals(Remaining.Seconds(55.0), state.remaining)
        assertFalse(state.finished)
        state = engine.update(Reading(69.9, 150.0, 0, 0.0, 0.0))
        assertFalse(state.finished)
        assertEquals(1, state.stepIndex)
        state = engine.update(Reading(70.0, 150.0, 0, 0.0, 0.0))
        assertTrue(state.finished)
        assertEquals(1, state.stepIndex)
        assertEquals(Remaining.Meters(0.0), state.remaining)
        assertEquals(0.0, state.secondsToNext, 1e-9)
        state = engine.update(Reading(75.0, 150.0, 0, 0.0, 0.0))
        assertTrue(state.finished)
        assertEquals(5.0, state.secondsSinceFinish, 1e-9)
    }

    @Test
    fun `late watts and rate are used when the next stroke begins`() {
        val engine =
            WorkoutEngine(
                workout(
                    Goal.Time(120),
                    step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0, spm = 24),
                ),
            )
        engine.update(Reading(0.0, 0.0, 0, 200.0, 24.0))
        engine.update(Reading(10.0, 0.0, 1, 0.0, 0.0))
        var state = engine.update(Reading(10.2, 0.0, 1, 210.0, 24.0))
        assertEquals(1, state.strokes.size)
        assertEquals(210.0, state.strokes.single().watts, 1e-9)
        assertEquals(Zone.NONE, state.strokes.single().zone)
        state = engine.update(Reading(10.4, 0.0, 1, 210.0, 24.0))
        state = engine.update(Reading(13.0, 0.0, 2, 200.0, 24.0))
        assertEquals(2, state.strokes.size)
        val judged = state.strokes.first()
        assertEquals(210.0, judged.watts, 1e-9)
        assertEquals(24.0, judged.spm, 1e-9)
        assertEquals(Zone.IN, judged.zone)
        assertEquals(Zone.NONE, state.strokes.last().zone)
        assertEquals(Zone.IN, state.zone)
        assertEquals(1.0, state.score!!, 1e-9)
        assertEquals(1, state.streak)
    }

    @Test
    fun `grace suppresses the zone and cue but still records strokes`() {
        val engine =
            WorkoutEngine(
                workout(
                    Goal.Time(120),
                    step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0, spm = 24),
                ),
            )
        engine.update(Reading(0.0, 0.0, 0, 0.0, 0.0))
        engine.update(Reading(2.0, 0.0, 1, 200.0, 24.0))
        var state = engine.update(Reading(5.0, 0.0, 2, 200.0, 24.0))
        assertEquals(Cue.BUILD, state.cue)
        assertEquals(Zone.NONE, state.zone)
        assertNull(state.score)
        assertEquals(2, state.strokes.size)
        assertTrue(state.strokes.all { it.zone == Zone.NONE })
        state = engine.update(Reading(7.9, 0.0, 2, 0.0, 0.0))
        assertEquals(Cue.BUILD, state.cue)
        assertEquals(Zone.NONE, state.zone)
        state = engine.update(Reading(8.6, 0.0, 2, 0.0, 0.0))
        assertEquals(Cue.HOLD, state.cue)
        assertEquals(Zone.NONE, state.zone)
    }

    @Test
    fun `building up in the grace period does not look like rowing too easy afterwards`() {
        val engine =
            WorkoutEngine(
                workout(
                    Goal.Time(120),
                    step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0, spm = 30),
                ),
            )
        val rower = SimulatedRower()
        val cues = mutableSetOf<Cue>()
        rower.row(5.0, watts = 110.0, spm = 30.0) { cues += engine.update(it).cue }
        rower.row(20.0, watts = 200.0, spm = 30.0) { cues += engine.update(it).cue }
        assertEquals(setOf(Cue.BUILD, Cue.HOLD), cues)
    }

    @Test
    fun `power zones use the work tolerance and the last three strokes`() {
        val driver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(StepKind.WORK, StepEnd.Time(300.0), watts = 200.0, spm = 24),
                ),
            )
        driver.begin()
        driver.stroke(10.0, 186.0, 24.0)
        driver.stroke(11.0, 214.0, 24.0)
        driver.stroke(12.0, 200.0, 24.0)
        var state = driver.stroke(13.0, 200.0, 24.0)
        assertEquals(Zone.IN, state.zone)
        assertEquals(Cue.HOLD, state.cue)

        driver.stroke(14.0, 230.0, 24.0)
        driver.stroke(15.0, 230.0, 24.0)
        state = driver.stroke(16.0, 230.0, 24.0)
        assertEquals(Zone.HIGH, state.zone)
        assertEquals(Cue.EASE, state.cue)

        driver.stroke(17.0, 150.0, 24.0)
        driver.stroke(18.0, 150.0, 24.0)
        state = driver.stroke(19.0, 150.0, 24.0)
        assertEquals(Zone.LOW, state.zone)
        assertEquals(Cue.PUSH, state.cue)
    }

    @Test
    fun `rate judged steps compare rate and ignore power`() {
        val driver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(
                        StepKind.WORK,
                        StepEnd.Time(300.0),
                        watts = 200.0,
                        spm = 24,
                        judgedBy = Measure.RATE,
                    ),
                ),
            )
        driver.begin()
        driver.stroke(10.0, 10.0, 22.5)
        driver.stroke(11.0, 500.0, 22.5)
        var state = driver.stroke(12.0, 200.0, 22.5)
        assertEquals(Zone.IN, state.zone)

        driver.stroke(13.0, 500.0, 22.4)
        driver.stroke(14.0, 500.0, 22.4)
        state = driver.stroke(15.0, 500.0, 22.4)
        assertEquals(Zone.LOW, state.zone)

        driver.stroke(16.0, 10.0, 25.6)
        driver.stroke(17.0, 10.0, 25.6)
        driver.stroke(18.0, 10.0, 25.6)
        state = driver.stroke(19.0, 10.0, 25.6)
        assertEquals(Zone.HIGH, state.zone)
    }

    @Test
    fun `non work steps treat low power as in and high as ease`() {
        for (kind in listOf(StepKind.WARM_UP, StepKind.STEADY, StepKind.EASY, StepKind.COOLDOWN)) {
            val driver =
                Driver(
                    workout(
                        Goal.Time(500),
                        step(kind, StepEnd.Time(300.0), watts = 200.0, spm = 24),
                    ),
                )
            driver.begin()
            driver.stroke(15.0, 100.0, 24.0)
            driver.stroke(16.0, 100.0, 24.0)
            var state = driver.stroke(17.0, 100.0, 24.0)
            assertEquals("$kind", Zone.IN, state.zone)
            assertEquals(Cue.EASY, state.cue)
            assertNull("$kind should not be scored", state.score)

            driver.stroke(18.0, 240.0, 24.0)
            driver.stroke(19.0, 240.0, 24.0)
            driver.stroke(20.0, 240.0, 24.0)
            state = driver.stroke(21.0, 240.0, 24.0)
            assertEquals("$kind", Zone.HIGH, state.zone)
            assertEquals(Cue.EASE, state.cue)
        }
    }

    @Test
    fun `stopping mid work makes the zone low after six seconds`() {
        val driver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(StepKind.WORK, StepEnd.Time(300.0), watts = 200.0, spm = 24),
                ),
            )
        driver.begin()
        driver.stroke(10.0, 200.0, 24.0)
        driver.stroke(13.0, 200.0, 24.0)
        driver.stroke(16.0, 200.0, 24.0)
        driver.stroke(19.0, 200.0, 24.0)
        var state = driver.tick(24.5)
        assertEquals(Zone.IN, state.zone)
        state = driver.tick(25.5)
        assertEquals(Zone.LOW, state.zone)
        assertEquals(Cue.PUSH, state.cue)
    }

    @Test
    fun `score and streak count judged work strokes and carry over`() {
        val driver =
            Driver(
                workout(
                    Goal.Time(200),
                    step(StepKind.WORK, StepEnd.Time(40.0), watts = 200.0, spm = 24),
                    step(StepKind.EASY, StepEnd.Time(20.0), watts = 120.0, spm = 18),
                    step(StepKind.WORK, StepEnd.Time(40.0), watts = 200.0, spm = 24),
                    step(StepKind.COOLDOWN, StepEnd.Goal(60.0), watts = 150.0, spm = 20),
                ),
            )
        driver.begin()
        driver.stroke(10.0, 200.0, 24.0)
        driver.stroke(13.0, 200.0, 24.0)
        driver.stroke(16.0, 150.0, 24.0)
        driver.stroke(19.0, 200.0, 24.0)
        driver.stroke(22.0, 200.0, 24.0)
        var state = driver.stroke(25.0, 200.0, 24.0)
        assertEquals(0.8, state.score!!, 1e-9)
        assertEquals(2, state.streak)
        assertEquals(1, state.interval)
        assertEquals(0.8, state.steps[0].score!!, 1e-9)

        driver.stroke(43.0, 100.0, 18.0)
        driver.stroke(46.0, 100.0, 18.0)
        state = driver.stroke(49.0, 100.0, 18.0)
        assertEquals(5.0 / 6.0, state.score!!, 1e-9)
        assertEquals(3, state.streak)
        assertEquals(0, state.interval)
        assertNull(state.steps[1].score)

        driver.stroke(70.0, 200.0, 24.0)
        state = driver.stroke(73.0, 200.0, 24.0)
        assertEquals(2, state.interval)
        assertEquals(Zone.IN, state.zone)
        assertEquals(5.0 / 6.0, state.steps[0].score!!, 1e-9)
        assertEquals(1.0, state.steps[2].score!!, 1e-9)
        assertEquals(4, state.streak)
        assertEquals(6.0 / 7.0, state.score!!, 1e-9)
    }

    @Test
    fun `minSeconds finishes a time goal after slow repeats`() {
        val engine =
            WorkoutEngine(
                workout(
                    Goal.Time(120),
                    step(StepKind.WARM_UP, StepEnd.Time(30.0)),
                    step(StepKind.WORK, StepEnd.Distance(500.0)),
                    step(StepKind.COOLDOWN, StepEnd.Time(30.0)),
                    step(StepKind.COOLDOWN, StepEnd.Goal(60.0)),
                ),
            )
        engine.update(Reading(0.0, 0.0, 0, 0.0, 0.0))
        var state = engine.update(Reading(30.0, 0.0, 0, 0.0, 0.0))
        assertEquals(1, state.stepIndex)
        state = engine.update(Reading(140.0, 500.0, 0, 0.0, 0.0))
        assertEquals(2, state.stepIndex)
        assertEquals(140.0, state.steps[1].endSec!!, 1e-9)
        state = engine.update(Reading(170.0, 500.0, 0, 0.0, 0.0))
        assertEquals(3, state.stepIndex)
        assertFalse(state.finished)
        state = engine.update(Reading(180.0, 500.0, 0, 0.0, 0.0))
        assertEquals(Remaining.Seconds(50.0), state.remaining)
        state = engine.update(Reading(229.9, 500.0, 0, 0.0, 0.0))
        assertFalse(state.finished)
        state = engine.update(Reading(230.0, 500.0, 0, 0.0, 0.0))
        assertTrue(state.finished)
        assertEquals(230.0, state.steps[3].endSec!!, 1e-9)
    }

    @Test
    fun `countdown is monotonic and reaches one before work`() {
        val workout = plan(WorkoutType.STEADY, Goal.Time(10 * 60), Abilities(150.0, 220.0))
        val engine = WorkoutEngine(workout)
        val rower = SimulatedRower()
        val countdowns = mutableListOf<Int>()
        var sawIn = false
        rower.row(200.0, 150.0, 20.0) { reading ->
            val state = engine.update(reading)
            if (state.zone == Zone.IN) sawIn = true
            if (state.next?.kind == StepKind.WORK) {
                state.countdown?.let { countdowns += it }
            }
        }
        assertTrue("should reach work", countdowns.isNotEmpty())
        assertTrue(countdowns.all { it in 1..10 })
        assertTrue("should reach 1: $countdowns", countdowns.contains(1))
        for (index in 1 until countdowns.size) {
            assertTrue("went back up: $countdowns", countdowns[index] <= countdowns[index - 1])
        }
        assertTrue(sawIn)
    }

    @Test
    fun `a rower in the channel never gets a nudge`() {
        val engine =
            WorkoutEngine(
                workout(
                    Goal.Time(500),
                    step(StepKind.WORK, StepEnd.Time(120.0), watts = 200.0, spm = 24),
                ),
            )
        val rower = SimulatedRower()
        var sawIn = false
        rower.row(120.0, 200.0, 24.0) { reading ->
            val state = engine.update(reading)
            if (state.zone == Zone.IN) sawIn = true
            assertNull(state.nudge)
        }
        assertTrue(sawIn)
    }

    @Test
    fun `nudges only in work and never with countdown or at the channel edges`() {
        val countdownDriver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0, spm = 24),
                    step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0, spm = 24),
                ),
            )
        countdownDriver.begin()
        for (time in 30..48 step 3) {
            countdownDriver.stroke(time.toDouble(), 200.0, 24.0)
        }
        countdownDriver.stroke(51.0, 100.0, 24.0)
        countdownDriver.stroke(54.0, 100.0, 24.0)
        var state = countdownDriver.tick(55.0)
        assertEquals(0, state.stepIndex)
        assertNotNull(state.countdown)
        assertEquals(Zone.LOW, state.zone)
        assertNull(state.nudge)
        state = countdownDriver.tick(58.0)
        assertNotNull(state.countdown)
        assertNull(state.nudge)
        state = countdownDriver.tick(59.9)
        assertEquals(1, state.countdown)
        assertNull(state.nudge)

        val highDriver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(StepKind.WORK, StepEnd.Time(120.0), watts = 200.0, spm = 24),
                ),
            )
        highDriver.begin()
        for (time in 9..40 step 3) {
            state = highDriver.stroke(time.toDouble(), 240.0, 24.0)
            if (time >= 15) {
                assertEquals(Zone.HIGH, state.zone)
                assertNull(state.nudge)
            }
        }
        val warmDriver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(StepKind.WARM_UP, StepEnd.Time(120.0), watts = 200.0, spm = 24),
                ),
            )
        warmDriver.begin()
        for (time in 12..40 step 3) {
            state = warmDriver.stroke(time.toDouble(), 100.0, 24.0)
            assertNull(state.nudge)
        }
    }

    @Test
    fun `nudges wait for fifteen seconds and last three seconds`() {
        val driver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(StepKind.WORK, StepEnd.Time(120.0), watts = 200.0, spm = 24),
                ),
            )
        driver.begin()
        driver.stroke(9.0, 200.0, 24.0)
        driver.stroke(10.0, 200.0, 24.0)
        driver.stroke(11.0, 200.0, 24.0)
        driver.stroke(12.0, 200.0, 24.0)
        driver.stroke(13.0, 200.0, 24.0)
        driver.stroke(14.0, 100.0, 24.0)
        var state = driver.stroke(14.5, 100.0, 24.0)
        assertEquals(Zone.LOW, state.zone)
        assertNull(state.nudge)
        state = driver.tick(15.0)
        assertEquals(NudgeKind.SLIPPING, state.nudge!!.kind)
        assertEquals(1, state.nudge.number)
        state = driver.tick(17.9)
        assertEquals(NudgeKind.SLIPPING, state.nudge!!.kind)
        state = driver.tick(18.0)
        assertNull(state.nudge)
    }

    @Test
    fun `slipping needs fifteen seconds and then waits forty five`() {
        val driver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(StepKind.WORK, StepEnd.Time(120.0), watts = 200.0, spm = 24),
                ),
            )
        driver.begin()
        driver.stroke(9.0, 200.0, 24.0)
        driver.stroke(10.0, 200.0, 24.0)
        driver.stroke(11.0, 200.0, 24.0)
        driver.stroke(12.0, 200.0, 24.0)
        driver.stroke(13.0, 200.0, 24.0)
        driver.stroke(14.0, 100.0, 24.0)
        var state = driver.stroke(15.0, 100.0, 24.0)
        state = driver.tick(15.0)
        assertEquals(NudgeKind.SLIPPING, state.nudge!!.kind)
        assertEquals(1, state.nudge.number)

        for (time in 20..40) driver.stroke(time.toDouble(), 200.0, 24.0)
        driver.stroke(41.0, 100.0, 24.0)
        state = driver.stroke(42.0, 100.0, 24.0)
        assertEquals(Zone.LOW, state.zone)
        assertNull(state.nudge)
        assertNull(driver.tick(50.0).nudge)
        assertNull(driver.tick(59.0).nudge)
        state = driver.tick(60.0)
        assertEquals(NudgeKind.SLIPPING, state.nudge!!.kind)
        assertEquals(2, state.nudge.number)
    }

    @Test
    fun `last push needs a shorter fifteen second gap`() {
        val driver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(StepKind.WORK, StepEnd.Time(55.0), watts = 200.0, spm = 24),
                ),
            )
        driver.begin()
        driver.stroke(14.0, 200.0, 24.0)
        driver.stroke(15.0, 200.0, 24.0)
        driver.stroke(16.0, 200.0, 24.0)
        driver.stroke(17.0, 200.0, 24.0)
        driver.stroke(18.0, 200.0, 24.0)
        driver.stroke(19.0, 100.0, 24.0)
        var state = driver.stroke(20.0, 100.0, 24.0)
        assertEquals(Zone.LOW, state.zone)
        state = driver.tick(20.0)
        assertEquals(NudgeKind.SLIPPING, state.nudge!!.kind)
        assertEquals(1, state.nudge.number)
        state = driver.tick(34.0)
        assertNull(state.nudge)
        state = driver.tick(35.0)
        assertEquals(NudgeKind.LAST_PUSH, state.nudge!!.kind)
        assertEquals(2, state.nudge.number)
        state = driver.tick(50.0)
        assertNull(state.nudge)
    }

    @Test
    fun `last push uses one hundred metres and twenty seconds`() {
        val timeDriver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(StepKind.WORK, StepEnd.Time(40.0), watts = 200.0, spm = 24),
                ),
            )
        timeDriver.begin()
        timeDriver.stroke(9.0, 100.0, 24.0)
        timeDriver.stroke(10.0, 100.0, 24.0)
        timeDriver.stroke(11.0, 100.0, 24.0)
        timeDriver.stroke(12.0, 100.0, 24.0)
        var state = timeDriver.tick(19.0)
        assertNull(state.nudge)
        state = timeDriver.tick(20.0)
        assertNotNull(state.nudge)
        assertEquals(NudgeKind.LAST_PUSH, state.nudge!!.kind)

        val distanceDriver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(StepKind.WORK, StepEnd.Distance(200.0), watts = 200.0, spm = 24),
                ),
            )
        distanceDriver.begin()
        distanceDriver.stroke(9.0, 100.0, 24.0, 36.0)
        distanceDriver.stroke(10.0, 100.0, 24.0, 40.0)
        distanceDriver.stroke(11.0, 100.0, 24.0, 44.0)
        distanceDriver.stroke(12.0, 100.0, 24.0, 48.0)
        distanceDriver.stroke(13.0, 100.0, 24.0, 52.0)
        state = distanceDriver.tick(24.0, 96.0)
        assertNull(state.nudge)
        state = distanceDriver.tick(25.0, 100.0)
        assertEquals(NudgeKind.LAST_PUSH, state.nudge!!.kind)
    }

    @Test
    fun `just finish fires once after thirty seconds below`() {
        val driver =
            Driver(
                workout(
                    Goal.Time(500),
                    step(StepKind.WORK, StepEnd.Time(80.0), watts = 200.0, spm = 24),
                ),
            )
        driver.begin()
        driver.stroke(10.0, 100.0, 24.0)
        driver.stroke(11.0, 100.0, 24.0)
        driver.stroke(12.0, 100.0, 24.0)
        driver.stroke(13.0, 100.0, 24.0)
        var state = driver.tick(41.0)
        assertNull(state.nudge)
        state = driver.tick(42.0)
        assertEquals(NudgeKind.JUST_FINISH, state.nudge!!.kind)
        assertEquals(1, state.nudge.number)
        state = driver.tick(44.9)
        assertEquals(1, state.nudge!!.number)
        state = driver.tick(45.0)
        assertNull(state.nudge)
        state = driver.tick(70.0)
        assertNull(state.nudge)
        state = driver.tick(75.0)
        assertNull(state.nudge)
    }

    private fun rowWithin(
        driver: Driver,
        from: Double,
        to: Double,
        watts: Double,
        spm: Double = 24.0,
    ) {
        var time = from + 10.0
        while (time <= to - 2.0) {
            driver.stroke(time, watts, spm)
            time += 2.0
        }
    }

    @Test
    fun `skip jumps to the first cooldown and leaves skipped steps empty`() {
        val workout =
            Workout(
                WorkoutType.STEP_TEST,
                Goal.Time(180),
                listOf(
                    step(StepKind.WARM_UP, StepEnd.Time(30.0)),
                    step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0),
                    step(StepKind.WORK, StepEnd.Time(60.0), watts = 220.0),
                    step(StepKind.COOLDOWN, StepEnd.Time(30.0), watts = 100.0),
                    step(StepKind.COOLDOWN, StepEnd.Time(30.0), watts = 80.0),
                ),
                Abilities(150.0, 220.0),
            )
        val driver = Driver(workout)
        driver.begin()
        var state = driver.tick(40.0)
        assertEquals(1, state.stepIndex)
        assertTrue(state.canSkip)
        state = driver.tick(50.0)
        val skipped = driver.engine.skipToCooldown()
        assertNotNull(skipped)
        state = skipped!!
        assertEquals(3, state.stepIndex)
        assertEquals(StepKind.COOLDOWN, state.step.kind)
        assertFalse(state.canSkip)
        assertEquals(50.0, state.steps[1].endSec!!, 1e-9)
        assertNull(state.steps[2].startSec)
        assertNull(state.steps[2].endSec)
        assertEquals(50.0, state.steps[3].startSec!!, 1e-9)
        assertEquals(60.0, state.secondsToGoal, 1e-9)
        assertEquals(0.0, state.progress, 1e-9)
        assertNull(state.countdown)
        assertNull(state.steps[2].score)
        val record = driver.engine.record()
        assertEquals(listOf(true, false, false), record.steps.map { it.complete })
        assertEquals(50.0, record.steps[1].endSec, 1e-9)

        val again = driver.engine.skipToCooldown()
        assertNull(again)
        state = driver.tick(150.0)
        assertTrue(state.finished)
        assertNull(state.steps[2].endSec)
    }

    @Test
    fun `step test ends a low step after fifteen seconds on its own`() {
        val workout =
            Workout(
                WorkoutType.STEP_TEST,
                Goal.Time(240),
                listOf(
                    step(StepKind.WARM_UP, StepEnd.Time(30.0)),
                    step(StepKind.WORK, StepEnd.Time(120.0), watts = 200.0),
                    step(StepKind.WORK, StepEnd.Time(120.0), watts = 220.0),
                    step(StepKind.COOLDOWN, StepEnd.Time(60.0), watts = 100.0),
                ),
                Abilities(150.0, 220.0),
            )
        val driver = Driver(workout)
        driver.begin()
        driver.tick(30.0)
        driver.stroke(40.0, 100.0, 24.0)
        driver.stroke(42.0, 100.0, 24.0)
        var state = driver.stroke(44.0, 100.0, 24.0)
        assertEquals(1, state.stepIndex)
        assertEquals(Zone.LOW, state.zone)
        state = driver.tick(56.9)
        assertEquals(1, state.stepIndex)
        state = driver.tick(57.0)
        assertEquals(3, state.stepIndex)
        assertEquals(StepKind.COOLDOWN, state.step.kind)
        assertNull(state.steps[2].startSec)
        assertNull(state.steps[2].endSec)
        assertNull(state.nudge)
        assertTrue(state.secondsToGoal <= 60.0)
    }

    @Test
    fun `nudges are off in the step test but stay in the cooper test`() {
        fun lowNudge(type: WorkoutType): Nudge? {
            val workout =
                Workout(
                    type,
                    Goal.Time(300),
                    listOf(
                        step(StepKind.WORK, StepEnd.Time(120.0), watts = 200.0),
                        step(StepKind.COOLDOWN, StepEnd.Time(60.0)),
                    ),
                    Abilities(150.0, 220.0),
                )
            val driver = Driver(workout)
            driver.begin()
            driver.stroke(9.0, 200.0, 24.0)
            driver.stroke(10.0, 200.0, 24.0)
            driver.stroke(11.0, 200.0, 24.0)
            driver.stroke(12.0, 200.0, 24.0)
            driver.stroke(13.0, 200.0, 24.0)
            driver.stroke(14.0, 100.0, 24.0)
            driver.stroke(15.0, 100.0, 24.0)
            val state = driver.tick(15.0)
            assertEquals(Zone.LOW, state.zone)
            return state.nudge
        }
        assertNull(lowNudge(WorkoutType.STEP_TEST))
        assertNotNull(lowNudge(WorkoutType.COOPER))
    }

    @Test
    fun `adjusting lowers remaining power work after a low step`() {
        val workout =
            workout(
                Goal.Time(400),
                step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0),
                step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0),
                step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0),
                step(StepKind.COOLDOWN, StepEnd.Time(60.0)),
            )
        val driver = Driver(workout, adjust = true)
        driver.begin()
        rowWithin(driver, 0.0, 60.0, 100.0)
        var state = driver.tick(60.0)
        assertEquals(1, state.stepIndex)
        assertEquals(-3, state.adjustedPercent)
        assertEquals(194.0, state.step.target.watts, 1e-9)
        assertEquals(194.0, state.next!!.target.watts, 1e-9)
        assertEquals(
            194.0,
            state.workout.steps[1]
                .target.watts,
            1e-9,
        )

        rowWithin(driver, 60.0, 120.0, 100.0)
        state = driver.tick(120.0)
        assertEquals(-6, state.adjustedPercent)
        assertEquals(188.0, state.step.target.watts, 1e-9)
        val record = driver.engine.record()
        assertEquals(0.94 * 220.0, record.abilities.intervalWatts, 1e-9)
        assertEquals(150.0, record.abilities.steadyWatts, 1e-9)
    }

    @Test
    fun `adjusting raises remaining power work after a high step`() {
        val workout =
            workout(
                Goal.Time(300),
                step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0),
                step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0),
                step(StepKind.COOLDOWN, StepEnd.Time(60.0)),
            )
        val driver = Driver(workout, adjust = true)
        driver.begin()
        rowWithin(driver, 0.0, 60.0, 250.0)
        val state = driver.tick(60.0)
        assertEquals(1, state.stepIndex)
        assertEquals(3, state.adjustedPercent)
        assertEquals(206.0, state.step.target.watts, 1e-9)
    }

    @Test
    fun `adjusting is capped at nine percent`() {
        val steps =
            (0 until 5).map {
                step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0)
            }
        val workout = workout(Goal.Time(400), *steps.toTypedArray())
        val driver = Driver(workout, adjust = true)
        driver.begin()
        var state = driver.begin()
        for (index in 0 until 4) {
            val from = index * 60.0
            rowWithin(driver, from, from + 60.0, 100.0)
            state = driver.tick(from + 60.0)
        }
        assertEquals(-9, state.adjustedPercent)
        assertEquals(182.0, state.step.target.watts, 1e-9)
    }

    @Test
    fun `adjusting is off by default`() {
        val workout =
            workout(
                Goal.Time(200),
                step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0),
                step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0),
            )
        val driver = Driver(workout)
        driver.begin()
        rowWithin(driver, 0.0, 60.0, 100.0)
        val state = driver.tick(60.0)
        assertEquals(0, state.adjustedPercent)
        assertEquals(200.0, state.step.target.watts, 1e-9)
    }

    @Test
    fun `adjusting skips rate judged and benchmark steps`() {
        val rate =
            workout(
                Goal.Time(200),
                step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0, spm = 24, judgedBy = Measure.RATE),
                step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0, spm = 24, judgedBy = Measure.RATE),
            )
        val rateDriver = Driver(rate, adjust = true)
        rateDriver.begin()
        rowWithin(rateDriver, 0.0, 60.0, 200.0, spm = 20.0)
        var state = rateDriver.tick(60.0)
        assertEquals(0, state.adjustedPercent)
        assertEquals(200.0, state.step.target.watts, 1e-9)

        val benchmark =
            Workout(
                WorkoutType.COOPER,
                Goal.Time(180),
                listOf(
                    step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0),
                    step(StepKind.WORK, StepEnd.Time(60.0), watts = 200.0),
                    step(StepKind.COOLDOWN, StepEnd.Time(60.0)),
                ),
                Abilities(150.0, 220.0),
            )
        val benchmarkDriver = Driver(benchmark, adjust = true)
        benchmarkDriver.begin()
        rowWithin(benchmarkDriver, 0.0, 60.0, 100.0)
        state = benchmarkDriver.tick(60.0)
        assertEquals(0, state.adjustedPercent)
        assertEquals(200.0, state.step.target.watts, 1e-9)
    }

    @Test
    fun `real recording runs through tracker and engine`() {
        val workout = plan(WorkoutType.STEADY, Goal.Distance(2_500), Abilities(105.0, 180.0))
        val engine = WorkoutEngine(workout)
        val tracker = SessionTracker()
        val parser = SmartRowParser()
        var lastStep = 0
        var finished = false
        var sawWork = false
        for ((timeMs, frame) in recording(FROM_ZERO)) {
            val curve = parser.parse(frame)
            tracker.add(parser.telemetry(timeMs))
            if (curve != null) tracker.add(curve)
            val live = tracker.live()
            val state =
                engine.update(
                    Reading(
                        timeSec = live.elapsedSec,
                        distanceM = live.distanceM,
                        strokes = live.strokes,
                        watts = live.watts,
                        spm = live.spm,
                    ),
                )
            assertTrue(state.stepIndex >= lastStep)
            lastStep = state.stepIndex
            if (state.step.kind == StepKind.WORK) sawWork = true
            assertTrue(state.stepIndex in workout.steps.indices)
            assertTrue(state.progress in 0.0..1.0)
            val remaining =
                when (val value = state.remaining) {
                    is Remaining.Meters -> value.value
                    is Remaining.Seconds -> value.value
                }
            assertTrue("remaining was $remaining", remaining >= 0.0)
            assertTrue(state.secondsToNext >= 0.0)
            assertTrue(state.secondsToGoal >= 0.0)
            if (state.finished) finished = true else assertEquals(0.0, state.secondsSinceFinish, 0.0)
            assertTrue(state.score == null || state.score in 0.0..1.0)
        }
        assertTrue(sawWork)
        assertTrue(finished)
    }

    @Test
    fun `record keeps every step with stroke averages and shares`() {
        val workout =
            Workout(
                WorkoutType.STEADY,
                Goal.Time(20),
                listOf(step(StepKind.WORK, StepEnd.Time(20.0), watts = 200.0, spm = 24)),
                Abilities(150.0, 220.0),
            )
        val driver = Driver(workout)
        driver.begin()
        driver.stroke(10.0, 200.0, 24.0)
        driver.stroke(13.0, 240.0, 24.0)
        driver.stroke(16.0, 150.0, 24.0)
        driver.stroke(19.0, 200.0, 24.0)
        val state = driver.tick(20.0)
        assertTrue(state.finished)

        val record = driver.engine.record()

        assertEquals(WorkoutType.STEADY, record.type)
        assertEquals(Goal.Time(20), record.goal)
        assertEquals(Abilities(150.0, 220.0), record.abilities)
        assertEquals(1, record.plannedWorkSteps)
        val only = record.steps.single()
        assertEquals(StepKind.WORK, only.kind)
        assertEquals(Target(200.0, 24), only.target)
        assertEquals(Measure.POWER, only.judgedBy)
        assertEquals(0.0, only.startSec, 0.0)
        assertEquals(20.0, only.endSec, 0.0)
        assertEquals(0.0, only.startM, 0.0)
        assertEquals(0.0, only.endM, 0.0)
        assertTrue(only.complete)
        assertEquals(0.5, only.inChannel!!, 1e-9)
        assertEquals(0.25, only.above!!, 1e-9)
        assertEquals(197.5, only.avgWatts, 1e-9)
        assertEquals(24.0, only.avgSpm, 1e-9)
    }

    @Test
    fun `record of a stopped workout stops at the last reading`() {
        val workout =
            Workout(
                WorkoutType.REPEATS_500,
                Goal.Time(30),
                listOf(
                    step(StepKind.WARM_UP, StepEnd.Time(10.0), watts = 100.0, spm = 20),
                    step(StepKind.WORK, StepEnd.Time(10.0), watts = 200.0, spm = 24),
                    step(StepKind.WORK, StepEnd.Time(10.0), watts = 200.0, spm = 24),
                ),
                Abilities(150.0, 220.0),
            )
        val driver = Driver(workout)
        driver.begin()
        driver.stroke(5.0, 100.0, 20.0)
        driver.tick(11.0)
        driver.tick(13.0)

        val record = driver.engine.record()

        assertEquals(2, record.plannedWorkSteps)
        assertEquals(2, record.steps.size)
        val warm = record.steps[0]
        assertEquals(StepKind.WARM_UP, warm.kind)
        assertTrue(warm.complete)
        assertEquals(0.0, warm.startSec, 0.0)
        assertEquals(10.0, warm.endSec, 1e-9)
        assertNull(warm.inChannel)
        assertNull(warm.above)
        assertEquals(100.0, warm.avgWatts, 1e-9)
        assertEquals(20.0, warm.avgSpm, 1e-9)
        val work = record.steps[1]
        assertEquals(StepKind.WORK, work.kind)
        assertFalse(work.complete)
        assertEquals(10.0, work.startSec, 1e-9)
        assertEquals(13.0, work.endSec, 1e-9)
        assertNull(work.inChannel)
        assertNull(work.above)
        assertEquals(0.0, work.avgWatts, 0.0)
        assertEquals(0.0, work.avgSpm, 0.0)
    }

    @Test
    fun `record keeps planned watts of unstarted benchmark steps`() {
        val workout =
            Workout(
                WorkoutType.STEP_TEST,
                Goal.Time(500),
                listOf(
                    step(StepKind.WARM_UP, StepEnd.Time(10.0), watts = 100.0, spm = 20),
                    step(StepKind.WORK, StepEnd.Time(120.0), watts = 120.0),
                    step(StepKind.WORK, StepEnd.Time(120.0), watts = 150.0),
                    step(StepKind.WORK, StepEnd.Time(120.0), watts = 180.0),
                    step(StepKind.COOLDOWN, StepEnd.Time(30.0), watts = 80.0),
                ),
                Abilities(150.0, 220.0),
            )
        val driver = Driver(workout)
        driver.begin()
        driver.tick(10.0)
        driver.tick(20.0)

        val record = driver.engine.record()

        assertEquals(3, record.plannedWorkSteps)
        assertEquals(listOf(120.0, 150.0, 180.0), record.plannedWatts)
        assertEquals(1, record.steps.count { it.kind == StepKind.WORK })
    }

    @Test
    fun `record keeps heart rate per step`() {
        val workout =
            Workout(
                WorkoutType.STEADY,
                Goal.Time(20),
                listOf(
                    step(StepKind.WORK, StepEnd.Time(10.0)),
                    step(StepKind.WORK, StepEnd.Time(10.0)),
                ),
                Abilities(150.0, 220.0),
            )
        val driver = Driver(workout)
        driver.begin(heartRate = 120)
        driver.tick(5.0, heartRate = 140)
        driver.tick(10.0, heartRate = 150)
        driver.tick(15.0)
        driver.tick(20.0, heartRate = 190)
        assertTrue(driver.engine.update(Reading(20.0, 0.0, 0, 0.0, 0.0)).finished)

        val record = driver.engine.record()

        assertEquals(130, record.steps[0].avgHeartRate)
        assertEquals(140, record.steps[0].maxHeartRate)
        assertEquals(150, record.steps[1].avgHeartRate)
        assertEquals(150, record.steps[1].maxHeartRate)
    }

    @Test
    fun `record leaves heart rate empty without readings`() {
        val workout =
            Workout(
                WorkoutType.STEADY,
                Goal.Time(10),
                listOf(step(StepKind.WORK, StepEnd.Time(10.0))),
                Abilities(150.0, 220.0),
            )
        val driver = Driver(workout)
        driver.begin()
        driver.tick(10.0)
        val record = driver.engine.record()
        assertNull(record.steps.single().avgHeartRate)
        assertNull(record.steps.single().maxHeartRate)
    }

    private fun restWorkout(
        type: WorkoutType = WorkoutType.REPEATS_500,
        rest: StepEnd = StepEnd.Time(40.0),
    ) = Workout(
        type,
        Goal.Time(120),
        listOf(
            step(StepKind.EASY, rest, watts = 100.0, spm = 18),
            step(StepKind.WORK, StepEnd.Time(20.0), watts = 200.0, spm = 26),
            step(StepKind.COOLDOWN, StepEnd.Time(20.0), watts = 80.0, spm = 18),
        ),
        Abilities(150.0, 220.0),
    )

    @Test
    fun `recovered rest is shortened only after five seconds and half the rest`() {
        val max = MaxHeartRate(200, tested = true)
        val driver = Driver(restWorkout(), maxHeartRate = max)
        driver.begin(heartRate = 120)
        var state = driver.tick(19.9, heartRate = 120)
        assertEquals(StepEnd.Time(40.0), state.workout.steps[0].end)
        assertEquals(140, state.recoverTo)
        state = driver.tick(20.0, heartRate = 120)
        assertEquals(StepEnd.Time(30.0), state.workout.steps[0].end)
        assertEquals(Remaining.Seconds(10.0), state.remaining)
        assertEquals(10, state.countdown)
        assertNull(state.recoverTo)
        state = driver.tick(25.0, heartRate = 120)
        assertEquals(StepEnd.Time(30.0), state.workout.steps[0].end)

        val late = Driver(restWorkout(), maxHeartRate = max)
        late.begin(heartRate = 150)
        late.tick(24.0, heartRate = 120)
        state = late.tick(28.9, heartRate = 120)
        assertEquals(StepEnd.Time(40.0), state.workout.steps[0].end)
        state = late.tick(29.0, heartRate = 120)
        assertEquals(StepEnd.Time(39.0), state.workout.steps[0].end)
    }

    @Test
    fun `recovered distance rest is shortened in metres using the current speed`() {
        val driver =
            Driver(restWorkout(rest = StepEnd.Distance(200.0)), maxHeartRate = MaxHeartRate(200, tested = true))
        driver.begin(heartRate = 120)
        var state = driver.tick(24.0, distanceM = 96.0, heartRate = 120)
        assertEquals(StepEnd.Distance(200.0), state.workout.steps[0].end)
        state = driver.tick(25.0, distanceM = 100.0, heartRate = 120)
        assertEquals(StepEnd.Distance(140.0), state.workout.steps[0].end)
        assertEquals(Remaining.Meters(40.0), state.remaining)
        assertEquals(10, state.countdown)
    }

    @Test
    fun `a short dip below target does not shorten the rest`() {
        val driver = Driver(restWorkout(), maxHeartRate = MaxHeartRate(200, tested = true))
        driver.begin(heartRate = 120)
        driver.tick(4.0, heartRate = 150)
        driver.tick(20.0, heartRate = 120)
        val state = driver.tick(24.0, heartRate = 150)
        assertEquals(StepEnd.Time(40.0), state.workout.steps[0].end)
        assertEquals(140, state.recoverTo)
    }

    @Test
    fun `rest is extended only when the maximum was tested`() {
        val untested = Driver(restWorkout(), maxHeartRate = MaxHeartRate(200, tested = false))
        untested.begin(heartRate = 160)
        val untestedState = untested.tick(29.0, heartRate = 160)
        assertEquals(StepEnd.Time(40.0), untestedState.workout.steps[0].end)
        assertNull(untestedState.recoverTo)

        val tested = Driver(restWorkout(), maxHeartRate = MaxHeartRate(200, tested = true))
        tested.begin(heartRate = 160)
        var state = tested.tick(29.0, heartRate = 160)
        assertEquals(StepEnd.Time(44.0), state.workout.steps[0].end)
        assertEquals(Remaining.Seconds(15.0), state.remaining)
        assertEquals(140, state.recoverTo)
        state = tested.tick(30.0, heartRate = 160)
        assertEquals(StepEnd.Time(45.0), state.workout.steps[0].end)
        assertEquals(140, state.recoverTo)
    }

    @Test
    fun `extended rests stop at one and a half times the planned length`() {
        val driver = Driver(restWorkout(), maxHeartRate = MaxHeartRate(200, tested = true))
        var state = driver.begin(heartRate = 160)
        var time = 0.0
        while (time < 59.0) {
            time += 1.0
            state = driver.tick(time, heartRate = 160)
            val end = state.workout.steps[0].end as StepEnd.Time
            assertTrue("rest reached ${end.seconds}", end.seconds <= 60.0)
        }
        assertEquals(StepEnd.Time(60.0), state.workout.steps[0].end)
        assertTrue(state.countdown != null)
        assertNull(state.recoverTo)
        state = driver.tick(59.5, heartRate = 160)
        assertEquals(StepEnd.Time(60.0), state.workout.steps[0].end)
    }

    @Test
    fun `recovered heart rate stops extending the rest`() {
        val driver = Driver(restWorkout(), maxHeartRate = MaxHeartRate(200, tested = true))
        driver.begin(heartRate = 160)
        driver.tick(29.0, heartRate = 160)
        var state = driver.tick(30.0, heartRate = 160)
        val end = state.workout.steps[0].end
        assertEquals(StepEnd.Time(45.0), end)
        state = driver.tick(31.0, heartRate = 120)
        assertEquals(end, state.workout.steps[0].end)
        state = driver.tick(32.0, heartRate = 120)
        assertEquals(end, state.workout.steps[0].end)
    }

    @Test
    fun `rest waits only while there is a heart rate signal`() {
        val driver = Driver(restWorkout(), maxHeartRate = MaxHeartRate(200, tested = true))
        driver.begin(heartRate = 160)
        var state = driver.tick(29.0, heartRate = 160)
        assertEquals(StepEnd.Time(44.0), state.workout.steps[0].end)
        state = driver.tick(32.0, heartRate = null)
        assertEquals(StepEnd.Time(44.0), state.workout.steps[0].end)
        assertNull(state.recoverTo)
        state = driver.tick(33.0, heartRate = 160)
        assertEquals(StepEnd.Time(48.0), state.workout.steps[0].end)
        assertEquals(140, state.recoverTo)
    }

    @Test
    fun `rests in sprints do not follow heart rate`() {
        val driver = Driver(restWorkout(WorkoutType.SPRINTS), maxHeartRate = MaxHeartRate(200, tested = true))
        driver.begin(heartRate = 160)
        var state = driver.tick(29.0, heartRate = 160)
        assertEquals(StepEnd.Time(40.0), state.workout.steps[0].end)
        assertNull(state.recoverTo)
        state = driver.tick(35.0, heartRate = 120)
        assertEquals(StepEnd.Time(40.0), state.workout.steps[0].end)
    }

    @Test
    fun `without heart rate readings a known maximum changes nothing`() {
        val plain = Driver(restWorkout())
        val known = Driver(restWorkout(), maxHeartRate = MaxHeartRate(200, tested = true))
        plain.begin()
        known.begin()
        assertEquals(
            plain.engine.update(Reading(0.0, 0.0, 0, 0.0, 0.0)),
            known.engine.update(Reading(0.0, 0.0, 0, 0.0, 0.0)),
        )
        for (time in listOf(10.0, 20.0, 29.0, 30.0, 35.0, 40.0, 50.0)) {
            assertEquals(
                "at $time",
                plain.engine.update(Reading(time, 0.0, 0, 0.0, 0.0)),
                known.engine.update(Reading(time, 0.0, 0, 0.0, 0.0)),
            )
        }
    }

    @Test
    fun `cooldown makes up the metres of shortened rests`() {
        val workout = plan(WorkoutType.REPEATS_500, Goal.Distance(5_000), Abilities(150.0, 220.0))
        val driver = Driver(workout, maxHeartRate = MaxHeartRate(200, tested = true))
        var state = driver.begin(timeSec = 0.0, distanceM = 0.0, heartRate = 100)
        var time = 0.0
        while (!state.finished && time < 10_000.0) {
            time += 1.0
            state = driver.tick(time, time * 4.0, 100)
        }
        val steps = driver.engine.record().steps
        val planned = workout.steps.map { (it.end as StepEnd.Distance).meters }
        val rest = steps.indexOfFirst { it.kind == StepKind.EASY && it.endM - it.startM < 200 }
        assertTrue(rest >= 0)
        assertTrue(steps.last().endM - steps.last().startM > planned.last())
        assertEquals(5_000.0, steps.last().endM, 0.01)
    }

    @Test
    fun `cooldown gives metres to longer rests but keeps a minute`() {
        val end = { meters: Double -> StepEnd.Distance(meters) }
        val workout =
            Workout(
                WorkoutType.REPEATS_500,
                Goal.Distance(1_000),
                listOf(
                    step(StepKind.EASY, end(200.0), watts = 100.0, spm = 18),
                    step(StepKind.WORK, end(500.0), watts = 200.0, spm = 26),
                    step(StepKind.COOLDOWN, end(300.0), watts = 80.0, spm = 18),
                ),
                Abilities(150.0, 220.0),
            )
        val driver = Driver(workout, maxHeartRate = MaxHeartRate(200, tested = true))
        driver.begin(timeSec = 0.0, distanceM = 0.0, heartRate = 190)
        var time = 0.0
        while (time < 80.0) {
            time += 1.0
            driver.tick(time, time * 4.0, 190)
        }
        val steps = driver.engine.workout.steps
        val meters = steps.map { (it.end as StepEnd.Distance).meters }
        val minute = Planner.MIN_COOLDOWN_SEC * 500 / wattsToPace(80.0)
        assertEquals(300.0, meters[0], 0.01)
        assertEquals(maxOf(200.0, minute), meters[2], 0.01)
    }

    @Test
    fun `ongoing workout by distance finishes with extended rests`() {
        val workout = plan(WorkoutType.REPEATS_500, Goal.Distance(5_000), Abilities(150.0, 220.0))
        val driver = Driver(workout, maxHeartRate = MaxHeartRate(200, tested = true))
        var state = driver.begin(timeSec = 0.0, distanceM = 0.0)
        var time = 0.0
        var distance = 0.0
        while (!state.finished && time < 10_000.0) {
            time += 1.0
            distance += 4.0
            val heartRate = if (state.step.kind == StepKind.EASY) 200 else 100
            state = driver.tick(time, distance, heartRate)
            assertTrue(state.progress in 0.0..1.0)
            assertTrue(state.secondsToGoal >= 0.0)
            when (val remaining = state.remaining) {
                is Remaining.Meters -> assertTrue(remaining.value >= 0.0)
                is Remaining.Seconds -> assertTrue(remaining.value >= 0.0)
            }
        }
        assertTrue(state.finished)
        val record = driver.engine.record()
        assertEquals(WorkoutType.REPEATS_500, record.type)
        assertTrue(record.steps.isNotEmpty())
        assertTrue(record.steps.all { it.complete })
        assertTrue(workout.steps.any { it.kind == StepKind.EASY })
        assertTrue(state.workout.steps != workout.steps)
    }

    @Test
    fun `example plans are deterministic`() {
        for (type in WorkoutType.entries.filterNot { it.benchmark }) {
            for (goal in listOf(Goal.Distance(5_000), Goal.Time(30 * 60))) {
                val a = plan(type, goal, Abilities(150.0, 220.0))
                val b = plan(type, goal, Abilities(150.0, 220.0))
                assertEquals(a, b)
            }
        }
    }
}
