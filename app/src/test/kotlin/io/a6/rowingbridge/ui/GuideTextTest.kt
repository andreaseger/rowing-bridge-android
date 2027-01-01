package io.a6.rowingbridge.ui

import io.a6.rowingbridge.GuideBy
import io.a6.rowingbridge.Zone
import io.a6.rowingbridge.session.LiveView
import io.a6.rowingbridge.workout.Abilities
import io.a6.rowingbridge.workout.Cue
import io.a6.rowingbridge.workout.Goal
import io.a6.rowingbridge.workout.GuidedStroke
import io.a6.rowingbridge.workout.Measure
import io.a6.rowingbridge.workout.Nudge
import io.a6.rowingbridge.workout.NudgeKind
import io.a6.rowingbridge.workout.Remaining
import io.a6.rowingbridge.workout.StepEnd
import io.a6.rowingbridge.workout.StepKind
import io.a6.rowingbridge.workout.StepProgress
import io.a6.rowingbridge.workout.cooperTest
import io.a6.rowingbridge.workout.stepTest
import io.a6.rowingbridge.workout.stepTestWatts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuideTextTest {
    private val work = testStep(StepKind.WORK, StepEnd.Distance(500.0), watts = 150.0, spm = 26)
    private val warmUp = testStep(StepKind.WARM_UP, StepEnd.Time(300.0), watts = 80.0, spm = 18)
    private val rateWork =
        testStep(StepKind.WORK, StepEnd.Time(120.0), watts = 150.0, spm = 22, judgedBy = Measure.RATE)

    @Test
    fun `targets follow the guide setting and rate judged steps lead with rate`() {
        assertEquals(TargetTexts("150 W", "2:13", "26 spm"), targetTexts(work, GuideBy.POWER))
        assertEquals(TargetTexts("2:13", "150 W", "26 spm"), targetTexts(work, GuideBy.PACE))
        assertEquals(TargetTexts("22 spm", "150 W", null), targetTexts(rateWork, GuideBy.POWER))
        assertEquals(TargetTexts("22 spm", "2:13", null), targetTexts(rateWork, GuideBy.PACE))
    }

    @Test
    fun `head shows step, cue and target`() {
        val warmState =
            testState(
                testWorkout(warmUp, work),
                cue = Cue.EASY,
                zone = Zone.IN,
            )
        val warm = headContent(warmState, GuideBy.POWER)
        assertEquals("Warm-up", warm.title)
        assertEquals("Row at 80 W", warm.instruction)
        assertEquals("2:44", warm.small)
        assertEquals("18 spm", warm.right)
        assertEquals(HeadTone.NORMAL, warm.tone)

        val easy = testState(testWorkout(work), cue = Cue.EASY)
        assertEquals("Easy, 150 W", headContent(easy, GuideBy.POWER).instruction)
        val push = testState(testWorkout(work), cue = Cue.PUSH)
        assertEquals("Push to 150 W", headContent(push, GuideBy.POWER).instruction)
        val ease = testState(testWorkout(work), cue = Cue.EASE)
        assertEquals("Ease to 150 W", headContent(ease, GuideBy.POWER).instruction)
        val build = testState(testWorkout(work), cue = Cue.BUILD)
        assertEquals("Build to 150 W", headContent(build, GuideBy.POWER).instruction)
        val hold = testState(testWorkout(work), cue = Cue.HOLD)
        assertEquals("Hold 150 W", headContent(hold, GuideBy.POWER).instruction)
    }

    @Test
    fun `rest shows the heart rate target without a countdown`() {
        val state = testState(testWorkout(warmUp, work), stepIndex = 0, cue = Cue.EASY, recoverTo = 129)
        val power = headContent(state, GuideBy.POWER)
        assertEquals("Row at 80 W", power.instruction)
        assertEquals("2:44 · until 129 bpm", power.small)
        val pace = headContent(state, GuideBy.PACE)
        assertEquals("Row at 2:44", pace.instruction)
        assertEquals("80 W · until 129 bpm", pace.small)
        val countdown =
            testState(
                testWorkout(warmUp, work, work),
                stepIndex = 0,
                next = work,
                countdown = 7,
                recoverTo = 129,
            )
        assertEquals("150 W", headContent(countdown, GuideBy.PACE).small)
    }

    @Test
    fun `countdown points at the next interval`() {
        val workout = testWorkout(warmUp, work, work)
        val state =
            testState(
                workout,
                stepIndex = 0,
                next = work,
                countdown = 7,
                steps = listOf(StepProgress(startSec = 0.0), StepProgress(), StepProgress()),
            )
        val head = headContent(state, GuideBy.PACE)
        assertEquals("Interval 1 of 2 is next", head.title)
        assertEquals("Go to 2:13", head.instruction)
        assertEquals("150 W", head.small)
        assertEquals("26 spm", head.right)
        assertEquals(HeadTone.COUNTDOWN, head.tone)

        val second =
            testState(
                workout,
                stepIndex = 1,
                next = work,
                interval = 1,
                countdown = 2,
            )
        assertEquals("Interval 2 of 2 is next", headContent(second, GuideBy.POWER).title)
    }

    @Test
    fun `finished head names the goal and then invites to keep rowing`() {
        val done =
            testState(
                testWorkout(work, goal = Goal.Distance(5000)),
                finished = true,
                secondsSinceFinish = 3.2,
            )
        val head = headContent(done, GuideBy.POWER)
        assertEquals("Paddle on for 7 s so your watch gets it all", head.title)
        assertEquals("5,000 m done", head.instruction)
        assertNull(head.small)
        assertNull(head.right)
        assertEquals(HeadTone.FINISHED, head.tone)
        assertEquals("Paddle on for 10 s so your watch gets it all", finishedTitle(0.0))
        assertEquals("Hold to finish, or just keep rowing", finishedTitle(10.0))
        assertEquals("30:00 done", finishedHeadline(Goal.Time(1800)))
    }

    @Test
    fun `step names and channel labels`() {
        val workout = testWorkout(warmUp, work, testStep(StepKind.EASY, StepEnd.Time(180.0)), work)
        assertEquals("Warm-up", stepName(testState(workout, stepIndex = 0)))
        assertEquals("Interval 1 of 2", stepName(testState(workout, stepIndex = 1, interval = 1)))
        assertEquals("Easy rowing", stepName(testState(workout, stepIndex = 2)))
        assertEquals("150 W · 26 spm", channelLabel(work, GuideBy.POWER))
        assertEquals("2:13 · 26 spm", channelLabel(work, GuideBy.PACE))
        assertEquals("easy", channelLabel(workout.steps[2], GuideBy.POWER))
        assertEquals("2:44", channelLabel(warmUp, GuideBy.PACE))
    }

    @Test
    fun `nudges vary by number and freeze last push values`() {
        assertEquals("Slipping a bit, push!", nudgeText(Nudge(NudgeKind.SLIPPING, 1), Remaining.Meters(100.0)))
        assertEquals(
            "Come on, back into the channel!",
            nudgeText(Nudge(NudgeKind.SLIPPING, 2), Remaining.Meters(100.0)),
        )
        assertEquals("Strong legs, push!", nudgeText(Nudge(NudgeKind.SLIPPING, 3), Remaining.Meters(100.0)))
        assertEquals("Slipping a bit, push!", nudgeText(Nudge(NudgeKind.SLIPPING, 4), Remaining.Meters(100.0)))
        assertEquals("90 m left, all in!", nudgeText(Nudge(NudgeKind.LAST_PUSH, 1), Remaining.Meters(94.0)))
        assertEquals("20 s left, all in!", nudgeText(Nudge(NudgeKind.LAST_PUSH, 1), Remaining.Seconds(19.0)))
        assertEquals("Almost there, push!", nudgeText(Nudge(NudgeKind.LAST_PUSH, 2), Remaining.Meters(94.0)))
        assertEquals("Just finish this one", nudgeText(Nudge(NudgeKind.JUST_FINISH, 1), Remaining.Meters(90.0)))
        assertEquals(
            "Keep it moving, you've got this",
            nudgeText(Nudge(NudgeKind.JUST_FINISH, 2), Remaining.Meters(90.0)),
        )
    }

    @Test
    fun `centre and bottom readings`() {
        assertEquals("240", remainingNumber(Remaining.Meters(240.4)))
        assertEquals("m left", remainingCaption(Remaining.Meters(240.4)))
        assertEquals("1:10", remainingNumber(Remaining.Seconds(70.9)))
        assertEquals("left", remainingCaption(Remaining.Seconds(70.9)))
        val view = LiveView(watts = 149.6, paceSec = 133.44)
        assertEquals("150", bottomNumber(view, GuideBy.POWER))
        assertEquals("2:13.4", bottomNumber(view, GuideBy.PACE))
        assertEquals("WATT", bottomCaption(GuideBy.POWER))
        assertEquals("/500 m", bottomCaption(GuideBy.PACE))
    }

    @Test
    fun `average watts takes the last three strokes of the step`() {
        val stroke = { time: Double, watts: Double, step: Int ->
            GuidedStroke(time, watts, 24.0, step, Zone.IN)
        }
        val strokes =
            listOf(
                stroke(1.0, 100.0, 0),
                stroke(2.0, 200.0, 0),
                stroke(3.0, 300.0, 0),
                stroke(4.0, 400.0, 0),
                stroke(5.0, 999.0, 1),
            )
        assertEquals(300.0, averageWatts(strokes, 0), 0.0)
        assertEquals(999.0, averageWatts(strokes, 1), 0.0)
        assertEquals(0.0, averageWatts(emptyList(), 0), 0.0)
    }

    @Test
    fun `rate band uses plus or minus one and a half`() {
        assertEquals(Zone.NONE, rateBandZone(0.0, 24))
        assertEquals(Zone.LOW, rateBandZone(22.4, 24))
        assertEquals(Zone.IN, rateBandZone(22.6, 24))
        assertEquals(Zone.IN, rateBandZone(25.4, 24))
        assertEquals(Zone.HIGH, rateBandZone(25.6, 24))
    }

    @Test
    fun `a single work step is the main part instead of interval 1 of 1`() {
        val state = testState(testWorkout(warmUp, work), stepIndex = 1)
        assertEquals("Main part", stepName(state))
        assertEquals("Main part is next", nextIntervalName(state))
    }

    @Test
    fun `benchmark steps get their own names and countdowns`() {
        val abilities = Abilities(150.0, 220.0)
        val cooper = cooperTest(200.0, abilities)
        val cooperWork = cooper.steps.indexOfFirst { it.kind == StepKind.WORK }
        assertEquals("12-minute test", stepName(testState(cooper, stepIndex = cooperWork, interval = 1)))
        val cooperCountdown =
            testState(cooper, stepIndex = 0, next = cooper.steps[cooperWork], countdown = 5)
        assertEquals("12-minute test is next", nextIntervalName(cooperCountdown))
        assertEquals("12-minute test is next", headContent(cooperCountdown, GuideBy.POWER).title)

        val step = stepTest(stepTestWatts(abilities), abilities)
        val third = step.steps.indexOfFirst { it.kind == StepKind.WORK } + 2
        assertEquals("Step 3 of 8", stepName(testState(step, stepIndex = third, interval = 3)))
        val stepCountdown =
            testState(step, stepIndex = third - 1, next = step.steps[third], countdown = 4, intervals = 8)
        assertEquals("Step 3 of 8 is next", nextIntervalName(stepCountdown))
    }

    @Test
    fun `adjusted title names the direction and size`() {
        val workout = testWorkout(warmUp, work, work)
        val state = testState(workout, stepIndex = 1, interval = 1, adjustedPercent = -3)
        assertEquals("Interval 1 of 2 · 3% easier", stepName(state))
        assertEquals("Interval 1 of 2 · 3% harder", stepName(state.copy(adjustedPercent = 3)))
        assertEquals("Interval 1 of 2", stepName(state.copy(adjustedPercent = 0)))
    }
}
